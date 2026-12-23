//! 끌기 한 번의 상태.
use super::monitors::{self, Monitor};
use super::overlay::Overlay;
use super::util::{cursor, key_down, window_rect};
use crate::core::config::Config;
use crate::core::drag::{classify, Motion};
use crate::core::geometry::{Point, Rect};
use crate::core::layout::{pick, Selection};
use std::time::{Duration, Instant};
use windows_sys::Win32::Foundation::HWND;
use windows_sys::Win32::UI::Input::KeyboardAndMouse::{VK_LBUTTON, VK_RBUTTON, VK_SHIFT};
use windows_sys::Win32::UI::WindowsAndMessaging::*;

/// 경계에서 이 거리(배율 100% 기준) 안이면 두 영역을 합쳐 고른다.
const MERGE_DISTANCE: i32 = 16;
/// 마우스와 Shift를 거의 동시에 떼도 화면에 보이던 영역으로 간다.
const RELEASE_GRACE: Duration = Duration::from_millis(150);

pub struct Target {
    pub monitor: Monitor,
    pub selection: Selection,
}

struct Area {
    monitor: Monitor,
    zones: Vec<Rect>,
}

pub struct Session {
    pub hwnd: HWND,
    start: Rect,
    start_cursor: Point,
    maximized: bool,
    motion: Option<Motion>,
    areas: Vec<Area>,
    /// 마지막으로 화면에 보여 준 영역과 그때의 시각
    last: Option<(Instant, usize, Selection)>,
}

/// 주로 쓰는 마우스 단추. 왼손잡이 설정이면 물리적으로는 오른쪽 단추다.
fn button_down() -> bool {
    // SAFETY: 조건 없는 함수.
    let swapped = unsafe { GetSystemMetrics(SM_SWAPBUTTON) } != 0;
    key_down(if swapped { VK_RBUTTON } else { VK_LBUTTON })
}

/// 끄는 동안 창 내용을 보여 주는 설정인지. 꺼져 있으면 놓을 때까지 창이 움직이지 않는다.
fn drags_full_window() -> bool {
    let mut on = 1i32;
    // SAFETY: BOOL 하나를 받는다.
    unsafe { SystemParametersInfoW(SPI_GETDRAGFULLWINDOWS, 0, &mut on as *mut i32 as *mut _, 0) };
    on != 0
}

impl Session {
    pub fn begin(hwnd: HWND, config: &Config) -> Option<Self> {
        // SAFETY: 잘못된 창이면 모두 0이나 null을 돌려준다.
        let maximized = unsafe {
            if hwnd.is_null() || GetAncestor(hwnd, GA_ROOT) != hwnd {
                return None;
            }
            IsZoomed(hwnd) != 0
        };
        let monitors = monitors::all();
        let connected = monitors::keys(&monitors);
        let areas = monitors
            .into_iter()
            .map(|monitor| {
                let layout = config.layout(&monitor.key, &connected);
                Area { zones: layout.zones(monitor.work, monitor.px(config.gap)), monitor }
            })
            .collect();
        Some(Self { hwnd, start: window_rect(hwnd)?, start_cursor: cursor()?, maximized, motion: None, areas, last: None })
    }

    pub fn alive(&self) -> bool {
        // SAFETY: 어떤 값이든 넣을 수 있다.
        unsafe { IsWindow(self.hwnd) != 0 }
    }

    /// 지금 상태에 맞춰 표시를 갱신한다.
    pub fn update(&mut self, overlay: &mut Overlay) {
        if self.motion.is_none() {
            self.motion = window_rect(self.hwnd).and_then(|now| classify(self.start, now, self.maximized));
            if self.motion.is_none() && !drags_full_window() && cursor().is_some_and(|c| c != self.start_cursor) {
                // 창이 아직 제자리라 판별할 수 없다. 표시는 하고, 놓은 뒤 다시 확인한다.
                self.refresh(overlay);
                return;
            }
        }
        if self.motion == Some(Motion::Moving) {
            self.refresh(overlay);
        } else {
            overlay.hide();
        }
    }

    fn refresh(&mut self, overlay: &mut Overlay) {
        if !key_down(VK_SHIFT) {
            overlay.hide();
            return;
        }
        let Some(c) = cursor() else { return };
        let Some((i, area)) = self.areas.iter().enumerate().min_by_key(|(_, a)| a.monitor.bounds.distance(c)) else {
            return;
        };
        if let Some(selection) = pick(&area.zones, c, area.monitor.px(MERGE_DISTANCE)) {
            overlay.show(&area.monitor, &area.zones, &selection);
            self.last = Some((Instant::now(), i, selection));
        }
    }

    /// 끌기가 끝났을 때 맞출 영역. 맞추지 않을 상황이면 None.
    pub fn finish(mut self, overlay: &mut Overlay) -> Option<Target> {
        // 단추를 누른 채 끝났다면 Esc로 취소한 것이다.
        let cancelled = button_down();
        if !cancelled {
            self.update(overlay);
        }
        overlay.hide();
        if cancelled || self.motion == Some(Motion::Resizing) {
            return None;
        }
        let (when, i, selection) = self.last.take()?;
        if when.elapsed() > RELEASE_GRACE {
            return None;
        }
        Some(Target { monitor: self.areas.swap_remove(i).monitor, selection })
    }
}

