//! 맞춰 둔 창 사이의 조절 막대.
//!
//! 틈마다 눈에 보이지 않는 얇은 창을 하나씩 둔다. 마우스가 닿을 때만 윈도우가 알려 주므로
//! 마우스를 감시하지 않아도 된다. 다른 창의 클릭을 가로채지 않도록 항상 맞춰 둔 창 바로 위에 두고,
//! 마우스가 닿으면 두 창이 아직 제자리인지 먼저 확인한다.
use super::app;
use super::paint::{argb, Surface};
use super::place::fits;
use super::theme;
use super::util::{cursor, module, visible_rect, wide, window_rect};
use crate::core::drag::with_hidden_border;
use crate::core::geometry::{Point, Rect};
use crate::core::joint::{limits, moved};
use crate::core::layout::Axis;
use std::ptr::{null, null_mut};
use std::time::{Duration, Instant};
use windows_sys::Win32::Foundation::*;
use windows_sys::Win32::Graphics::Dwm::{DwmGetWindowAttribute, DWMWA_CLOAKED};
use windows_sys::Win32::Graphics::Gdi::{AC_SRC_ALPHA, AC_SRC_OVER, BLENDFUNCTION};
use windows_sys::Win32::UI::Controls::WM_MOUSELEAVE;
use windows_sys::Win32::UI::Input::KeyboardAndMouse::*;
use windows_sys::Win32::UI::WindowsAndMessaging::*;

/// 마우스가 닿는 두께와 창의 최소 크기(배율 100% 기준)
const GRAB: i32 = 8;
const MIN_WIDTH: i32 = 160;
const MIN_HEIGHT: i32 = 100;

#[derive(Clone, Debug, PartialEq)]
pub struct Member {
    pub hwnd: HWND,
    pub rect: Rect,
    /// 경계의 왼쪽(위쪽) 창인지
    pub before: bool,
}

/// 막대 하나가 맡은 경계
#[derive(Clone, Debug, PartialEq)]
pub struct Edge {
    pub axis: Axis,
    pub strip: Rect,
    pub members: Vec<Member>,
    pub scale: f32,
}

struct Handle {
    hwnd: HWND,
    edge: Edge,
    hot: bool,
}

/// 끌고 있는 창 하나
struct Moving {
    member: Member,
    /// 끌기 시작할 때의 창 전체와 보이는 테두리
    window: Rect,
    visible: Rect,
    asked: Rect,
    at: Instant,
}

struct Drag {
    from: Point,
    range: (i32, i32),
    delta: i32,
    windows: Vec<Moving>,
}

#[derive(Default)]
pub struct Handles {
    list: Vec<Handle>,
    drag: Option<Drag>,
}

/// 최대화·최소화되었거나 다른 가상 데스크톱에 있는 창
pub fn away(hwnd: HWND) -> bool {
    let mut cloaked = 0u32;
    // SAFETY: 잘못된 창이면 모두 0을 돌려준다.
    unsafe {
        DwmGetWindowAttribute(hwnd, DWMWA_CLOAKED as u32, &mut cloaked as *mut u32 as *mut _, 4);
        cloaked != 0 || IsZoomed(hwnd) != 0 || IsIconic(hwnd) != 0 || IsWindowVisible(hwnd) == 0
    }
}

pub fn in_place(hwnd: HWND, target: Rect) -> bool {
    !away(hwnd) && fits(hwnd, target)
}

impl Edge {
    /// 마우스가 닿는 영역. 틈이 좁아도 잡을 수 있게 넓힌다.
    fn area(&self) -> Rect {
        let grab = (GRAB as f32 * self.scale).round() as i32;
        let s = self.strip;
        match self.axis {
            Axis::Columns => {
                let extra = (grab - s.width()).max(0);
                Rect { left: s.left - extra / 2, right: s.right + extra - extra / 2, ..s }
            }
            Axis::Rows => {
                let extra = (grab - s.height()).max(0);
                Rect { top: s.top - extra / 2, bottom: s.bottom + extra - extra / 2, ..s }
            }
        }
    }

    fn shifted(&self, delta: i32) -> Edge {
        let (dx, dy) = if self.axis == Axis::Columns { (delta, 0) } else { (0, delta) };
        let s = self.strip;
        let mut out = self.clone();
        out.strip = Rect::new(s.left + dx, s.top + dy, s.right + dx, s.bottom + dy);
        for m in &mut out.members {
            m.rect = moved(self.axis, m.before, m.rect, delta);
        }
        out
    }
}

fn class_name(axis: Axis) -> Vec<u16> {
    wide(if axis == Axis::Columns { "WindowZones.HandleColumns" } else { "WindowZones.HandleRows" })
}

fn topmost(hwnd: HWND) -> bool {
    // SAFETY: 잘못된 창이면 0.
    unsafe { GetWindowLongPtrW(hwnd, GWL_EXSTYLE) as u32 & WS_EX_TOPMOST != 0 }
}

/// 앱이 허용하는 가장 작은 크기(보이는 테두리 기준).
fn minimum(hwnd: HWND, window: Rect, visible: Rect, scale: f32) -> (i32, i32) {
    let mut info = MINMAXINFO::default();
    let mut result = 0usize;
    // SAFETY: 윈도우가 구조체를 다른 프로세스로 옮겨 주는 메시지다. 멈춘 앱은 0.1초만 기다린다.
    unsafe {
        info.ptMinTrackSize = POINT { x: GetSystemMetrics(SM_CXMINTRACK), y: GetSystemMetrics(SM_CYMINTRACK) };
        SendMessageTimeoutW(
            hwnd,
            WM_GETMINMAXINFO,
            0,
            &mut info as *mut _ as LPARAM,
            SMTO_ABORTIFHUNG | SMTO_BLOCK,
            100,
            &mut result,
        );
    }
    let border = (window.width() - visible.width(), window.height() - visible.height());
    let floor = |v: i32| (v as f32 * scale).round() as i32;
    ((info.ptMinTrackSize.x - border.0).max(floor(MIN_WIDTH)), (info.ptMinTrackSize.y - border.1).max(floor(MIN_HEIGHT)))
}

impl Handle {
    fn new(edge: Edge) -> Option<Self> {
        let class = class_name(edge.axis);
        // SAFETY: 문자열과 구조체는 호출이 끝날 때까지 살아 있다.
        let hwnd = unsafe {
            let wc = WNDCLASSW {
                lpfnWndProc: Some(proc),
                hInstance: module(),
                lpszClassName: class.as_ptr(),
                hCursor: LoadCursorW(null_mut(), if edge.axis == Axis::Columns { IDC_SIZEWE } else { IDC_SIZENS }),
                ..Default::default()
            };
            RegisterClassW(&wc);
            CreateWindowExW(
                WS_EX_LAYERED | WS_EX_NOACTIVATE | WS_EX_TOOLWINDOW,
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
        if hwnd.is_null() {
            return None;
        }
        let handle = Handle { hwnd, edge, hot: false };
        handle.draw();
        // SAFETY: 자기 창이다.
        unsafe { ShowWindow(hwnd, SW_SHOWNOACTIVATE) };
        Some(handle)
    }

    fn draw(&self) {
        let area = self.edge.area();
        let Some(surface) = Surface::new(area.width(), area.height()) else { return };
        {
            let canvas = surface.canvas();
            // 완전히 투명하면 마우스가 통과하므로 눈에 띄지 않는 만큼만 칠한다.
            canvas.clear(argb(1, 0));
            if self.hot {
                let t = theme::current();
                let thick = ((4.0 * self.edge.scale).round() as i32).max(2);
                let (w, h) = (area.width(), area.height());
                let bar = match self.edge.axis {
                    Axis::Columns => Rect::new((w - thick) / 2, 0, (w - thick) / 2 + thick, h),
                    Axis::Rows => Rect::new(0, (h - thick) / 2, w, (h - thick) / 2 + thick),
                };
                canvas.round(bar, thick as f32 / 2.0, Some(argb(255, t.accent)), None);
            }
        }
        let blend = BLENDFUNCTION {
            BlendOp: AC_SRC_OVER as u8,
            BlendFlags: 0,
            SourceConstantAlpha: 255,
            AlphaFormat: AC_SRC_ALPHA as u8,
        };
        let to = POINT { x: area.left, y: area.top };
        let size = SIZE { cx: area.width(), cy: area.height() };
        let from = POINT { x: 0, y: 0 };
        // SAFETY: 모든 포인터는 지역 변수를 가리킨다.
        unsafe { UpdateLayeredWindow(self.hwnd, null_mut(), &to, &size, surface.dc, &from, 0, &blend, ULW_ALPHA) };
    }

    fn set_hot(&mut self, hot: bool) {
        if self.hot != hot {
            self.hot = hot;
            self.draw();
        }
    }
}

impl Drop for Handle {
    fn drop(&mut self) {
        // SAFETY: 이 구조체만 갖고 있는 창이다.
        unsafe { DestroyWindow(self.hwnd) };
    }
}

impl Handles {
    pub fn dragging(&self) -> bool {
        self.drag.is_some()
    }

    pub fn clear(&mut self) {
        self.drag = None;
        self.list.clear();
    }

    /// 필요한 경계에만 막대를 둔다. 그대로인 막대는 건드리지 않는다.
    pub fn set(&mut self, edges: Vec<Edge>) {
        self.list.retain(|h| edges.contains(&h.edge));
        for edge in edges {
            if !self.list.iter().any(|h| h.edge == edge) {
                self.list.extend(Handle::new(edge));
            }
        }
        for i in 0..self.list.len() {
            self.stack(i);
        }
    }

    /// 맡은 창들 가운데 가장 위에 있는 창의 바로 위에 놓는다. 그 위를 덮은 다른 창보다는 아래다.
    fn stack(&self, index: usize) {
        let Handle { hwnd, edge, .. } = &self.list[index];
        // SAFETY: 창 목록을 읽고, 자기 창의 순서만 바꾼다.
        unsafe {
            let mut top = GetTopWindow(null_mut());
            while !top.is_null() && !edge.members.iter().any(|m| m.hwnd == top) {
                top = GetWindow(top, GW_HWNDNEXT);
            }
            if top.is_null() {
                return;
            }
            let mut above = GetWindow(top, GW_HWNDPREV);
            while !above.is_null() && self.list.iter().any(|h| h.hwnd == above) {
                if above == *hwnd {
                    return;
                }
                above = GetWindow(above, GW_HWNDPREV);
            }
            let put = |after: HWND| SetWindowPos(*hwnd, after, 0, 0, 0, 0, SWP_NOMOVE | SWP_NOSIZE | SWP_NOACTIVATE);
            if !above.is_null() && topmost(above) == topmost(top) {
                put(above);
            } else {
                // 같은 층의 맨 위. 앞에 있지 않은 프로그램도 이렇게 하면 확실히 올라간다.
                put(HWND_TOPMOST);
                if !topmost(top) {
                    put(HWND_NOTOPMOST);
                }
            }
        }
    }

    /// 마우스가 막대에 닿았다. 창이 이미 다른 곳으로 갔으면 false.
    pub fn hover(&mut self, hwnd: HWND) -> bool {
        if self.drag.is_some() {
            return true;
        }
        let Some(h) = self.list.iter_mut().find(|h| h.hwnd == hwnd) else { return true };
        if !h.edge.members.iter().all(|m| in_place(m.hwnd, m.rect)) {
            return false;
        }
        h.set_hot(true);
        true
    }

    pub fn leave(&mut self, hwnd: HWND) {
        if self.drag.is_none() {
            if let Some(h) = self.list.iter_mut().find(|h| h.hwnd == hwnd) {
                h.set_hot(false);
            }
        }
    }

    /// 막대를 잡았다. 끌 수 있으면 true.
    pub fn grab(&mut self, hwnd: HWND) -> bool {
        if self.drag.is_some() || !self.hover(hwnd) {
            return false;
        }
        let Some(from) = cursor() else { return false };
        // 끄는 동안 다른 막대는 자리가 어긋나므로 치운다. 놓으면 다시 만든다.
        self.list.retain(|h| h.hwnd == hwnd);
        let Some(h) = self.list.first() else { return false };
        let (mut before, mut after, mut windows) = (Vec::new(), Vec::new(), Vec::new());
        for m in &h.edge.members {
            let (Some(window), Some(visible)) = (window_rect(m.hwnd), visible_rect(m.hwnd)) else { return false };
            let (w, height) = minimum(m.hwnd, window, visible, h.edge.scale);
            if m.before { &mut before } else { &mut after }.push((m.rect, w, height));
            windows.push(Moving { member: m.clone(), window, visible, asked: m.rect, at: Instant::now() });
        }
        let range = limits(h.edge.axis, &before, &after);
        self.drag = Some(Drag { from, range, delta: 0, windows });
        // SAFETY: 자기 창이다.
        unsafe { SetCapture(hwnd) };
        true
    }

    /// 끄는 동안 창을 따라 움직인다. 마우스를 놓쳤으면 false.
    pub fn follow(&mut self) -> bool {
        let (Some(d), Some(h)) = (&mut self.drag, self.list.first()) else { return false };
        // SAFETY: 조건 없는 함수.
        if unsafe { GetCapture() } != h.hwnd {
            return false;
        }
        let Some(c) = cursor() else { return true };
        let axis = h.edge.axis;
        let wanted = if axis == Axis::Columns { c.x - d.from.x } else { c.y - d.from.y };
        d.delta = wanted.clamp(d.range.0, d.range.1);
        let area = h.edge.shifted(d.delta).area();
        // SAFETY: 자기 창을 옮기고, 다른 앱의 창에는 기다리지 않는 요청만 보낸다.
        unsafe {
            SetWindowPos(h.hwnd, null_mut(), area.left, area.top, 0, 0, SWP_NOSIZE | SWP_NOZORDER | SWP_NOACTIVATE);
            for w in &mut d.windows {
                let want = moved(axis, w.member.before, w.member.rect, d.delta);
                // 느린 앱에 요청이 쌓이지 않도록, 앞선 요청이 반영된 뒤에 다음 것을 보낸다.
                let ready = fits(w.member.hwnd, w.asked) || w.at.elapsed() > Duration::from_millis(100);
                if want == w.asked || !ready {
                    continue;
                }
                let to = with_hidden_border(want, w.window, w.visible);
                let flags = SWP_NOZORDER | SWP_NOOWNERZORDER | SWP_NOACTIVATE | SWP_ASYNCWINDOWPOS;
                SetWindowPos(w.member.hwnd, null_mut(), to.left, to.top, to.width(), to.height(), flags);
                w.asked = want;
                w.at = Instant::now();
            }
        }
        true
    }

    /// 끌기를 마치고 각 창이 있어야 할 자리를 돌려준다. `keep`이 false면 원래 자리다.
    pub fn finish(&mut self, keep: bool) -> Vec<(HWND, Rect)> {
        let Some(d) = self.drag.take() else { return Vec::new() };
        let Some(h) = self.list.first_mut() else { return Vec::new() };
        h.edge = h.edge.shifted(if keep { d.delta } else { 0 });
        h.hot = cursor().is_some_and(|c| h.edge.area().contains(c));
        h.draw();
        h.edge.members.iter().map(|m| (m.hwnd, m.rect)).collect()
    }
}

unsafe extern "system" fn proc(hwnd: HWND, message: u32, wparam: WPARAM, lparam: LPARAM) -> LRESULT {
    match message {
        WM_MOUSEMOVE => {
            let mut t = TRACKMOUSEEVENT {
                cbSize: size_of::<TRACKMOUSEEVENT>() as u32,
                dwFlags: TME_LEAVE,
                hwndTrack: hwnd,
                dwHoverTime: 0,
            };
            TrackMouseEvent(&mut t);
            app::handle_hover(hwnd);
        }
        WM_MOUSELEAVE => app::handle_leave(hwnd),
        WM_LBUTTONDOWN => app::handle_grab(hwnd),
        WM_LBUTTONUP => {
            app::handle_release();
            ReleaseCapture();
        }
        // 막대를 눌러도 쓰던 창이 그대로 앞에 있게 한다.
        WM_MOUSEACTIVATE => return MA_NOACTIVATE as LRESULT,
        _ => return DefWindowProcW(hwnd, message, wparam, lparam),
    }
    0
}
