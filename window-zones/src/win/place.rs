//! 창을 영역에 맞추고, 정말 맞았는지 확인해 다시 맞춘다.
use super::report;
use super::util::{app_name, to_native, to_rect, trace, visible_rect, window_rect};
use crate::core::drag::{centered, with_hidden_border};
use crate::core::geometry::{Point, Rect};
use std::ptr::null_mut;
use std::time::{Duration, Instant};
use windows_sys::Win32::Foundation::{GetLastError, ERROR_ACCESS_DENIED, HWND, POINT};
use windows_sys::Win32::UI::WindowsAndMessaging::*;

/// 배율 변환에서 생기는 오차는 맞은 것으로 본다.
const TOLERANCE: i32 = 2;
const WAITS_MS: [u64; 6] = [30, 60, 120, 200, 300, 500];

struct Job {
    hwnd: HWND,
    target: Rect,
    /// 최대화한 채로 옮길 때, 최대화를 풀면 돌아갈 자리
    normal: Option<Rect>,
    tries: usize,
    matched: u8,
    last: Option<Rect>,
    due: Instant,
}

/// 최대화한 창을 옮기는 차례. 끝나지 않으면 이만큼 해 보고 그만둔다.
const ZOOM_TRIES: usize = 40;

enum Step {
    Again(u64),
    Done,
    Denied,
}

#[derive(Default)]
pub struct Placer {
    jobs: Vec<Job>,
}

pub fn fits(hwnd: HWND, target: Rect) -> bool {
    visible_rect(hwnd).is_some_and(|r| r.near(&target, TOLERANCE))
}

/// 고전적인 대화 상자처럼 크기를 바꿀 수 없는 창. 테두리를 직접 그리는 앱은 겉보기만으로 알 수 없으므로 일단 시도한다.
fn fixed_size(hwnd: HWND) -> bool {
    // SAFETY: 잘못된 창이면 0.
    let style = unsafe { GetWindowLongPtrW(hwnd, GWL_STYLE) } as u32;
    style & WS_CAPTION == WS_CAPTION && style & (WS_THICKFRAME | WS_MAXIMIZEBOX) == 0
}

/// 최대화를 풀면 돌아갈 자리
pub fn normal_rect(hwnd: HWND) -> Option<Rect> {
    let mut p = WINDOWPLACEMENT { length: size_of::<WINDOWPLACEMENT>() as u32, ..Default::default() };
    // SAFETY: 크기를 채운 구조체를 넘긴다.
    (unsafe { GetWindowPlacement(hwnd, &mut p) } != 0).then(|| to_rect(p.rcNormalPosition))
}

/// 창이 `target`에 놓여 있는지. 크기를 마음대로 정하는 앱(터미널, 최소 크기가 큰 앱)은 놓인 자리만 본다.
pub fn settled(hwnd: HWND, target: Rect) -> bool {
    let Some(v) = visible_rect(hwnd) else { return false };
    let at = |r: Rect| (v.left - r.left).abs() <= TOLERANCE && (v.top - r.top).abs() <= TOLERANCE;
    at(target) || fixed_size(hwnd) && at(centered(target, v.width(), v.height()))
}

impl Placer {
    /// 옮기는 중인 창이 갈 자리와, 최대화한 창이면 풀었을 때의 자리
    pub fn goal(&self, hwnd: HWND) -> Option<(Rect, Option<Rect>)> {
        self.jobs.iter().find(|j| j.hwnd == hwnd).map(|j| (j.target, j.normal))
    }

    pub fn is_idle(&self) -> bool {
        self.jobs.is_empty()
    }

    pub fn cancel(&mut self, hwnd: HWND) {
        self.jobs.retain(|j| j.hwnd != hwnd);
    }

    pub fn add(&mut self, hwnd: HWND, target: Rect) {
        self.push(hwnd, target, None);
    }

    /// 최대화한 창을 `work`가 작업 영역인 모니터로 옮긴다. `normal`은 최대화를 풀면 돌아갈 자리.
    pub fn add_zoomed(&mut self, hwnd: HWND, work: Rect, normal: Rect) {
        self.push(hwnd, work, Some(normal));
    }

    fn push(&mut self, hwnd: HWND, target: Rect, normal: Option<Rect>) {
        self.cancel(hwnd);
        self.jobs.push(Job { hwnd, target, normal, tries: 0, matched: 0, last: None, due: Instant::now() });
    }

    /// 차례가 된 작업을 진행한다. 권한이 없어 옮기지 못한 창이 있으면 true.
    pub fn run(&mut self) -> bool {
        let now = Instant::now();
        let mut denied = false;
        self.jobs.retain_mut(|job| {
            if job.due > now {
                return true;
            }
            match job.step() {
                Step::Again(ms) => {
                    job.due = now + Duration::from_millis(ms);
                    true
                }
                Step::Done => false,
                Step::Denied => {
                    report::warn(&format!("관리자 권한으로 켠 앱이라 옮기지 못함 ({})", app_name(job.hwnd)));
                    denied = true;
                    false
                }
            }
        });
        denied
    }
}

impl Job {
    /// 최대화를 풀면서 새 모니터로 보낸 다음, 도착하면 거기서 다시 최대화한다.
    fn zoom_step(&mut self, normal: Rect) -> Step {
        self.tries += 1;
        let Some(now) = window_rect(self.hwnd) else { return Step::Done };
        if self.tries > ZOOM_TRIES {
            let title = format!("최대화한 창을 옮기지 못함 ({})", app_name(self.hwnd));
            report::error(&title, &format!("목표 {}, 실제 {now}", self.target));
            return Step::Done;
        }
        // SAFETY: 기다리지 않는 호출이라 멈춘 앱에도 걸리지 않는다.
        unsafe {
            let zoomed = IsZoomed(self.hwnd) != 0;
            trace(|| format!("최대화 옮기기 {}: 최대화 {zoomed} {now:?} → {:?}", self.tries, self.target));
            if self.tries == 1 {
                let p = WINDOWPLACEMENT {
                    length: size_of::<WINDOWPLACEMENT>() as u32,
                    flags: WPF_ASYNCWINDOWPLACEMENT,
                    showCmd: SW_SHOWNOACTIVATE as u32,
                    ptMinPosition: POINT { x: -1, y: -1 },
                    ptMaxPosition: POINT { x: -1, y: -1 },
                    rcNormalPosition: to_native(normal),
                };
                if SetWindowPlacement(self.hwnd, &p) == 0 && GetLastError() == ERROR_ACCESS_DENIED {
                    return Step::Denied;
                }
            } else if self.matched == 0 {
                let middle = Point { x: (now.left + now.right) / 2, y: (now.top + now.bottom) / 2 };
                if !zoomed && self.target.contains(middle) {
                    self.matched = 1;
                    ShowWindowAsync(self.hwnd, SW_MAXIMIZE);
                } else if self.tries.is_multiple_of(4) {
                    // 위의 한 번에 옮기는 요청이 듣지 않는 앱은 풀기와 옮기기를 따로 한다.
                    if zoomed {
                        ShowWindowAsync(self.hwnd, SW_SHOWNOACTIVATE);
                    } else {
                        let (x, y, w, h) = (normal.left, normal.top, normal.width(), normal.height());
                        let flags = SWP_NOZORDER | SWP_NOOWNERZORDER | SWP_NOACTIVATE | SWP_ASYNCWINDOWPOS;
                        SetWindowPos(self.hwnd, null_mut(), x, y, w, h, flags);
                    }
                }
            } else if zoomed {
                return Step::Done;
            }
        }
        Step::Again(30)
    }

    fn step(&mut self) -> Step {
        if let Some(normal) = self.normal {
            return self.zoom_step(normal);
        }
        let (Some(window), Some(visible)) = (window_rect(self.hwnd), visible_rect(self.hwnd)) else {
            return Step::Done;
        };
        // SAFETY: 잘못된 창이면 0을 돌려준다.
        let folded = unsafe { IsZoomed(self.hwnd) != 0 || IsIconic(self.hwnd) != 0 };
        let goal = if fixed_size(self.hwnd) {
            centered(self.target, visible.width(), visible.height())
        } else {
            self.target
        };
        if !folded && visible.near(&goal, TOLERANCE) {
            // 앱이 뒤늦게 크기를 되돌리는 일이 있어 잠시 뒤 한 번 더 본다.
            self.matched += 1;
            return if self.matched >= 2 { Step::Done } else { Step::Again(200) };
        }
        self.matched = 0;
        if self.tries >= WAITS_MS.len() || (self.tries >= 3 && self.last == Some(visible)) {
            // 최소 크기가 영역보다 큰 앱 등. 앱이 정한 크기를 받아들인다.
            let detail = format!("목표 {goal}, 실제 {visible}, 시도 {}번", self.tries);
            if !folded && settled(self.hwnd, goal) {
                report::warn(&format!("앱이 정한 크기를 따름 ({}): {detail}", app_name(self.hwnd)));
            } else {
                report::error(&format!("창을 영역에 맞추지 못함 ({})", app_name(self.hwnd)), &detail);
            }
            return Step::Done;
        }
        self.last = Some(visible);
        let wait = WAITS_MS[self.tries];
        self.tries += 1;
        if folded {
            // SAFETY: 기다리지 않는 호출이라 멈춘 앱에도 걸리지 않는다.
            unsafe { ShowWindowAsync(self.hwnd, SW_RESTORE) };
            return Step::Again(wait);
        }
        let to = with_hidden_border(goal, window, visible);
        // SAFETY: 비동기 호출. 결과는 다음 확인 때 본다.
        let ok = unsafe {
            SetWindowPos(
                self.hwnd,
                null_mut(),
                to.left,
                to.top,
                to.width(),
                to.height(),
                SWP_NOZORDER | SWP_NOOWNERZORDER | SWP_NOACTIVATE | SWP_ASYNCWINDOWPOS,
            )
        };
        // SAFETY: 바로 앞 호출의 오류를 읽는다.
        if ok == 0 && unsafe { GetLastError() } == ERROR_ACCESS_DENIED {
            return Step::Denied;
        }
        Step::Again(wait)
    }
}
