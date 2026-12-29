//! 끄는 동안 화면에 나타나는 반투명 영역 표시.
use super::monitors::Monitor;
use super::paint::{argb, Canvas, Surface};
use super::theme::{self, Theme};
use super::util::{module, wide};
use crate::core::geometry::Rect;
use crate::core::layout::Selection;
use std::ptr::{null, null_mut};
use windows_sys::Win32::Foundation::{HWND, POINT, SIZE};
use windows_sys::Win32::Graphics::Gdi::{AC_SRC_ALPHA, AC_SRC_OVER, BLENDFUNCTION};
use windows_sys::Win32::UI::WindowsAndMessaging::*;

struct Shown {
    area: Rect,
    zones: Vec<Rect>,
    selected: Vec<usize>,
    surface: Surface,
}

/// 영역 하나. 놓을 곳이면 고른 색으로, 나머지는 옅은 바탕색으로 칠한다. 설정 화면의 미리 보기에도 쓴다.
pub fn paint_zone(canvas: &Canvas, t: &Theme, r: Rect, scale: f32, target: bool) {
    let (fill, line) = match (target, t.dark) {
        (true, _) => (t.mark, (3.0 * scale, argb(255, t.mark))),
        (false, true) => (0x202020, (scale, argb(130, 0xffffff))),
        (false, false) => (0xffffff, (scale, argb(130, 0x404040))),
    };
    canvas.round(r, 8.0 * scale, Some(argb(theme::mark_alpha(), fill)), Some(line));
}

pub struct Overlay {
    hwnd: HWND,
    shown: Option<Shown>,
}

impl Overlay {
    pub fn new() -> Self {
        let class = wide("WindowZones.Overlay");
        // SAFETY: 문자열은 호출이 끝날 때까지 살아 있다.
        let hwnd = unsafe {
            let wc = WNDCLASSW {
                lpfnWndProc: Some(DefWindowProcW),
                hInstance: module(),
                lpszClassName: class.as_ptr(),
                ..Default::default()
            };
            RegisterClassW(&wc);
            CreateWindowExW(
                WS_EX_LAYERED | WS_EX_TRANSPARENT | WS_EX_NOACTIVATE | WS_EX_TOOLWINDOW | WS_EX_TOPMOST,
                class.as_ptr(),
                null(),
                WS_POPUP,
                0,
                0,
                0,
                0,
                null_mut(),
                null_mut(),
                module(),
                null(),
            )
        };
        Self { hwnd, shown: None }
    }

    /// 처음 끌 때 늦게 나타나지 않도록, 숨은 채로 실제와 똑같이 한 번 그려 둔다.
    pub fn warm_up(&self, monitor: &Monitor) {
        let area = monitor.work;
        if let Some(surface) = Surface::new(area.width(), area.height()) {
            let whole = Selection { zones: vec![0], rect: area };
            self.draw(&surface, monitor, &[area, area], &whole);
            self.update(&surface, area);
        }
    }

    pub fn show(&mut self, monitor: &Monitor, zones: &[Rect], selection: &Selection) {
        if let Some(s) = &self.shown {
            if s.area == monitor.work && s.zones == zones && s.selected == selection.zones {
                return;
            }
        }
        let area = monitor.work;
        let surface = match self.shown.take() {
            Some(s) if s.surface.width == area.width() && s.surface.height == area.height() => s.surface,
            _ => match Surface::new(area.width(), area.height()) {
                Some(s) => s,
                None => return,
            },
        };
        self.draw(&surface, monitor, zones, selection);
        self.present(&surface, area);
        self.shown = Some(Shown { area, zones: zones.to_vec(), selected: selection.zones.clone(), surface });
    }

    fn draw(&self, surface: &Surface, monitor: &Monitor, zones: &[Rect], selection: &Selection) {
        let t = theme::current();
        let shift = |r: Rect| {
            Rect::new(
                r.left - monitor.work.left,
                r.top - monitor.work.top,
                r.right - monitor.work.left,
                r.bottom - monitor.work.top,
            )
        };
        let canvas = surface.canvas();
        canvas.clear(0);
        for (i, z) in zones.iter().enumerate() {
            if !selection.zones.contains(&i) {
                paint_zone(&canvas, &t, shift(*z), monitor.scale, false);
            }
        }
        paint_zone(&canvas, &t, shift(selection.rect), monitor.scale, true);
    }

    fn update(&self, surface: &Surface, area: Rect) {
        let blend = BLENDFUNCTION {
            BlendOp: AC_SRC_OVER as u8,
            BlendFlags: 0,
            SourceConstantAlpha: 255,
            AlphaFormat: AC_SRC_ALPHA as u8,
        };
        let to = POINT { x: area.left, y: area.top };
        let size = SIZE { cx: surface.width, cy: surface.height };
        let from = POINT { x: 0, y: 0 };
        // SAFETY: 모든 포인터는 지역 변수를 가리킨다.
        unsafe {
            UpdateLayeredWindow(self.hwnd, null_mut(), &to, &size, surface.dc, &from, 0, &blend, ULW_ALPHA);
        }
    }

    fn present(&self, surface: &Surface, area: Rect) {
        self.update(surface, area);
        // SAFETY: 자기 창이다.
        unsafe {
            SetWindowPos(
                self.hwnd,
                HWND_TOPMOST,
                0,
                0,
                0,
                0,
                SWP_NOMOVE | SWP_NOSIZE | SWP_NOACTIVATE | SWP_SHOWWINDOW,
            );
        }
    }

    /// 숨기면서 그림 메모리도 돌려준다.
    pub fn hide(&mut self) {
        if self.shown.take().is_some() {
            // SAFETY: 자기 창이다.
            unsafe { ShowWindow(self.hwnd, SW_HIDE) };
        }
    }
}
