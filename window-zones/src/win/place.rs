//! 창을 영역에 맞추고, 정말 맞았는지 확인해 다시 맞춘다.
use super::util::{log, visible_rect, window_rect};
use crate::core::drag::{centered, with_hidden_border};
use crate::core::geometry::Rect;
use std::ptr::null_mut;
use std::time::{Duration, Instant};
use windows_sys::Win32::Foundation::{GetLastError, ERROR_ACCESS_DENIED, HWND};
use windows_sys::Win32::UI::WindowsAndMessaging::*;

/// 배율 변환에서 생기는 오차는 맞은 것으로 본다.
const TOLERANCE: i32 = 2;
const WAITS_MS: [u64; 6] = [30, 60, 120, 200, 300, 500];

struct Job {
    hwnd: HWND,
    target: Rect,
    tries: usize,
    matched: u8,
    last: Option<Rect>,
    due: Instant,
}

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

impl Placer {
    pub fn is_idle(&self) -> bool {
        self.jobs.is_empty()
    }

    pub fn cancel(&mut self, hwnd: HWND) {
        self.jobs.retain(|j| j.hwnd != hwnd);
    }

    pub fn add(&mut self, hwnd: HWND, target: Rect) {
        self.cancel(hwnd);
        self.jobs.push(Job { hwnd, target, tries: 0, matched: 0, last: None, due: Instant::now() });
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
                    denied = true;
                    false
                }
            }
        });
        denied
    }
}

impl Job {
    fn step(&mut self) -> Step {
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
            log(&format!("맞추지 못함: 목표 {goal:?}, 실제 {visible:?}, 시도 {}", self.tries));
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
