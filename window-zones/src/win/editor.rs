//! 영역 편집 창. 고치면 바로 적용되고 저장된다.
use super::app;
use super::monitors::{keys, Monitor};
use super::paint::{argb, font_name, Canvas};
use super::startup;
use super::theme::{self, mix, Theme};
use super::tray::icon;
use super::util::{cursor, key_down, module, to_native, to_rect, wide};
use crate::core::config::{Config, MAX_GAP};
use crate::core::geometry::{Point, Rect};
use crate::core::layout::{presets, Axis, Divider, Node, MAX_ZONES};
use std::cell::RefCell;
use std::ptr::{null, null_mut};
use windows_sys::Win32::Foundation::*;
use windows_sys::Win32::Graphics::Dwm::{DwmSetWindowAttribute, DWMWA_USE_IMMERSIVE_DARK_MODE};
use windows_sys::Win32::Graphics::Gdi::*;
use windows_sys::Win32::UI::Controls::WM_MOUSELEAVE;
use windows_sys::Win32::UI::HiDpi::AdjustWindowRectExForDpi;
use windows_sys::Win32::UI::Input::KeyboardAndMouse::*;
use windows_sys::Win32::UI::WindowsAndMessaging::*;

/// 배율 100% 기준 크기
const WIDTH: i32 = 880;
const HEIGHT: i32 = 592;
const STYLE: u32 = WS_OVERLAPPED | WS_CAPTION | WS_SYSMENU | WS_MINIMIZEBOX;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
enum Action {
    Monitor(usize),
    Preset(usize),
    SplitColumns,
    SplitRows,
    Remove,
    Undo,
    GapLess,
    GapMore,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
enum Hit {
    Nothing,
    Button(Action),
    Zone(usize),
    Divider(usize),
}

struct Button {
    action: Action,
    rect: Rect,
    label: String,
    enabled: bool,
    selected: bool,
}

/// 지금 그려질 모든 것의 위치
struct View {
    buttons: Vec<Button>,
    canvas: Rect,
    zones: Vec<Rect>,
    dividers: Vec<Divider>,
}

struct Editor {
    hwnd: HWND,
    scale: f32,
    theme: Theme,
    config: Config,
    monitors: Vec<Monitor>,
    current: usize,
    selected: usize,
    undo: Vec<Config>,
    hover: Hit,
    pressed: Option<Action>,
    /// 끄는 중인 경계와, 끌기 전 설정
    dragging: Option<(Divider, Config)>,
    /// 키보드로 고른 단추
    focus: Option<Action>,
    failed: bool,
    conflict: bool,
}

thread_local! {
    static EDITOR: RefCell<Option<Editor>> = const { RefCell::new(None) };
}

fn with<R>(f: impl FnOnce(&mut Editor) -> R) -> Option<R> {
    EDITOR.with(|e| e.try_borrow_mut().ok()?.as_mut().map(f))
}

fn point(lparam: LPARAM) -> Point {
    Point { x: (lparam & 0xffff) as i16 as i32, y: (lparam >> 16 & 0xffff) as i16 as i32 }
}

impl Editor {
    fn px(&self, v: i32) -> i32 {
        (v as f32 * self.scale).round() as i32
    }

    fn rect(&self, x: i32, y: i32, w: i32, h: i32) -> Rect {
        Rect::new(self.px(x), self.px(y), self.px(x + w), self.px(y + h))
    }

    fn layout(&self) -> Node {
        match self.monitors.get(self.current) {
            Some(m) => self.config.layout(&m.key, &keys(&self.monitors)),
            None => Node::Zone,
        }
    }

    fn view(&self) -> View {
        let layout = self.layout();
        let count = layout.count();
        let mut buttons = Vec::new();
        let mut add = |action, rect, label: &str, enabled, selected| {
            buttons.push(Button { action, rect, label: label.into(), enabled, selected });
        };
        let n = self.monitors.len().max(1) as i32;
        let tab = 272.min((832 - 8 * (n - 1)) / n);
        for (i, m) in self.monitors.iter().enumerate() {
            let rect = self.rect(24 + i as i32 * (tab + 8), 20, tab, 36);
            add(Action::Monitor(i), rect, &app::monitor_name(i, m), true, i == self.current);
        }
        for (i, (name, node)) in presets().iter().enumerate() {
            let (col, row) = (i as i32 % 2, i as i32 / 2);
            let rect = self.rect(24 + col * 108, 100 + row * 90, 100, 84);
            add(Action::Preset(i), rect, name, true, *node == layout);
        }
        let more = count < MAX_ZONES;
        add(Action::SplitColumns, self.rect(256, 476, 136, 40), "좌우로 나누기", more, false);
        add(Action::SplitRows, self.rect(400, 476, 148, 40), "위아래로 나누기", more, false);
        add(Action::Remove, self.rect(556, 476, 112, 40), "영역 지우기", count > 1, false);
        add(Action::Undo, self.rect(676, 476, 100, 40), "되돌리기", !self.undo.is_empty(), false);
        add(Action::GapLess, self.rect(136, 476, 44, 40), "−", self.config.gap > 0, false);
        add(Action::GapMore, self.rect(188, 476, 44, 40), "+", self.config.gap < MAX_GAP, false);

        let space = self.rect(256, 100, 600, 354);
        let (canvas, gap) = match self.monitors.get(self.current) {
            Some(m) => {
                let ratio = (space.width() as f32 / m.work.width().max(1) as f32)
                    .min(space.height() as f32 / m.work.height().max(1) as f32);
                let (w, h) = ((m.work.width() as f32 * ratio) as i32, (m.work.height() as f32 * ratio) as i32);
                let x = space.left + (space.width() - w) / 2;
                let y = space.top + (space.height() - h) / 2;
                let gap = (m.px(self.config.gap) as f32 * ratio).round() as i32;
                // 간격이 0이어도 칸이 구분되도록 최소한은 띄운다.
                (Rect::new(x, y, x + w, y + h), gap.max(self.px(2)))
            }
            None => (space, 0),
        };
        View { buttons, canvas, zones: layout.zones(canvas, gap), dividers: layout.dividers(canvas) }
    }

    fn hit(&self, view: &View, p: Point) -> Hit {
        if let Some(b) = view.buttons.iter().find(|b| b.enabled && b.rect.contains(p)) {
            return Hit::Button(b.action);
        }
        if !view.canvas.contains(p) {
            return Hit::Nothing;
        }
        let near = view.dividers.iter().enumerate().map(|(i, d)| (d.line.distance(p), i)).min();
        match near {
            Some((distance, i)) if distance <= self.px(6) => Hit::Divider(i),
            _ => view.zones.iter().position(|z| z.contains(p)).map_or(Hit::Nothing, Hit::Zone),
        }
    }

    fn redraw(&self) {
        // SAFETY: 자기 창이다.
        unsafe { InvalidateRect(self.hwnd, null(), 0) };
    }

    fn remember(&mut self, before: Config) {
        if before != self.config {
            self.undo.push(before);
            if self.undo.len() > 100 {
                self.undo.remove(0);
            }
        }
    }

    fn apply(&mut self) {
        self.selected = self.selected.min(self.layout().count() - 1);
        self.failed = !app::store(self.config.clone());
        self.redraw();
    }

    fn edit(&mut self, change: impl FnOnce(&mut Node, usize)) {
        let Some(m) = self.monitors.get(self.current) else { return };
        let (key, before) = (m.key.clone(), self.config.clone());
        let mut layout = self.layout();
        change(&mut layout, self.selected);
        if layout != self.layout() {
            self.config.set_layout(&key, layout);
            self.remember(before);
        }
        self.apply();
    }

    fn act(&mut self, action: Action) {
        match action {
            Action::Monitor(i) => {
                self.current = i;
                self.selected = 0;
                self.redraw();
            }
            Action::Preset(i) => self.edit(|l, _| *l = presets().swap_remove(i).1),
            Action::SplitColumns => self.edit(|l, i| {
                l.split_zone(i, Axis::Columns);
            }),
            Action::SplitRows => self.edit(|l, i| {
                l.split_zone(i, Axis::Rows);
            }),
            Action::Remove => self.edit(|l, i| {
                l.remove_zone(i);
            }),
            Action::Undo => {
                if let Some(c) = self.undo.pop() {
                    self.config = c;
                    self.apply();
                }
            }
            Action::GapLess | Action::GapMore => {
                let before = self.config.clone();
                let step = if action == Action::GapMore { 2 } else { -2 };
                self.config.gap = (self.config.gap + step).clamp(0, MAX_GAP);
                self.remember(before);
                self.apply();
            }
        }
    }

    fn mouse_down(&mut self, p: Point) {
        let view = self.view();
        self.focus = None;
        match self.hit(&view, p) {
            Hit::Button(a) => self.pressed = Some(a),
            Hit::Zone(i) => self.selected = i,
            Hit::Divider(i) => self.dragging = Some((view.dividers[i].clone(), self.config.clone())),
            Hit::Nothing => return,
        }
        // SAFETY: 창 밖으로 나가도 마우스를 계속 받는다.
        unsafe { SetCapture(self.hwnd) };
        self.redraw();
    }

    fn mouse_move(&mut self, p: Point) {
        if let Some((divider, _)) = &self.dragging {
            let Some(m) = self.monitors.get(self.current) else { return };
            let canvas = self.view().canvas;
            // 딱 떨어지는 값으로 맞추기 쉽게 1% 단위로 움직인다.
            let snap = |v: i32, start: i32, length: i32| {
                let percent = ((v - start) as f32 * 100.0 / length.max(1) as f32).round();
                percent as i32
            };
            let to = Point {
                x: snap(p.x, canvas.left, canvas.width()) * 100,
                y: snap(p.y, canvas.top, canvas.height()) * 100,
            };
            let mut layout = self.layout();
            layout.move_divider(Rect::new(0, 0, 10_000, 10_000), divider, to);
            let key = m.key.clone();
            self.config.set_layout(&key, layout);
            self.redraw();
            return;
        }
        let hover = self.hit(&self.view(), p);
        if hover != self.hover {
            self.hover = hover;
            self.redraw();
        }
    }

    fn mouse_up(&mut self, p: Point) {
        if let Some((_, before)) = self.dragging.take() {
            self.remember(before);
            self.apply();
        } else if let Some(a) = self.pressed.take() {
            if self.hit(&self.view(), p) == Hit::Button(a) {
                self.act(a);
            }
            self.redraw();
        }
    }

    /// 끌기가 중간에 끊기면 원래대로 되돌린다.
    fn cancel_drag(&mut self) {
        if let Some((_, before)) = self.dragging.take() {
            self.config = before;
        }
        self.pressed = None;
        self.redraw();
    }

    /// 창을 닫아야 하면 true.
    fn key(&mut self, key: u16) -> bool {
        let control = key_down(VK_CONTROL);
        match key {
            VK_ESCAPE if self.dragging.is_some() => self.cancel_drag(),
            VK_ESCAPE => return true,
            VK_DELETE => self.act(Action::Remove),
            VK_Z if control => self.act(Action::Undo),
            VK_TAB => {
                let ready: Vec<Action> = self.view().buttons.iter().filter(|b| b.enabled).map(|b| b.action).collect();
                let n = ready.len();
                let now = self.focus.and_then(|f| ready.iter().position(|a| *a == f));
                let next = match (now, key_down(VK_SHIFT)) {
                    (None, false) => 0,
                    (None, true) => n - 1,
                    (Some(i), false) => (i + 1) % n,
                    (Some(i), true) => (i + n - 1) % n,
                };
                self.focus = Some(ready[next]);
                self.redraw();
            }
            VK_RETURN | VK_SPACE => {
                if let Some(a) = self.focus {
                    self.act(a);
                }
            }
            VK_LEFT | VK_UP | VK_RIGHT | VK_DOWN => {
                let n = self.layout().count();
                let step = if key == VK_LEFT || key == VK_UP { n - 1 } else { 1 };
                self.selected = (self.selected + step) % n;
                self.redraw();
            }
            _ => {}
        }
        false
    }

    fn paint(&self, dc: HDC, size: Rect) {
        let t = &self.theme;
        let view = self.view();
        let normal = Font::new(self.px(14), 400);
        let bold = Font::new(self.px(14), 600);
        let small = Font::new(self.px(12), 400);
        // SAFETY: 붓은 바로 해제한다.
        unsafe {
            let brush = CreateSolidBrush(colorref(t.background));
            FillRect(dc, &to_native(size), brush);
            DeleteObject(brush as _);
            SetBkMode(dc, TRANSPARENT as _);
        }
        {
            let canvas = Canvas::on_dc(dc);
            for b in &view.buttons {
                self.paint_button(&canvas, b);
            }
            self.paint_zones(&canvas, &view);
        }
        // 글자는 도형을 모두 그린 뒤에 올린다.
        text(dc, &bold, t.text, self.rect(24, 70, 208, 24), "준비된 배치", DT_LEFT);
        text(dc, &bold, t.text, self.rect(256, 70, 600, 24), "영역 (누르면 선택, 경계를 끌면 크기 조절)", DT_LEFT);
        let gap = format!("간격 {}", self.config.gap);
        text(dc, &bold, t.text, self.rect(24, 476, 104, 40), &gap, DT_LEFT);
        for b in &view.buttons {
            let preset = matches!(b.action, Action::Preset(_));
            let color = if !b.enabled {
                mix(t.muted, t.background, 50)
            } else if b.selected && !preset {
                t.on_accent
            } else {
                t.text
            };
            let rect = if preset { Rect::new(b.rect.left, b.rect.bottom - self.px(26), b.rect.right, b.rect.bottom - self.px(3)) } else { b.rect };
            text(dc, if preset { &small } else { &normal }, color, rect.inset(self.px(2)), &b.label, DT_CENTER);
        }
        if let Some(m) = self.monitors.get(self.current) {
            let real = self.layout().zones(m.work, m.px(self.config.gap));
            for (i, (z, r)) in view.zones.iter().zip(&real).enumerate() {
                let line = self.px(20);
                let middle = (z.top + z.bottom) / 2;
                let roomy = z.height() >= line * 2;
                let first = if roomy { Rect::new(z.left, middle - line, z.right, middle) } else { *z };
                text(dc, &bold, t.text, first, &(i + 1).to_string(), DT_CENTER);
                if roomy {
                    let second = Rect::new(z.left, middle, z.right, middle + line);
                    text(dc, &small, t.muted, second, &format!("{} × {}", r.width(), r.height()), DT_CENTER);
                }
            }
        }
        let (color, message) = if self.failed {
            (t.text, "설정 파일을 저장하지 못했어요. 지금은 적용되지만 다시 켜면 사라집니다.")
        } else if self.conflict {
            (t.text, "FancyZones가 함께 켜져 있어요. PowerToys 설정에서 FancyZones를 꺼 주세요.")
        } else {
            (t.muted, "Shift를 누른 채 창을 끌면 이 영역이 나타나요. 경계에 놓으면 두 영역을 합쳐 채웁니다. 바꾼 내용은 바로 저장돼요.")
        };
        text(dc, &normal, color, self.rect(24, 536, 832, 32), message, DT_LEFT);
    }

    fn paint_button(&self, canvas: &Canvas, b: &Button) {
        let t = &self.theme;
        let radius = 6.0 * self.scale;
        let preset = matches!(b.action, Action::Preset(_));
        let hovered = self.hover == Hit::Button(b.action);
        let mut fill = if b.selected && !preset { t.accent } else { t.control };
        if !b.enabled {
            fill = t.background;
        } else if self.pressed == Some(b.action) || hovered {
            fill = if b.selected && !preset { mix(t.accent, t.on_accent, 12) } else { t.hover };
        }
        let line = if b.selected { (2.0 * self.scale, argb(255, t.accent)) } else { (self.scale, argb(255, t.border)) };
        canvas.round(b.rect, radius, Some(argb(255, fill)), Some(line));
        if let Action::Preset(i) = b.action {
            let area = Rect::new(
                b.rect.left + self.px(12),
                b.rect.top + self.px(10),
                b.rect.right - self.px(12),
                b.rect.bottom - self.px(28),
            );
            let color = if b.selected { t.accent } else { mix(t.muted, t.control, 35) };
            for z in &presets()[i].1.zones(area.inset(-self.px(2)), self.px(2)) {
                canvas.round(*z, 2.0 * self.scale, Some(argb(255, color)), None);
            }
        }
        if self.focus == Some(b.action) {
            canvas.round(b.rect.inset(-self.px(3)), radius + 3.0 * self.scale, None, Some((2.0 * self.scale, argb(255, t.text))));
        }
    }

    fn paint_zones(&self, canvas: &Canvas, view: &View) {
        let t = &self.theme;
        let radius = 6.0 * self.scale;
        canvas.round(view.canvas.inset(-self.px(2)), radius, Some(argb(255, mix(t.border, t.background, 30))), None);
        for (i, z) in view.zones.iter().enumerate() {
            let hovered = self.hover == Hit::Zone(i);
            let selected = i == self.selected;
            let fill = match (selected, hovered) {
                (true, _) => mix(t.panel, t.accent, 22),
                (false, true) => t.hover,
                _ => t.panel,
            };
            let line = if selected { (2.0 * self.scale, argb(255, t.accent)) } else { (self.scale, argb(255, t.border)) };
            canvas.round(*z, 4.0 * self.scale, Some(argb(255, fill)), Some(line));
        }
        let active = match (&self.dragging, self.hover) {
            (Some((d, _)), _) => view.dividers.iter().find(|v| v.same_as(d)),
            (None, Hit::Divider(i)) => view.dividers.get(i),
            _ => None,
        };
        if let Some(d) = active {
            let half = self.px(2).max(1);
            canvas.round(d.line.inset(-half), half as f32, Some(argb(255, t.accent)), None);
        }
    }

    fn cursor_name(&self) -> *const u16 {
        let axis = match (&self.dragging, self.hover) {
            (Some((d, _)), _) => Some(d.axis),
            (None, Hit::Divider(i)) => self.view().dividers.get(i).map(|d| d.axis),
            (None, Hit::Button(_)) => return IDC_HAND,
            _ => None,
        };
        match axis {
            Some(Axis::Columns) => IDC_SIZEWE,
            Some(Axis::Rows) => IDC_SIZENS,
            None => IDC_ARROW,
        }
    }

    fn update_theme(&mut self) {
        self.theme = theme::current();
        let dark = self.theme.dark as i32;
        // SAFETY: BOOL 하나를 넘긴다.
        unsafe { DwmSetWindowAttribute(self.hwnd, DWMWA_USE_IMMERSIVE_DARK_MODE as u32, &dark as *const i32 as *const _, 4) };
        self.redraw();
    }
}

fn colorref(rgb: u32) -> u32 {
    (rgb & 0xff) << 16 | rgb & 0xff00 | rgb >> 16 & 0xff
}

struct Font(HFONT);

impl Font {
    fn new(size: i32, weight: i32) -> Self {
        // SAFETY: 글꼴 이름은 호출이 끝날 때까지 살아 있다.
        Self(unsafe {
            CreateFontW(
                -size,
                0,
                0,
                0,
                weight,
                0,
                0,
                0,
                DEFAULT_CHARSET as u32,
                OUT_DEFAULT_PRECIS as u32,
                CLIP_DEFAULT_PRECIS as u32,
                CLEARTYPE_QUALITY as u32,
                0,
                wide(font_name()).as_ptr(),
            )
        })
    }
}

impl Drop for Font {
    fn drop(&mut self) {
        // SAFETY: 이 구조체만 갖고 있다.
        unsafe { DeleteObject(self.0 as _) };
    }
}

fn text(dc: HDC, font: &Font, color: u32, rect: Rect, s: &str, align: u32) {
    let s: Vec<u16> = s.encode_utf16().collect();
    let mut r = to_native(rect);
    // SAFETY: 길이를 함께 넘기며, 쓰고 나면 원래 글꼴로 돌린다.
    unsafe {
        let old = SelectObject(dc, font.0 as _);
        SetTextColor(dc, colorref(color));
        DrawTextW(dc, s.as_ptr(), s.len() as i32, &mut r, align | DT_SINGLELINE | DT_VCENTER | DT_END_ELLIPSIS | DT_NOPREFIX);
        SelectObject(dc, old);
    }
}

unsafe extern "system" fn proc(hwnd: HWND, message: u32, wparam: WPARAM, lparam: LPARAM) -> LRESULT {
    match message {
        WM_PAINT => {
            let mut ps = PAINTSTRUCT::default();
            let dc = BeginPaint(hwnd, &mut ps);
            let mut r = RECT::default();
            GetClientRect(hwnd, &mut r);
            // 깜빡이지 않도록 메모리에 다 그린 뒤 한 번에 옮긴다.
            let memory = CreateCompatibleDC(dc);
            let bitmap = CreateCompatibleBitmap(dc, r.right, r.bottom);
            let old = SelectObject(memory, bitmap as _);
            with(|e| e.paint(memory, to_rect(r)));
            BitBlt(dc, 0, 0, r.right, r.bottom, memory, 0, 0, SRCCOPY);
            SelectObject(memory, old);
            DeleteObject(bitmap as _);
            DeleteDC(memory);
            EndPaint(hwnd, &ps);
        }
        WM_ERASEBKGND => return 1,
        WM_LBUTTONDOWN => {
            with(|e| e.mouse_down(point(lparam)));
        }
        WM_MOUSEMOVE => {
            let mut t = TRACKMOUSEEVENT {
                cbSize: size_of::<TRACKMOUSEEVENT>() as u32,
                dwFlags: TME_LEAVE,
                hwndTrack: hwnd,
                dwHoverTime: 0,
            };
            TrackMouseEvent(&mut t);
            with(|e| e.mouse_move(point(lparam)));
        }
        WM_LBUTTONUP => {
            with(|e| e.mouse_up(point(lparam)));
            ReleaseCapture();
        }
        WM_CAPTURECHANGED => {
            with(|e| e.cancel_drag());
        }
        WM_MOUSELEAVE => {
            with(|e| {
                e.hover = Hit::Nothing;
                e.redraw();
            });
        }
        WM_SETCURSOR if lparam as u32 & 0xffff == HTCLIENT => {
            SetCursor(LoadCursorW(null_mut(), with(|e| e.cursor_name()).unwrap_or(IDC_ARROW)));
            return 1;
        }
        WM_KEYDOWN => {
            if with(|e| e.key(wparam as u16)) == Some(true) {
                DestroyWindow(hwnd);
            }
        }
        WM_SETTINGCHANGE => {
            with(|e| e.update_theme());
        }
        WM_DPICHANGED => {
            let r = to_rect(*(lparam as *const RECT));
            with(|e| e.scale = (wparam & 0xffff) as f32 / 96.0);
            SetWindowPos(hwnd, null_mut(), r.left, r.top, r.width(), r.height(), SWP_NOZORDER | SWP_NOACTIVATE);
        }
        WM_DESTROY => {
            EDITOR.with(|e| {
                if let Ok(mut e) = e.try_borrow_mut() {
                    *e = None;
                }
            });
        }
        _ => return DefWindowProcW(hwnd, message, wparam, lparam),
    }
    0
}

pub fn open() {
    if let Some(hwnd) = with(|e| e.hwnd) {
        // SAFETY: 이미 떠 있는 자기 창을 앞으로 가져온다.
        unsafe {
            ShowWindow(hwnd, SW_RESTORE);
            SetForegroundWindow(hwnd);
        }
        return;
    }
    let (config, monitors) = app::snapshot();
    let here = cursor().unwrap_or_default();
    let current = (0..monitors.len()).min_by_key(|&i| monitors[i].bounds.distance(here)).unwrap_or(0);
    let Some(m) = monitors.get(current).cloned() else { return };
    // 배율이 큰 작은 화면에서도 창이 다 보이게 한다.
    let scale = m.scale.min(m.work.width() as f32 / (WIDTH + 20) as f32).min(m.work.height() as f32 / (HEIGHT + 50) as f32);
    let class = wide("WindowZones.Editor");
    // SAFETY: 문자열과 구조체는 호출이 끝날 때까지 살아 있다.
    unsafe {
        let wc = WNDCLASSEXW {
            cbSize: size_of::<WNDCLASSEXW>() as u32,
            lpfnWndProc: Some(proc),
            hInstance: module(),
            lpszClassName: class.as_ptr(),
            hIcon: icon((32.0 * m.scale) as i32),
            hIconSm: icon((16.0 * m.scale) as i32),
            ..Default::default()
        };
        RegisterClassExW(&wc);
        let mut r = RECT { left: 0, top: 0, right: (WIDTH as f32 * scale) as i32, bottom: (HEIGHT as f32 * scale) as i32 };
        AdjustWindowRectExForDpi(&mut r, STYLE, 0, 0, (m.scale * 96.0) as u32);
        let (w, h) = (r.right - r.left, r.bottom - r.top);
        let hwnd = CreateWindowExW(
            0,
            class.as_ptr(),
            wide("창맞춤 · 영역 편집").as_ptr(),
            STYLE,
            m.work.left + (m.work.width() - w) / 2,
            m.work.top + (m.work.height() - h) / 2,
            w,
            h,
            null_mut(),
            null_mut(),
            module(),
            null(),
        );
        if hwnd.is_null() {
            return;
        }
        EDITOR.with(|e| {
            *e.borrow_mut() = Some(Editor {
                hwnd,
                scale,
                theme: theme::current(),
                config,
                monitors,
                current,
                selected: 0,
                undo: Vec::new(),
                hover: Hit::Nothing,
                pressed: None,
                dragging: None,
                focus: None,
                failed: false,
                conflict: startup::fancyzones_running(),
            })
        });
        with(|e| e.update_theme());
        ShowWindow(hwnd, SW_SHOW);
        SetForegroundWindow(hwnd);
    }
}

/// 트레이 메뉴에서 배치를 바꿨을 때 편집 창에도 반영한다.
pub fn reload() {
    if with(|_| ()).is_none() {
        return;
    }
    let (config, _) = app::snapshot();
    with(|e| {
        let before = std::mem::replace(&mut e.config, config);
        e.remember(before);
        e.selected = e.selected.min(e.layout().count() - 1);
        e.redraw();
    });
}

pub fn monitors_changed() {
    if with(|_| ()).is_none() {
        return;
    }
    let (_, monitors) = app::snapshot();
    with(|e| {
        if monitors.is_empty() || e.monitors == monitors {
            return;
        }
        let id = e.monitors.get(e.current).map(|m| m.key.id.clone());
        e.current = monitors.iter().position(|m| Some(&m.key.id) == id.as_ref()).unwrap_or(0);
        e.monitors = monitors;
        e.dragging = None;
        e.selected = e.selected.min(e.layout().count() - 1);
        e.redraw();
    });
}
