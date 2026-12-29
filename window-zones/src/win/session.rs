//! 끌기 한 번의 상태.
use super::monitors::{self, Monitor};
use super::overlay::Overlay;
use super::util::{cursor, key_down, tick, trace, window_rect};
use crate::core::config::{Config, DragKey};
use crate::core::drag::{classify, Motion};
use crate::core::geometry::{Point, Rect};
use crate::core::layout::{pick, Selection};
use std::sync::atomic::{AtomicUsize, Ordering::Relaxed};
use windows_sys::Win32::Foundation::HWND;
use windows_sys::Win32::UI::Input::KeyboardAndMouse::{VK_LBUTTON, VK_RBUTTON};
use windows_sys::Win32::UI::WindowsAndMessaging::*;

/// 경계에서 이 거리(배율 100% 기준) 안이면 두 영역을 합쳐 고른다.
const MERGE_DISTANCE: i32 = 16;
/// 마우스와 키를 거의 동시에 떼면 키를 누르고 있던 것으로 본다.
const RELEASE_GRACE_MS: i32 = 150;

/// 영역이 나타나게 하는 키의 `DragKey::ALL` 순서
static DRAG_KEY: AtomicUsize = AtomicUsize::new(0);

pub fn set_drag_key(key: DragKey) {
    DRAG_KEY.store(key as usize, Relaxed);
}

pub fn drag_key_name() -> &'static str {
    DragKey::ALL[DRAG_KEY.load(Relaxed)].name()
}

fn drag_key_down() -> bool {
    key_down(DragKey::ALL[DRAG_KEY.load(Relaxed)].code())
}

pub struct Target {
    pub monitor: Monitor,
    pub selection: Selection,
}

struct Area {
    monitor: Monitor,
    zones: Vec<Rect>,
}

/// 끌기가 시작된 순간의 모습. 빠르게 끌면 금세 달라지므로 알림을 받자마자 잰다.
pub struct Start {
    pub hwnd: HWND,
    rect: Rect,
    cursor: Point,
    maximized: bool,
    key_at: Option<u32>,
}

impl Start {
    pub fn measure(hwnd: HWND) -> Option<Self> {
        let key_at = drag_key_down().then(tick);
        let (rect, cursor) = (window_rect(hwnd)?, cursor()?);
        // SAFETY: 잘못된 창이면 0이나 null을 돌려준다.
        let (root, zoomed) = unsafe { (GetAncestor(hwnd, GA_ROOT), IsZoomed(hwnd)) };
        (root == hwnd).then_some(Self { hwnd, rect, cursor, maximized: zoomed != 0, key_at })
    }
}

pub struct Session {
    pub hwnd: HWND,
    start: Rect,
    start_cursor: Point,
    maximized: bool,
    motion: Option<Motion>,
    areas: Vec<Area>,
    /// 정한 키가 눌려 있는 것을 마지막으로 본 시각(윈도우를 켠 뒤 밀리초)
    key_at: Option<u32>,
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
    pub fn begin(start: Start, config: &Config) -> Self {
        let Start { hwnd, rect: start, cursor: start_cursor, maximized, key_at } = start;
        let monitors = monitors::all();
        let connected = monitors::keys(&monitors);
        let areas = monitors
            .into_iter()
            .map(|monitor| {
                let layout = config.layout(&monitor.key, &connected);
                Area { zones: layout.zones(monitor.work, monitor.px(config.gap)), monitor }
            })
            .collect();
        Self { hwnd, start, start_cursor, maximized, motion: None, areas, key_at }
    }

    pub fn alive(&self) -> bool {
        // SAFETY: 어떤 값이든 넣을 수 있다.
        unsafe { IsWindow(self.hwnd) != 0 }
    }

    /// 지금 상태에 맞춰 표시를 갱신한다.
    pub fn update(&mut self, overlay: &mut Overlay) {
        if drag_key_down() {
            self.key_at = Some(tick());
        }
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
        if !drag_key_down() {
            overlay.hide();
            return;
        }
        let Some((i, selection)) = self.under_cursor() else { return };
        let area = &self.areas[i];
        overlay.show(&area.monitor, &area.zones, &selection);
        // 처음 그릴 때 오래 걸렸더라도 그사이 키를 뗀 것으로 보지 않는다.
        self.key_at = Some(tick());
    }

    fn under_cursor(&self) -> Option<(usize, Selection)> {
        let c = cursor()?;
        let (i, area) = self.areas.iter().enumerate().min_by_key(|(_, a)| a.monitor.bounds.distance(c))?;
        Some((i, pick(&area.zones, c, area.monitor.px(MERGE_DISTANCE))?))
    }

    /// 끌기가 끝났을 때 맞출 영역. 맞추지 않을 상황이면 None.
    /// `ended`는 실제로 놓은 시각이다. 처리가 밀려도 놓기 직전에 키를 누르고 있었는지 바르게 본다.
    pub fn finish(mut self, ended: u32, overlay: &mut Overlay) -> Option<Target> {
        // 단추를 누른 채 끝났다면 Esc로 취소한 것이다.
        let cancelled = button_down();
        let ago = self.key_at.map(|t| ended.wrapping_sub(t) as i32);
        let wanted = drag_key_down() || ago.is_some_and(|ms| ms <= RELEASE_GRACE_MS);
        overlay.hide();
        trace(|| {
            let now = window_rect(self.hwnd);
            format!("끝: 취소 {cancelled} 키 {wanted} ({ago:?}ms 전) {:?} 시작 {:?} 지금 {now:?}", self.motion, self.start)
        });
        if cancelled || !wanted {
            return None;
        }
        if self.motion.is_none() {
            self.motion = window_rect(self.hwnd).and_then(|now| classify(self.start, now, self.maximized));
        }
        if self.motion != Some(Motion::Moving) {
            return None;
        }
        // 마지막으로 표시한 영역이 아니라 놓은 자리를 다시 본다. 화면 표시가 늦어져도 엉뚱한 곳으로 가지 않는다.
        let (i, selection) = self.under_cursor()?;
        Some(Target { monitor: self.areas.swap_remove(i).monitor, selection })
    }
}
