//! 영역 편집과 설정 창. 고치면 바로 적용되고 저장된다.
mod settings;

use super::app;
use super::monitors::{keys, Monitor};
use super::paint::{argb, font_name, Canvas};
use super::report;
use super::session::drag_key_name;
use super::startup;
use super::theme::{self, mix, Theme};
use super::tray::icon;
use super::util::{cursor, from_wide, key_down, module, to_native, to_rect, wide, window_rect};
use crate::core::config::{Config, DragKey, ThemeMode, FONT_SIZE, MAX_GAP, MAX_MINE, MAX_NAME};
use crate::core::geometry::{Point, Rect};
use crate::core::hotkey::{Hotkey, Swap};
use crate::core::journal::Summary;
use crate::core::layout::{presets, Axis, Divider, Node, MAX_ZONES};
use std::cell::RefCell;
use std::path::PathBuf;
use std::ptr::{null, null_mut};
use windows_sys::Win32::Foundation::*;
use windows_sys::Win32::Graphics::Dwm::{DwmSetWindowAttribute, DWMWA_USE_IMMERSIVE_DARK_MODE};
use windows_sys::Win32::Graphics::Gdi::*;
use windows_sys::Win32::UI::Controls::Dialogs::*;
use windows_sys::Win32::UI::Controls::{EM_SETLIMITTEXT, EM_SETSEL, WM_MOUSELEAVE};
use windows_sys::Win32::UI::HiDpi::{AdjustWindowRectExForDpi, GetDpiForWindow};
use windows_sys::Win32::UI::Input::KeyboardAndMouse::*;
use windows_sys::Win32::UI::Shell::{DefSubclassProc, SetWindowSubclass};
use windows_sys::Win32::UI::WindowsAndMessaging::*;

/// 처음 크기이자 가장 작은 크기(배율 100% 기준). 더 키우면 영역 그림과 배치 카드가 함께 커진다.
const WIDTH: i32 = 880;
const HEIGHT: i32 = 592;
const STYLE: u32 = WS_OVERLAPPEDWINDOW;
const MARGIN: i32 = 24;
/// 이름 칸의 자리
const NAME_X: i32 = 72;
const NAME_WIDTH: i32 = 280;
const TOP: i32 = 100;
const THEMES: [(ThemeMode, &str); 3] =
    [(ThemeMode::System, "자동"), (ThemeMode::Light, "라이트"), (ThemeMode::Dark, "다크")];

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
enum Action {
    Monitor(usize),
    /// 설정 화면을 열고 닫는다
    Settings,
    Theme(ThemeMode),
    /// 왼쪽 열에 내 배치를 보일지
    Shelf(bool),
    Preset(usize),
    Mine(usize),
    Forget(usize),
    SplitColumns,
    SplitRows,
    Remove,
    Undo,
    GapLess,
    GapMore,
    /// 이름 칸을 연다
    Keep,
    /// 이름 칸을 닫는다. true면 저장한다.
    Named(bool),
    Export,
    Import,
    /// 새 단축키를 누르기를 기다린다
    Hotkey(Swap),
    /// 글꼴 목록을 펼치거나 접는다
    Fonts,
    /// 펼친 목록에서 고른 글꼴
    Font(usize),
    FontSize(i32),
    /// 영역 표시의 색. None이면 윈도우 강조색.
    Mark(Option<u32>),
    Strength(i32),
    DragKey(DragKey),
    Handles,
    Autostart,
    Alerts,
    OpenLog,
    ClearLog,
    Reset,
}

/// 다른 창을 띄우는 일. 그동안에도 메시지가 돌기 때문에 상태를 잡지 않은 채로 한다.
#[derive(Clone, Copy)]
enum Later {
    OpenName,
    CloseName { save: bool },
    Export,
    Import,
    OpenLog,
}

/// 이름 칸이 Enter나 Esc를 받았다는 알림. wparam이 1이면 저장.
const MSG_NAMED: u32 = WM_APP + 20;
/// 글자 크기가 바뀌어 창 크기를 다시 맞춰야 한다는 알림
const MSG_FIT: u32 = WM_APP + 21;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
enum Hit {
    Nothing,
    Button(Action),
    Zone(usize),
    Divider(usize),
}

/// 창 크기에 따라 달라지는 자리(배율 100% 기준)
struct Frame {
    width: i32,
    height: i32,
    /// 배치 카드 하나의 크기
    card: (i32, i32),
    /// 영역 그림이 시작하는 곳
    x: i32,
    /// 영역 그림이 끝나는 곳
    bottom: i32,
}

impl Frame {
    fn new(width: i32, height: i32) -> Self {
        let (width, height) = (width.max(WIDTH), height.max(HEIGHT));
        let bottom = height - 138;
        // 카드 네 줄이 영역 그림과 같은 높이를 채운다. 원래 비율로 넓히되 왼쪽 열이 너무 넓어지지는 않게 한다.
        let card_height = (bottom + 6 - TOP) / 4 - 6;
        let card_width = (card_height * 100 / 84).min((width * 28 / 100 - 8) / 2).max(100);
        Self { width, height, card: (card_width, card_height), x: MARGIN + card_width * 2 + 8 + 24, bottom }
    }

    /// 배치 카드 열의 너비
    fn column(&self) -> i32 {
        self.card.0 * 2 + 8
    }
}

struct Button {
    action: Action,
    rect: Rect,
    label: String,
    enabled: bool,
    selected: bool,
}

impl Button {
    /// 골랐을 때 강조색으로 채우는지. 배치 카드와 화면 색 단추는 테두리로만 나타낸다.
    fn filled(&self) -> bool {
        let outlined = matches!(
            self.action,
            Action::Theme(_)
                | Action::Shelf(_)
                | Action::Hotkey(_)
                | Action::Fonts
                | Action::Mark(_)
                | Action::DragKey(_)
        );
        !self.is_card() && !self.is_switch() && !outlined
    }

    fn is_switch(&self) -> bool {
        matches!(self.action, Action::Handles | Action::Autostart | Action::Alerts)
    }

    /// 글꼴에 없을 수 있는 기호는 글자 대신 선으로 그린다. 가운데를 (0, 0)으로 한 점들.
    fn icon(&self) -> &'static [&'static [(f32, f32)]] {
        const MINUS: &[(f32, f32)] = &[(-5.0, 0.0), (5.0, 0.0)];
        match self.action {
            Action::GapLess | Action::FontSize(-1) | Action::Strength(-10) => &[MINUS],
            Action::GapMore | Action::FontSize(_) | Action::Strength(_) => &[MINUS, &[(0.0, -5.0), (0.0, 5.0)]],
            Action::Forget(_) => &[&[(-3.5, -3.5), (3.5, 3.5)], &[(-3.5, 3.5), (3.5, -3.5)]],
            Action::Fonts => &[&[(-4.0, -2.0), (0.0, 2.0), (4.0, -2.0)]],
            _ => &[],
        }
    }

    fn is_card(&self) -> bool {
        matches!(self.action, Action::Preset(_) | Action::Mine(_))
    }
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
    /// 모니터 배율에 글자 크기를 곱한 값. 단추와 창도 글자와 함께 커져서 글자가 잘리지 않는다.
    scale: f32,
    /// 모니터 배율
    dpi: f32,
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
    /// 왼쪽 열에 준비된 배치 대신 내 배치를 보이는 중
    mine: bool,
    /// 배치 이름을 적는 칸
    name: Option<(HWND, Font)>,
    later: Option<Later>,
    /// 새 단축키를 기다리는 중
    choosing: Option<Swap>,
    /// 방금 한 일의 결과. 다음에 무언가를 누를 때까지 보인다.
    note: Option<String>,
    failed: bool,
    conflict: bool,
    /// 설정 화면을 보이는 중
    settings: bool,
    picker: Option<settings::Picker>,
    autostart: bool,
    /// 기록 파일이 없으면 None
    journal: Option<Summary>,
    /// 처음 값으로 돌리기 직전의 설정. 다른 것을 바꾸기 전까지 취소할 수 있다.
    before_reset: Option<Config>,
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

    fn frame(&self) -> Frame {
        let mut r = RECT::default();
        // SAFETY: 자기 창의 크기를 받는다.
        unsafe { GetClientRect(self.hwnd, &mut r) };
        Frame::new((r.right as f32 / self.scale) as i32, (r.bottom as f32 / self.scale) as i32)
    }

    fn name_box(&self) -> Rect {
        self.rect(NAME_X, self.frame().height - 56, NAME_WIDTH, 32)
    }

    /// 글자 크기가 `size`일 때의 배율. 작은 화면에서도 창이 다 보이게 한다.
    fn fit_scale(&self, size: i32) -> f32 {
        let work = self.monitor_here().map_or(Rect::new(0, 0, 1920, 1080), |m| m.work);
        fit_scale(self.dpi, size, work)
    }

    /// 이 창이 떠 있는 모니터
    fn monitor_here(&self) -> Option<&Monitor> {
        let r = window_rect(self.hwnd)?;
        let middle = Point { x: (r.left + r.right) / 2, y: (r.top + r.bottom) / 2 };
        self.monitors.iter().min_by_key(|m| m.bounds.distance(middle))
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
        let f = self.frame();
        let mut buttons = Vec::new();
        let mut add = |action, rect, label: &str, enabled, selected| {
            buttons.push(Button { action, rect, label: label.into(), enabled, selected });
        };
        let n = self.monitors.len().max(1) as i32;
        let settings = f.width - MARGIN - 96;
        let tab = 272.min((settings - 16 - MARGIN - 8 * (n - 1)) / n);
        for (i, m) in self.monitors.iter().enumerate() {
            let rect = self.rect(MARGIN + i as i32 * (tab + 8), 20, tab, 36);
            add(Action::Monitor(i), rect, &app::monitor_name(i, m), true, i == self.current && !self.settings);
        }
        add(Action::Settings, self.rect(settings, 20, 96, 36), "설정", true, self.settings);
        let files = |add: &mut dyn FnMut(Action, Rect, &str, bool, bool)| {
            let y = f.height - 56;
            add(Action::Export, self.rect(f.width - MARGIN - 168, y, 80, 32), "내보내기", true, false);
            add(Action::Import, self.rect(f.width - MARGIN - 80, y, 80, 32), "불러오기", true, false);
        };
        if self.settings {
            files(&mut add);
            buttons.extend(self.settings_buttons());
            return View { buttons, canvas: Rect::default(), zones: Vec::new(), dividers: Vec::new() };
        }
        let (w, h) = f.card;
        add(Action::Shelf(false), self.rect(MARGIN, 66, w, 28), "준비된 배치", true, !self.mine);
        add(Action::Shelf(true), self.rect(MARGIN + w + 8, 66, w, 28), "내 배치", true, self.mine);
        let card = |i: usize| (MARGIN + (i as i32 % 2) * (w + 8), TOP + (i as i32 / 2) * (h + 6));
        if self.mine {
            for (i, m) in self.config.mine.iter().enumerate() {
                let (x, y) = card(i);
                add(Action::Mine(i), self.rect(x, y, w, h), &m.name, true, m.layout == layout);
                add(Action::Forget(i), self.rect(x + w - 24, y + 4, 20, 20), "", true, false);
            }
        } else {
            for (i, (name, node)) in presets().iter().enumerate() {
                let (x, y) = card(i);
                add(Action::Preset(i), self.rect(x, y, w, h), name, true, *node == layout);
            }
        }
        let more = count < MAX_ZONES;
        let (x, y) = (f.x, f.height - 116);
        let end = MARGIN + f.column();
        add(Action::SplitColumns, self.rect(x, y, 136, 40), "좌우로 나누기", more, false);
        add(Action::SplitRows, self.rect(x + 144, y, 148, 40), "위아래로 나누기", more, false);
        add(Action::Remove, self.rect(x + 300, y, 112, 40), "영역 지우기", count > 1, false);
        add(Action::Undo, self.rect(x + 420, y, 100, 40), "되돌리기", !self.undo.is_empty(), false);
        add(Action::Keep, self.rect(x + 528, y, 72, 40), "배치 저장", self.name.is_none(), false);
        if self.name.is_some() {
            let y2 = f.height - 56;
            add(Action::Named(true), self.rect(NAME_X + NAME_WIDTH + 12, y2, 72, 32), "저장", true, false);
            add(Action::Named(false), self.rect(NAME_X + NAME_WIDTH + 92, y2, 72, 32), "취소", true, false);
        } else {
            files(&mut add);
        }
        add(Action::GapLess, self.rect(end - 96, y, 44, 40), "", self.config.gap > 0, false);
        add(Action::GapMore, self.rect(end - 44, y, 44, 40), "", self.config.gap < MAX_GAP, false);

        let space = self.rect(f.x, TOP, f.width - MARGIN - f.x, f.bottom - TOP);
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
        if let Some(hit) = self.picker_hit(p) {
            return hit;
        }
        // 나중에 그린 것이 위에 있다.
        if let Some(b) = view.buttons.iter().rev().find(|b| b.enabled && b.rect.contains(p)) {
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
        // 되돌리기는 배치와 간격만 다룬다.
        let parts = |c: &Config| (c.gap, c.monitors.clone(), c.mine.clone());
        if parts(&before) != parts(&self.config) {
            self.undo.push(before);
            if self.undo.len() > 100 {
                self.undo.remove(0);
            }
        }
    }

    fn apply(&mut self) {
        self.selected = self.selected.min(self.layout().count() - 1);
        self.failed = !app::store(self.config.clone());
        if (self.fit_scale(self.config.font_size) - self.scale).abs() > 0.001 {
            // SAFETY: 자기 창에 보낸다. 창 크기를 바꾸면 메시지가 바로 들어오므로 상태를 놓은 뒤에 한다.
            unsafe { PostMessageW(self.hwnd, MSG_FIT, 0, 0) };
        }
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
                self.show_settings(false);
            }
            Action::Settings => {
                if self.name.is_some() {
                    self.later = Some(Later::CloseName { save: false });
                }
                self.show_settings(!self.settings);
            }
            Action::Theme(mode) => {
                self.before_reset = None;
                self.config.theme = mode;
                self.apply();
                self.update_theme();
            }
            Action::Preset(i) => self.edit(|l, _| *l = presets().swap_remove(i).1),
            Action::Shelf(mine) => {
                self.mine = mine;
                self.redraw();
            }
            Action::Mine(i) => {
                if let Some(m) = self.config.mine.get(i).cloned() {
                    self.edit(|l, _| *l = m.layout);
                }
            }
            Action::Forget(i) if i < self.config.mine.len() => {
                let before = self.config.clone();
                let gone = self.config.mine.remove(i);
                self.remember(before);
                self.note = Some(format!("'{}' 배치를 지웠어요. 되돌리기를 누르면 다시 나타납니다.", gone.name));
                self.apply();
            }
            Action::Forget(_) => {}
            Action::Keep => self.later = Some(Later::OpenName),
            Action::Named(save) => self.later = Some(Later::CloseName { save }),
            Action::Export => self.later = Some(Later::Export),
            Action::Import => self.later = Some(Later::Import),
            Action::Hotkey(swap) => {
                self.before_reset = None;
                self.choose_hotkey(Some(swap));
            }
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
                    self.config.gap = c.gap;
                    self.config.monitors = c.monitors;
                    self.config.mine = c.mine;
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
            _ => self.act_settings(action),
        }
    }

    /// 새 단축키를 기다리기 시작하거나(Some) 그만둔다(None).
    fn choose_hotkey(&mut self, swap: Option<Swap>) {
        if self.choosing != swap {
            self.choosing = swap;
            // 지금 쓰는 단축키도 이 창으로 들어오게 한다.
            app::choosing_hotkey(swap.is_some());
            self.note = swap.map(|_| "Ctrl, Alt, Shift 중 두 개 이상과 함께 누르세요. Esc는 취소, Backspace는 없애기예요.".into());
            self.redraw();
        }
    }

    /// 새 단축키를 기다리는 동안 눌린 키
    fn hotkey_pressed(&mut self, swap: Swap, key: u16) {
        let new = held(key);
        let chosen = match key {
            VK_CONTROL | VK_MENU | VK_SHIFT => return self.redraw(),
            VK_ESCAPE => return self.choose_hotkey(None),
            VK_BACK | VK_DELETE if new == (Hotkey { key, ..Default::default() }) => None,
            _ if new.is_valid() => Some(new),
            _ => {
                self.note = Some("쓸 수 없는 키예요. Ctrl, Alt, Shift 중 두 개 이상과 글자나 숫자를 함께 누르세요.".into());
                return self.redraw();
            }
        };
        let taken = self.config.set_hotkey(swap, chosen);
        self.choose_hotkey(None);
        self.apply();
        self.note = match chosen {
            None => Some(format!("'{}' 단축키를 없앴어요.", swap.name())),
            Some(_) if app::blocked_hotkey() == Some(swap) => None,
            Some(h) if taken => Some(format!("새 단축키: {}. 같은 키를 쓰던 다른 단축키는 비웠어요.", h.label())),
            Some(h) => Some(format!("새 단축키: {}. 어디서나 누르면 창이 바뀌어요.", h.label())),
        };
    }

    fn mouse_down(&mut self, p: Point) {
        self.choose_hotkey(None);
        if self.picker_down(p) {
            return;
        }
        let view = self.view();
        self.focus = None;
        self.note = None;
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
        if self.picker_drag(p) {
            return;
        }
        let hover = self.hit(&self.view(), p);
        if hover != self.hover {
            self.hover = hover;
            self.redraw();
        }
    }

    fn mouse_up(&mut self, p: Point) {
        self.picker_release();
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
        self.picker_release();
        self.redraw();
    }

    /// 창을 닫아야 하면 true.
    fn key(&mut self, key: u16) -> bool {
        if self.picker_key(key) {
            return false;
        }
        let control = key_down(VK_CONTROL);
        match key {
            VK_ESCAPE if self.settings => self.show_settings(false),
            VK_ESCAPE if self.dragging.is_some() => self.cancel_drag(),
            VK_ESCAPE => return true,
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
                    self.note = None;
                    self.act(a);
                }
            }
            _ if self.settings => {}
            VK_DELETE => self.act(Action::Remove),
            VK_Z if control => self.act(Action::Undo),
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
            if self.settings {
                self.paint_settings(&canvas);
            }
            for b in &view.buttons {
                self.paint_button(&canvas, b);
            }
            if !self.settings {
                self.paint_zones(&canvas, &view);
            }
            if self.name.is_some() {
                let line = Some((2.0 * self.scale, argb(255, t.accent)));
                canvas.round(self.name_box(), 6.0 * self.scale, Some(argb(255, t.panel)), line);
            }
        }
        // 글자는 도형을 모두 그린 뒤에 올린다.
        if self.settings {
            self.paint_settings_text(dc, &normal, &bold, &small);
        } else {
            self.paint_layout_text(dc, &view, &bold, &small);
        }
        self.paint_labels(dc, &view, &normal, &small);
        self.paint_footer(dc, &normal);
        self.paint_picker(dc);
    }

    /// 영역 편집 화면의 제목과 영역 번호
    fn paint_layout_text(&self, dc: HDC, view: &View, bold: &Font, small: &Font) {
        let t = &self.theme;
        let f = self.frame();
        if self.mine && self.config.mine.is_empty() {
            for (i, line) in ["아직 저장한 배치가 없어요.", "영역을 고친 다음", "'배치 저장'을 누르세요."].into_iter().enumerate() {
                text(dc, small, t.muted, self.rect(MARGIN, TOP + 24 + i as i32 * 22, f.column(), 22), line, DT_CENTER);
            }
        }
        text(dc, bold, t.text, self.rect(f.x, 70, f.width - MARGIN - f.x, 24), "영역 (누르면 선택, 경계를 끌면 크기 조절)", DT_LEFT);
        let gap = format!("간격 {}", self.config.gap);
        text(dc, bold, t.text, self.rect(MARGIN, f.height - 116, f.column() - 104, 40), &gap, DT_LEFT);
        if let Some(m) = self.monitors.get(self.current) {
            let real = self.layout().zones(m.work, m.px(self.config.gap));
            for (i, (z, r)) in view.zones.iter().zip(&real).enumerate() {
                let line = self.px(20);
                let middle = (z.top + z.bottom) / 2;
                let roomy = z.height() >= line * 2;
                let first = if roomy { Rect::new(z.left, middle - line, z.right, middle) } else { *z };
                text(dc, bold, t.text, first, &(i + 1).to_string(), DT_CENTER);
                if roomy {
                    let second = Rect::new(z.left, middle, z.right, middle + line);
                    text(dc, small, t.muted, second, &format!("{} × {}", r.width(), r.height()), DT_CENTER);
                }
            }
        }
    }

    fn paint_labels(&self, dc: HDC, view: &View, normal: &Font, small: &Font) {
        let t = &self.theme;
        for b in &view.buttons {
            let preset = b.is_card();
            let little = preset || matches!(b.action, Action::Shelf(_) | Action::Forget(_));
            if b.is_switch() {
                let r = Rect { right: b.rect.right - self.px(52), ..b.rect };
                text(dc, normal, t.muted, r, if b.selected { "켬" } else { "끔" }, DT_RIGHT);
                continue;
            }
            let color = if !b.enabled {
                mix(t.muted, t.background, 50)
            } else if b.selected && b.filled() {
                t.on_accent
            } else {
                t.text
            };
            let rect = if preset { Rect::new(b.rect.left, b.rect.bottom - self.px(26), b.rect.right, b.rect.bottom - self.px(3)) } else { b.rect };
            text(dc, if little { small } else { normal }, color, rect.inset(self.px(2)), &b.label, DT_CENTER);
        }
    }

    /// 맨 아래 안내문과 이름 칸
    fn paint_footer(&self, dc: HDC, normal: &Font) {
        let t = &self.theme;
        let f = self.frame();
        if self.name.is_some() {
            text(dc, normal, t.text, self.rect(MARGIN, f.height - 56, 48, 32), "이름", DT_LEFT);
            let x = NAME_X + NAME_WIDTH + 180;
            let hint = self.note.as_deref().unwrap_or("같은 이름으로 저장하면 그 배치를 덮어써요.");
            text(dc, normal, t.muted, self.rect(x, f.height - 56, f.width - MARGIN - x, 32), hint, DT_LEFT);
            return;
        }
        let blocked = app::blocked_hotkey().map(|s| {
            let label = self.config.hotkey(s).map(|h| h.label()).unwrap_or_default();
            format!("다른 프로그램이 {label} 키를 쓰고 있어요. '{}'를 다른 키로 바꿔 주세요.", s.name())
        });
        let guide =
            format!("{}를 누른 채 창을 끌면 이 영역이 나타나요. 경계에 놓으면 두 영역을 합쳐 채웁니다. 바꾼 내용은 바로 저장돼요.", drag_key_name());
        let (color, message) = if self.failed {
            (t.text, "설정 파일을 저장하지 못했어요. 지금은 적용되지만 다시 켜면 사라집니다.")
        } else if let Some(note) = &self.note {
            (t.text, note.as_str())
        } else if let Some(blocked) = &blocked {
            (t.text, blocked.as_str())
        } else if self.conflict {
            (t.text, "FancyZones가 함께 켜져 있어요. PowerToys 설정에서 FancyZones를 꺼 주세요.")
        } else if self.settings {
            (t.muted, "바꾼 내용은 바로 적용되고 저장돼요. 글꼴과 글자 크기는 창맞춤 화면에만 적용됩니다.")
        } else {
            (t.muted, guide.as_str())
        };
        text(dc, normal, color, self.rect(MARGIN, f.height - 56, f.width - MARGIN * 2 - 184, 32), message, DT_LEFT);
    }

    fn paint_button(&self, canvas: &Canvas, b: &Button) {
        let t = &self.theme;
        let radius = 6.0 * self.scale;
        let hovered = self.hover == Hit::Button(b.action);
        match b.action {
            Action::Mark(Some(color)) => self.paint_swatch(canvas, b, color, hovered),
            _ if b.is_switch() => self.paint_switch(canvas, b, hovered),
            _ => self.paint_plain(canvas, b, hovered),
        }
        if self.focus == Some(b.action) {
            canvas.round(b.rect.inset(-self.px(3)), radius + 3.0 * self.scale, None, Some((2.0 * self.scale, argb(255, t.text))));
        }
    }

    fn paint_plain(&self, canvas: &Canvas, b: &Button, hovered: bool) {
        let t = &self.theme;
        let radius = 6.0 * self.scale;
        let mut fill = if b.selected && b.filled() { t.accent } else { t.control };
        if !b.enabled {
            fill = t.background;
        } else if self.pressed == Some(b.action) || hovered {
            fill = if b.selected && b.filled() { mix(t.accent, t.on_accent, 12) } else { t.hover };
        }
        let line = if b.selected { (2.0 * self.scale, argb(255, t.accent)) } else { (self.scale, argb(255, t.border)) };
        canvas.round(b.rect, radius, Some(argb(255, fill)), Some(line));
        let thumbnail = match b.action {
            Action::Preset(i) => presets().into_iter().nth(i).map(|p| p.1),
            Action::Mine(i) => self.config.mine.get(i).map(|m| m.layout.clone()),
            _ => None,
        };
        let color = argb(255, if b.enabled { t.text } else { mix(t.muted, t.background, 50) });
        let middle = (b.rect.top + b.rect.bottom) as f32 / 2.0;
        // 글꼴 단추만 이름이 있어 오른쪽 끝에 그린다.
        let center = match b.action {
            Action::Fonts => b.rect.right as f32 - 16.0 * self.scale,
            _ => (b.rect.left + b.rect.right) as f32 / 2.0,
        };
        for line in b.icon() {
            let points: Vec<_> = line.iter().map(|(x, y)| (center + x * self.scale, middle + y * self.scale)).collect();
            canvas.stroke(&points, 1.5 * self.scale, color);
        }
        if let Some(layout) = thumbnail {
            let area = Rect::new(
                b.rect.left + self.px(12),
                b.rect.top + self.px(10),
                b.rect.right - self.px(12),
                b.rect.bottom - self.px(28),
            );
            // 카드가 길쭉해져도 그림은 화면 비율을 지킨다.
            let (w, h) = (area.width().min(area.height() * 76 / 46), area.height().min(area.width() * 46 / 76));
            let (x, y) = (area.left + (area.width() - w) / 2, area.top + (area.height() - h) / 2);
            let area = Rect::new(x, y, x + w, y + h);
            let color = if b.selected { t.accent } else { mix(t.muted, t.control, 35) };
            for z in &layout.zones(area.inset(-self.px(2)), self.px(2)) {
                canvas.round(*z, 2.0 * self.scale, Some(argb(255, color)), None);
            }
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

/// 지금 누르고 있는 Ctrl·Alt·Shift에 `key`를 더한 단축키
fn held(key: u16) -> Hotkey {
    Hotkey { ctrl: key_down(VK_CONTROL), alt: key_down(VK_MENU), shift: key_down(VK_SHIFT), key }
}

fn colorref(rgb: u32) -> u32 {
    (rgb & 0xff) << 16 | rgb & 0xff00 | rgb >> 16 & 0xff
}

struct Font(HFONT);

impl Font {
    fn new(size: i32, weight: i32) -> Self {
        Self::named(&font_name(), size, weight)
    }

    fn named(name: &str, size: i32, weight: i32) -> Self {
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
                wide(name).as_ptr(),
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
    // 빈 글자의 포인터는 읽을 수 없는 주소라 넘기면 안 된다.
    if s.is_empty() {
        return;
    }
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
        WM_SIZE => {
            InvalidateRect(hwnd, null(), 0);
            place_name();
        }
        // 다른 창에 갔다 와도 이름을 이어서 적을 수 있게 한다.
        WM_SETFOCUS => {
            if let Some(edit) = with(|e| e.name.as_ref().map(|n| n.0)).flatten() {
                SetFocus(edit);
            }
        }
        WM_CTLCOLOREDIT => {
            let t = theme::current();
            let dc = wparam as HDC;
            SetTextColor(dc, colorref(t.text));
            SetBkColor(dc, colorref(t.panel));
            SetDCBrushColor(dc, colorref(t.panel));
            return GetStockObject(DC_BRUSH) as LRESULT;
        }
        MSG_NAMED => close_name(wparam == 1),
        MSG_FIT => fit(hwnd),
        WM_MOUSEWHEEL => {
            with(|e| e.wheel((wparam >> 16) as i16 as i32 / WHEEL_DELTA as i32));
        }
        WM_GETMINMAXINFO => {
            if let Some(scale) = with(|e| e.scale) {
                let (w, h) = outer_size(scale, GetDpiForWindow(hwnd));
                (*(lparam as *mut MINMAXINFO)).ptMinTrackSize = POINT { x: w, y: h };
            }
        }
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
            let later = with(|e| {
                e.mouse_up(point(lparam));
                e.later.take()
            });
            ReleaseCapture();
            do_later(hwnd, later.flatten());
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
        // 새 단축키를 기다리는 동안에는 Alt가 섞인 키도 창 메뉴로 보내지 않고 여기서 받는다.
        WM_KEYDOWN | WM_SYSKEYDOWN | WM_KEYUP | WM_SYSKEYUP if with(|e| e.choosing.is_some()).unwrap_or(false) => {
            let mut key = wparam as u16;
            if key == VK_PROCESSKEY {
                // 한글 입력 상태에서는 어떤 키인지 자판 위치로 알아낸다.
                key = MapVirtualKeyW((lparam >> 16 & 0xff) as u32, MAPVK_VSC_TO_VK) as u16;
            }
            with(|e| match e.choosing {
                Some(swap) if message == WM_KEYDOWN || message == WM_SYSKEYDOWN => e.hotkey_pressed(swap, key),
                _ => e.redraw(),
            });
        }
        // Alt가 섞인 단축키를 고른 뒤에 나는 경고음을 막는다. Alt+Space(창 메뉴)는 그대로 둔다.
        WM_SYSCHAR if wparam != VK_SPACE as usize => {}
        WM_KILLFOCUS => {
            with(|e| e.choose_hotkey(None));
        }
        WM_KEYDOWN => {
            match with(|e| (e.key(wparam as u16), e.later.take())) {
                Some((true, _)) => {
                    DestroyWindow(hwnd);
                }
                Some((false, later)) => do_later(hwnd, later),
                None => {}
            }
        }
        WM_SETTINGCHANGE => {
            with(|e| e.update_theme());
        }
        WM_DPICHANGED => {
            let r = to_rect(*(lparam as *const RECT));
            with(|e| {
                e.dpi = (wparam & 0xffff) as f32 / 96.0;
                let middle = Point { x: (r.left + r.right) / 2, y: (r.top + r.bottom) / 2 };
                if let Some(m) = e.monitors.iter().min_by_key(|m| m.bounds.distance(middle)) {
                    e.scale = fit_scale(e.dpi, e.config.font_size, m.work);
                }
            });
            SetWindowPos(hwnd, null_mut(), r.left, r.top, r.width(), r.height(), SWP_NOZORDER | SWP_NOACTIVATE);
        }
        WM_DESTROY => {
            with(|e| e.choose_hotkey(None));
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

fn do_later(hwnd: HWND, later: Option<Later>) {
    match later {
        Some(Later::OpenName) => open_name(hwnd),
        Some(Later::CloseName { save }) => close_name(save),
        Some(Later::Export) => export(hwnd),
        Some(Later::Import) => import(hwnd),
        Some(Later::OpenLog) => {
            let opened = report::open();
            with(|e| {
                e.note = (!opened).then(|| format!("기록을 열지 못했어요. 파일 위치: {}", report::path().display()));
                e.redraw();
            });
        }
        None => {}
    }
}

/// 이름 칸에서 Enter는 저장, Esc는 취소.
unsafe extern "system" fn name_proc(edit: HWND, message: u32, w: WPARAM, l: LPARAM, _: usize, _: usize) -> LRESULT {
    match (message, w as u16) {
        (WM_KEYDOWN, key @ (VK_RETURN | VK_ESCAPE)) => {
            // 자기 처리 중에 창을 없애지 않도록 나중에 하게 한다.
            PostMessageW(GetParent(edit), MSG_NAMED, (key == VK_RETURN) as usize, 0);
            0
        }
        // 한 줄짜리 칸에서 Enter와 Esc가 내는 경고음을 막는다.
        (WM_CHAR, VK_RETURN | VK_ESCAPE) => 0,
        _ => DefSubclassProc(edit, message, w, l),
    }
}

fn open_name(hwnd: HWND) {
    let Some((suggestion, full)) = with(|e| (e.config.next_name(), e.config.mine.len() >= MAX_MINE)) else { return };
    // SAFETY: 문자열은 호출이 끝날 때까지 살아 있다. 칸은 편집 창과 함께 사라진다.
    unsafe {
        let style = WS_CHILD | WS_VISIBLE | ES_AUTOHSCROLL as u32;
        let (class, blank) = (wide("EDIT"), wide(""));
        let edit =
            CreateWindowExW(0, class.as_ptr(), blank.as_ptr(), style, 0, 0, 0, 0, hwnd, null_mut(), module(), null());
        if edit.is_null() {
            return;
        }
        SetWindowSubclass(edit, Some(name_proc), 1, 0);
        SendMessageW(edit, EM_SETLIMITTEXT, MAX_NAME, 0);
        with(|e| {
            e.name = Some((edit, Font::new(e.px(14), 400)));
            e.note = full.then(|| format!("{MAX_MINE}개가 다 찼어요. 같은 이름만 덮어써요."));
            e.redraw();
        });
        place_name();
        if !full {
            SetWindowTextW(edit, wide(&suggestion).as_ptr());
        }
        SendMessageW(edit, EM_SETSEL, 0, -1);
        SetFocus(edit);
    }
}

/// 창 크기나 배율이 바뀌면 이름 칸도 따라 옮긴다.
fn place_name() {
    let place = with(|e| {
        let (edit, size) = (e.name.as_ref()?.0, e.px(14));
        let font = Font::new(size, 400);
        let handle = font.0;
        let old = e.name.replace((edit, font));
        let (r, line) = (e.name_box(), e.px(18));
        let top = r.top + (r.height() - line) / 2;
        Some((edit, handle, Rect::new(r.left + e.px(10), top, r.right - e.px(10), top + line), old))
    });
    if let Some((edit, font, r, _old)) = place.flatten() {
        // SAFETY: 새 글꼴로 바꾼 뒤에 예전 글꼴이 해제된다.
        unsafe {
            SendMessageW(edit, WM_SETFONT, font as usize, 1);
            SetWindowPos(edit, null_mut(), r.left, r.top, r.width(), r.height(), SWP_NOZORDER | SWP_NOACTIVATE);
        }
    }
}

fn close_name(save: bool) {
    let Some(edit) = with(|e| e.name.as_ref().map(|n| n.0)).flatten() else { return };
    let mut buffer = [0u16; MAX_NAME * 2 + 1];
    // SAFETY: 버퍼 길이를 함께 넘긴다.
    unsafe { GetWindowTextW(edit, buffer.as_mut_ptr(), buffer.len() as i32) };
    let name = from_wide(&buffer);
    let done = with(|e| {
        if save {
            let (before, layout) = (e.config.clone(), e.layout());
            if !e.config.keep(&name, layout) {
                let full = e.config.mine.len() >= MAX_MINE;
                e.note = Some(if full && !name.trim().is_empty() {
                    format!("{MAX_MINE}개까지예요. 하나를 지워 주세요.")
                } else {
                    "이름을 적어 주세요.".into()
                });
                e.redraw();
                return None;
            }
            e.remember(before);
            e.mine = true;
            e.note = Some(format!("'{}' 배치를 저장했어요. 왼쪽 '내 배치'에서 언제든 다시 쓸 수 있어요.", name.trim()));
            e.apply();
        } else {
            e.note = None;
        }
        e.redraw();
        Some((e.hwnd, e.name.take()))
    });
    // SAFETY: 이름 칸을 없앤 뒤에 글꼴이 해제된다.
    unsafe {
        match done.flatten() {
            Some((hwnd, _font)) => {
                DestroyWindow(edit);
                SetFocus(hwnd);
            }
            None => {
                SetFocus(edit);
            }
        }
    }
}

/// 파일 고르는 창. 취소하면 None.
fn choose_file(hwnd: HWND, saving: bool) -> Option<PathBuf> {
    let mut path = [0u16; 1024];
    if saving {
        for (to, c) in path.iter_mut().zip("창맞춤_설정.json".encode_utf16()) {
            *to = c;
        }
    }
    let filter = wide("창맞춤 설정 (*.json)\0*.json\0모든 파일\0*.*\0");
    let (title, extension) = (wide(if saving { "설정 내보내기" } else { "설정 불러오기" }), wide("json"));
    let mut o = OPENFILENAMEW {
        lStructSize: size_of::<OPENFILENAMEW>() as u32,
        hwndOwner: hwnd,
        lpstrFilter: filter.as_ptr(),
        lpstrFile: path.as_mut_ptr(),
        nMaxFile: path.len() as u32,
        lpstrTitle: title.as_ptr(),
        lpstrDefExt: extension.as_ptr(),
        Flags: OFN_EXPLORER | OFN_NOCHANGEDIR | OFN_HIDEREADONLY,
        ..Default::default()
    };
    // SAFETY: 구조체가 가리키는 버퍼는 모두 호출이 끝날 때까지 살아 있다.
    let ok = unsafe {
        if saving {
            o.Flags |= OFN_OVERWRITEPROMPT | OFN_PATHMUSTEXIST;
            GetSaveFileNameW(&mut o)
        } else {
            o.Flags |= OFN_FILEMUSTEXIST;
            GetOpenFileNameW(&mut o)
        }
    };
    (ok != 0).then(|| PathBuf::from(from_wide(&path)))
}

fn export(hwnd: HWND) {
    let Some(path) = choose_file(hwnd, true) else { return };
    with(|e| {
        e.note = Some(match e.config.save(&path) {
            Ok(()) => "설정을 파일로 내보냈어요.".into(),
            Err(error) => format!("내보내지 못했어요. {error}"),
        });
        e.redraw();
    });
}

fn import(hwnd: HWND) {
    let Some(path) = choose_file(hwnd, false) else { return };
    with(|e| {
        match Config::import(&path, &e.config, &keys(&e.monitors)) {
            Some(config) => {
                let before = std::mem::replace(&mut e.config, config);
                e.remember(before);
                e.before_reset = None;
                e.note = Some("설정을 불러왔어요. 되돌리기를 누르면 이전 배치로 돌아가요.".into());
                e.apply();
                e.update_theme();
            }
            None => e.note = Some("창맞춤에서 내보낸 설정 파일이 아니거나 읽을 수 없어요.".into()),
        }
        e.redraw();
    });
}

/// 모니터 배율과 글자 크기를 곱하되, 창이 화면보다 커지지 않게 한다.
fn fit_scale(dpi: f32, font_size: i32, work: Rect) -> f32 {
    let wanted = dpi * font_size as f32 / FONT_SIZE as f32;
    wanted.min(work.width() as f32 / (WIDTH + 20) as f32).min(work.height() as f32 / (HEIGHT + 50) as f32)
}

/// 바뀐 글자 크기에 맞춰 창을 키우거나 줄인다. 가운데는 그대로 두고 화면 밖으로 나가지 않게 한다.
fn fit(hwnd: HWND) {
    let change = with(|e| {
        let (old, new) = (e.scale, e.fit_scale(e.config.font_size));
        e.scale = new;
        e.redraw();
        Some((new / old, new, e.monitor_here()?.work))
    });
    let (Some((ratio, scale, work)), Some(r)) = (change.flatten(), window_rect(hwnd)) else { return };
    // SAFETY: 자기 창이다.
    unsafe {
        if IsZoomed(hwnd) != 0 {
            return;
        }
        let least = outer_size(scale, GetDpiForWindow(hwnd));
        let size = |now: i32, least: i32, most: i32| ((now as f32 * ratio).round() as i32).min(most).max(least);
        let (w, h) = (size(r.width(), least.0, work.width()), size(r.height(), least.1, work.height()));
        let x = (r.left + (r.width() - w) / 2).min(work.right - w).max(work.left);
        let y = (r.top + (r.height() - h) / 2).min(work.bottom - h).max(work.top);
        SetWindowPos(hwnd, null_mut(), x, y, w, h, SWP_NOZORDER | SWP_NOACTIVATE);
    }
}

/// 안쪽이 기본 크기일 때 테두리까지 포함한 창 크기
fn outer_size(scale: f32, dpi: u32) -> (i32, i32) {
    let mut r = RECT { left: 0, top: 0, right: (WIDTH as f32 * scale) as i32, bottom: (HEIGHT as f32 * scale) as i32 };
    // SAFETY: 구조체 하나를 고쳐 쓴다.
    unsafe { AdjustWindowRectExForDpi(&mut r, STYLE, 0, 0, dpi) };
    (r.right - r.left, r.bottom - r.top)
}

pub fn open() {
    if let Some(hwnd) = with(|e| e.hwnd) {
        // SAFETY: 이미 떠 있는 자기 창을 앞으로 가져온다.
        unsafe {
            // 최대화해 둔 창은 그대로 둔다.
            ShowWindow(hwnd, if IsIconic(hwnd) != 0 { SW_RESTORE } else { SW_SHOW });
            SetForegroundWindow(hwnd);
        }
        return;
    }
    let (config, monitors) = app::snapshot();
    let here = cursor().unwrap_or_default();
    let current = (0..monitors.len()).min_by_key(|&i| monitors[i].bounds.distance(here)).unwrap_or(0);
    let Some(m) = monitors.get(current).cloned() else { return };
    let scale = fit_scale(m.scale, config.font_size, m.work);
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
        let (w, h) = outer_size(scale, (m.scale * 96.0) as u32);
        let hwnd = CreateWindowExW(
            0,
            class.as_ptr(),
            wide("창맞춤").as_ptr(),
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
                dpi: m.scale,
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
                mine: false,
                name: None,
                later: None,
                choosing: None,
                note: None,
                failed: false,
                conflict: startup::fancyzones_running(),
                settings: false,
                picker: None,
                autostart: false,
                journal: None,
                before_reset: None,
            })
        });
        with(|e| e.update_theme());
        ShowWindow(hwnd, SW_SHOW);
        SetForegroundWindow(hwnd);
    }
}

/// 설정 화면을 연다.
pub fn open_settings() {
    open();
    let naming = with(|e| {
        if !e.settings {
            e.show_settings(true);
        }
        e.name.is_some()
    });
    if naming == Some(true) {
        close_name(false);
    }
}

/// 오류 기록이나 자동 실행이 창 밖에서 바뀌었다.
pub fn outside_changed() {
    with(|e| {
        if e.settings {
            e.refresh_outside();
        }
    });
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
