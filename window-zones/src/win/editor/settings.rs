//! 편집 창의 설정 화면.
use super::*;
use crate::core::config::{DragKey, FONT_SIZES, STRENGTHS};
use crate::win::overlay::paint_zone;
use crate::win::paint::{default_font, korean_fonts};
use crate::win::report;

/// 영역 표시로 고를 수 있는 색
const MARKS: [u32; 8] = [0x2563eb, 0x0891b2, 0x16a34a, 0xeab308, 0xea580c, 0xdc2626, 0xdb2777, 0x7c3aed];

/// 상자 두 줄의 자리(배율 100% 기준)
const TOP: i32 = 72;
const ROW: i32 = 40;
const PAD: i32 = 16;
/// 글꼴 목록 한 칸의 높이와 한 번에 보이는 개수
const LINE: i32 = 30;
const SHOWN: usize = 10;

/// 펼친 글꼴 목록
pub(super) struct Picker {
    /// 맨 앞은 기본 글꼴
    names: Vec<String>,
    /// 맨 위에 보이는 것
    top: usize,
    /// 키보드로 고르고 있는 것
    at: usize,
    /// 옆 막대를 끄는 중
    scrolling: bool,
}

impl Picker {
    fn last_top(&self) -> usize {
        self.names.len().saturating_sub(SHOWN)
    }

    fn scroll_to(&mut self, top: isize) {
        self.top = top.clamp(0, self.last_top() as isize) as usize;
    }

    fn move_to(&mut self, at: isize) {
        self.at = at.clamp(0, self.names.len() as isize - 1) as usize;
        // 고른 것이 항상 보이게 한다.
        self.top = self.top.clamp((self.at + 1).saturating_sub(SHOWN), self.at);
    }
}

impl Editor {
    /// 왼쪽과 오른쪽 상자가 시작하는 곳과 상자 너비
    fn columns(&self) -> (i32, i32, i32) {
        let f = self.frame();
        let width = ((f.width - MARGIN * 2 - PAD) / 2).min(520);
        let left = (f.width - width * 2 - PAD) / 2;
        (left, left + width + PAD, width)
    }

    /// 오른쪽 끝에 맞춘 단추 자리. `end`는 오른쪽 끝에서 얼마나 떨어지는지.
    fn slot(&self, right: bool, y: i32, end: i32, w: i32) -> Rect {
        let (a, b, width) = self.columns();
        self.rect(if right { b } else { a } + width - PAD - end - w, y - 16, w, 32)
    }

    /// 상자 네 개: (오른쪽인지, 위, 높이, 제목)
    fn boxes(&self) -> [(bool, i32, i32, &'static str); 4] {
        let height = |rows: i32| rows * ROW + 52;
        [
            (false, TOP, height(3), "화면"),
            (false, TOP + height(3) + 12, height(4) * 2 - height(3), "영역 표시"),
            (true, TOP, height(4), "조작"),
            (true, TOP + height(4) + 12, height(4), "시작과 오류"),
        ]
    }

    /// 상자 안 `row`째 줄의 가운데 높이
    fn row(&self, index: usize, row: i32) -> i32 {
        self.boxes()[index].1 + 60 + row * ROW
    }

    pub(super) fn settings_buttons(&self) -> Vec<Button> {
        let c = &self.config;
        let mut out = Vec::new();
        let mut add = |action, rect, label: &str, enabled, selected| {
            out.push(Button { action, rect, label: label.into(), enabled, selected });
        };
        let font = match c.font.as_str() {
            "" => format!("기본 ({})", default_font()),
            name if font_name() != name => format!("{name} (설치 안 됨)"),
            name => name.to_string(),
        };
        add(Action::Fonts, self.slot(false, self.row(0, 0), 0, 240), &font, true, self.picker.is_some());
        let size = self.row(0, 1);
        let bigger = c.font_size < *FONT_SIZES.end() && self.fit_scale(c.font_size + 1) > self.scale + 0.001;
        add(Action::FontSize(-1), self.slot(false, size, 84, 36), "", c.font_size > *FONT_SIZES.start(), false);
        add(Action::FontSize(1), self.slot(false, size, 0, 36), "", bigger, false);
        for (i, (mode, name)) in THEMES.into_iter().rev().enumerate() {
            add(Action::Theme(mode), self.slot(false, self.row(0, 2), i as i32 * 78, 72), name, true, mode == c.theme);
        }
        let color = self.row(1, 0);
        add(Action::Mark(None), self.slot(false, color, MARKS.len() as i32 * 32, 48), "자동", true, c.mark_color.is_none());
        for (i, mark) in MARKS.into_iter().rev().enumerate() {
            let r = self.slot(false, color, i as i32 * 32, 26);
            let r = Rect::new(r.left, r.top + self.px(3), r.right, r.bottom - self.px(3));
            add(Action::Mark(Some(mark)), r, "", true, c.mark_color == Some(mark));
        }
        let strength = self.row(1, 1);
        add(Action::Strength(-10), self.slot(false, strength, 84, 36), "", c.mark_strength > *STRENGTHS.start(), false);
        add(Action::Strength(10), self.slot(false, strength, 0, 36), "", c.mark_strength < *STRENGTHS.end(), false);

        for (i, key) in DragKey::ALL.into_iter().rev().enumerate() {
            let r = self.slot(true, self.row(2, 0), i as i32 * 70, 64);
            add(Action::DragKey(key), r, key.name(), true, key == c.drag_key);
        }
        for (i, swap) in Swap::ALL.into_iter().enumerate() {
            let label = if self.choosing == Some(swap) {
                Some(held(0).label()).filter(|l| !l.is_empty()).unwrap_or("키를 누르세요".into())
            } else {
                c.hotkey(swap).map_or("없음".into(), |h| h.label())
            };
            let r = self.slot(true, self.row(2, 1 + i as i32), 0, 170);
            add(Action::Hotkey(swap), r, &label, true, self.choosing == Some(swap));
        }
        add(Action::Handles, self.slot(true, self.row(2, 3), 0, 84), "", true, c.handles);
        add(Action::Autostart, self.slot(true, self.row(3, 0), 0, 84), "", true, self.autostart);
        add(Action::Alerts, self.slot(true, self.row(3, 1), 0, 84), "", true, c.alerts);
        let log = self.row(3, 2);
        add(Action::OpenLog, self.slot(true, log, 74, 60), "열기", self.journal.is_some(), false);
        add(Action::ClearLog, self.slot(true, log, 0, 68), "지우기", self.journal.is_some(), false);
        let (label, ready) = match &self.before_reset {
            Some(_) => ("되돌리기 취소", true),
            None => ("처음 값으로", c.reset() != *c),
        };
        add(Action::Reset, self.slot(true, self.row(3, 3), 0, 116), label, ready, false);
        out
    }

    pub(super) fn show_settings(&mut self, on: bool) {
        self.settings = on;
        self.picker = None;
        self.focus = None;
        self.hover = Hit::Nothing;
        self.refresh_outside();
    }

    /// 창 밖에서 바뀔 수 있는 것을 다시 읽는다.
    pub(super) fn refresh_outside(&mut self) {
        self.autostart = startup::autostart();
        self.journal = report::summary();
        self.redraw();
    }

    /// 설정 화면의 단추를 눌렀을 때
    pub(super) fn act_settings(&mut self, action: Action) {
        if !matches!(action, Action::Reset | Action::Fonts | Action::OpenLog | Action::ClearLog | Action::Autostart) {
            self.before_reset = None;
        }
        match action {
            Action::Fonts => return self.open_picker(),
            Action::Font(i) => {
                if let Some(p) = self.picker.take() {
                    self.config.font = if i == 0 { String::new() } else { p.names[i].clone() };
                }
            }
            Action::FontSize(step) => self.config.font_size += step,
            Action::Mark(color) => self.config.mark_color = color,
            Action::Strength(step) => self.config.mark_strength += step,
            Action::DragKey(key) => {
                self.config.drag_key = key;
                self.note = Some(format!("이제 {}를 누른 채 창을 끌면 영역이 나타나요.", key.name()));
            }
            Action::Handles => self.config.handles = !self.config.handles,
            Action::Alerts => self.config.alerts = !self.config.alerts,
            Action::Autostart => {
                self.note = Some(match (app::toggle_autostart(), self.autostart) {
                    (false, _) => "바꾸지 못했어요. 회사 정책으로 막혀 있을 수 있어요.".into(),
                    (true, false) => "윈도우를 시작하면 창맞춤이 시계 옆 아이콘으로 조용히 켜져요.".into(),
                    (true, true) => "이제 윈도우를 시작해도 창맞춤이 켜지지 않아요.".into(),
                });
                return self.refresh_outside();
            }
            Action::OpenLog => self.later = Some(Later::OpenLog),
            Action::ClearLog => {
                self.note = Some(match report::clear() {
                    Ok(()) => "오류 기록을 지웠어요.".into(),
                    Err(e) => format!("기록을 지우지 못했어요. {e}"),
                });
                return self.refresh_outside();
            }
            Action::Reset => {
                let new = match self.before_reset.take() {
                    // 그사이에 바꾼 배치는 그대로 둔다.
                    Some(old) => Config {
                        gap: self.config.gap,
                        monitors: self.config.monitors.clone(),
                        mine: self.config.mine.clone(),
                        ..old
                    },
                    None => {
                        self.before_reset = Some(self.config.clone());
                        self.note = Some("설정을 처음 값으로 돌렸어요. 배치, 간격, 자동 실행은 그대로예요.".into());
                        self.config.reset()
                    }
                };
                self.config = new;
            }
            _ => return,
        }
        self.apply();
        self.update_theme();
    }

    fn open_picker(&mut self) {
        if self.picker.take().is_none() {
            let mut names = vec![format!("기본 ({})", default_font())];
            names.extend(korean_fonts());
            let at = names.iter().skip(1).position(|n| *n == self.config.font).map_or(0, |i| i + 1);
            let mut picker = Picker { names, top: 0, at: 0, scrolling: false };
            picker.scroll_to(at as isize - SHOWN as isize / 2);
            picker.move_to(at as isize);
            self.picker = Some(picker);
        }
        self.redraw();
    }

    /// 펼친 글꼴 목록의 자리
    fn picker_box(&self, p: &Picker) -> Rect {
        let button = self.slot(false, self.row(0, 0), 0, 240);
        let height = self.px(LINE * p.names.len().min(SHOWN) as i32 + 12);
        Rect::new(button.right - self.px(320), button.bottom + self.px(4), button.right, button.bottom + self.px(4) + height)
    }

    fn picker_row(&self, area: Rect, line: usize) -> Rect {
        let top = area.top + self.px(6 + line as i32 * LINE);
        Rect::new(area.left + self.px(6), top, area.right - self.px(20), top + self.px(LINE))
    }

    /// 옆 막대가 움직이는 자리와 막대
    fn picker_bar(&self, area: Rect, p: &Picker) -> Option<(Rect, Rect)> {
        (p.names.len() > SHOWN).then(|| {
            let track =
                Rect::new(area.right - self.px(16), area.top + self.px(6), area.right - self.px(4), area.bottom - self.px(6));
            let length = (track.height() * SHOWN as i32 / p.names.len() as i32).max(self.px(24));
            let top = track.top + (track.height() - length) * p.top as i32 / p.last_top().max(1) as i32;
            (track, Rect::new(track.left + self.px(3), top, track.right - self.px(3), top + length))
        })
    }

    /// 목록이 펼쳐져 있을 때 마우스가 가리키는 것
    pub(super) fn picker_hit(&self, at: Point) -> Option<Hit> {
        let p = self.picker.as_ref()?;
        let area = self.picker_box(p);
        let line = (0..SHOWN.min(p.names.len())).find(|&i| self.picker_row(area, i).contains(at));
        Some(line.map_or(Hit::Nothing, |i| Hit::Button(Action::Font(p.top + i))))
    }

    /// 목록이 펼쳐진 채로 눌렀을 때. 여기서 다 처리했으면 true.
    pub(super) fn picker_down(&mut self, at: Point) -> bool {
        let Some(p) = &self.picker else { return false };
        let area = self.picker_box(p);
        if !area.contains(at) {
            self.picker = None;
            self.redraw();
            return true;
        }
        if self.picker_bar(area, p).is_some_and(|(track, _)| track.contains(at)) {
            if let Some(p) = &mut self.picker {
                p.scrolling = true;
            }
            // SAFETY: 창 밖으로 나가도 마우스를 계속 받는다.
            unsafe { SetCapture(self.hwnd) };
            self.picker_drag(at);
            return true;
        }
        false
    }

    /// 옆 막대를 끄는 중이면 true.
    pub(super) fn picker_drag(&mut self, at: Point) -> bool {
        let Some(p) = self.picker.as_ref().filter(|p| p.scrolling) else { return false };
        let Some((track, bar)) = self.picker_bar(self.picker_box(p), p) else { return false };
        let room = (track.height() - bar.height()).max(1) as f32;
        let part = (at.y - track.top - bar.height() / 2) as f32 / room;
        let top = (part * p.last_top() as f32).round() as isize;
        if let Some(p) = &mut self.picker {
            p.scroll_to(top);
        }
        self.redraw();
        true
    }

    pub(super) fn picker_release(&mut self) {
        if let Some(p) = &mut self.picker {
            p.scrolling = false;
        }
    }

    pub(super) fn wheel(&mut self, steps: i32) {
        if let Some(p) = &mut self.picker {
            p.scroll_to(p.top as isize - steps as isize * 3);
            self.hover = Hit::Nothing;
            self.redraw();
        }
    }

    /// 목록이 펼쳐져 있을 때의 키. 처리했으면 true.
    pub(super) fn picker_key(&mut self, key: u16) -> bool {
        let Some(p) = &mut self.picker else { return false };
        let (at, page) = (p.at as isize, SHOWN as isize);
        match key {
            VK_UP => p.move_to(at - 1),
            VK_DOWN => p.move_to(at + 1),
            VK_PRIOR => p.move_to(at - page),
            VK_NEXT => p.move_to(at + page),
            VK_HOME => p.move_to(0),
            VK_END => p.move_to(isize::MAX),
            VK_RETURN | VK_SPACE => {
                let at = p.at;
                self.act(Action::Font(at));
            }
            VK_ESCAPE | VK_TAB => self.picker = None,
            _ => {}
        }
        self.redraw();
        true
    }

    /// 상자, 색 단추, 미리 보기
    pub(super) fn paint_settings(&self, canvas: &Canvas) {
        let t = &self.theme;
        let (left, right, width) = self.columns();
        let line = Some((self.scale, argb(255, t.border)));
        for (side, y, h, _) in self.boxes() {
            let r = self.rect(if side { right } else { left }, y, width, h);
            canvas.round(r, 8.0 * self.scale, Some(argb(255, t.panel)), line);
        }
        let sample = self.sample();
        canvas.round(sample, 6.0 * self.scale, Some(argb(255, mix(t.background, t.muted, 25))), None);
        for (r, target) in self.sample_zones(sample).into_iter().zip([false, true]) {
            paint_zone(canvas, t, r, self.scale, target);
        }
    }

    fn sample(&self) -> Rect {
        let (left, _, width) = self.columns();
        let (_, y, h, _) = self.boxes()[1];
        self.rect(left + PAD, y + 128, width - PAD * 2, h - 128 - 12)
    }

    fn sample_zones(&self, r: Rect) -> [Rect; 2] {
        let (r, half) = (r.inset(self.px(8)), self.px(4));
        let middle = (r.left + r.right) / 2;
        [Rect { right: middle - half, ..r }, Rect { left: middle + half, ..r }]
    }

    pub(super) fn paint_settings_text(&self, dc: HDC, normal: &Font, bold: &Font, small: &Font) {
        let t = &self.theme;
        let (left, right, width) = self.columns();
        for (side, y, _, title) in self.boxes() {
            let x = if side { right } else { left } + PAD;
            text(dc, bold, t.text, self.rect(x, y + 10, width - PAD * 2, 28), title, DT_LEFT);
        }
        let log = match &self.journal {
            None => "기록 없음".into(),
            Some(j) if j.errors == 0 => "오류 없음".into(),
            Some(j) => format!("{}개, 마지막 {}", j.errors, j.last),
        };
        let labels: [(usize, &[&str]); 4] = [
            (0, &["글꼴", "글자 크기", "화면 색"]),
            (1, &["색", "진하기"]),
            (2, &["창 끌 때 누르는 키", Swap::ALL[0].name(), Swap::ALL[1].name(), "창 사이 조절 막대"]),
            (3, &["윈도우 시작 시 자동 실행", "오류가 나면 알림", "오류 기록", "설정 되돌리기"]),
        ];
        for (i, rows) in labels {
            let x = if self.boxes()[i].0 { right } else { left } + PAD;
            for (row, label) in rows.iter().enumerate() {
                let y = self.row(i, row as i32);
                text(dc, normal, t.text, self.rect(x, y - 16, 200, 32), label, DT_LEFT);
            }
        }
        text(dc, small, t.muted, self.rect(right + PAD + 68, self.row(3, 2) - 16, width - PAD * 2 - 68 - 142, 32), &log, DT_LEFT);
        let value = |row: (usize, i32), s: String| {
            text(dc, bold, t.text, self.slot(false, self.row(row.0, row.1), 36, 48), &s, DT_CENTER);
        };
        value((0, 1), self.config.font_size.to_string());
        value((1, 1), format!("{}%", self.config.mark_strength));
        for (r, label) in self.sample_zones(self.sample()).into_iter().zip(["다른 영역", "놓을 영역"]) {
            text(dc, small, t.text, r, label, DT_CENTER);
        }
    }

    /// 켜고 끄는 단추. 켜면 강조색으로 차고 손잡이가 오른쪽으로 간다.
    pub(super) fn paint_switch(&self, canvas: &Canvas, b: &Button, hovered: bool) {
        let t = &self.theme;
        let middle = (b.rect.top + b.rect.bottom) / 2;
        let track = Rect::new(b.rect.right - self.px(44), middle - self.px(11), b.rect.right, middle + self.px(11));
        let radius = 11.0 * self.scale;
        let (fill, line, knob) = match b.selected {
            true => (if hovered { mix(t.accent, t.on_accent, 12) } else { t.accent }, t.accent, t.on_accent),
            false => (if hovered { t.hover } else { t.control }, t.muted, t.muted),
        };
        canvas.round(track, radius, Some(argb(255, fill)), Some((self.scale, argb(255, line))));
        let x = if b.selected { track.right - self.px(18) } else { track.left + self.px(4) };
        let r = Rect::new(x, middle - self.px(7), x + self.px(14), middle + self.px(7));
        canvas.round(r, 7.0 * self.scale, Some(argb(255, knob)), None);
    }

    /// 색 단추. 고른 색에는 바깥 테두리를 두른다.
    pub(super) fn paint_swatch(&self, canvas: &Canvas, b: &Button, color: u32, hovered: bool) {
        let t = &self.theme;
        let radius = 6.0 * self.scale;
        if b.selected {
            canvas.round(b.rect.inset(-self.px(3)), radius + 3.0 * self.scale, None, Some((2.0 * self.scale, argb(255, t.text))));
        }
        let line = if hovered { (2.0 * self.scale, argb(255, t.muted)) } else { (self.scale, argb(255, t.border)) };
        canvas.round(b.rect, radius, Some(argb(255, color)), Some(line));
    }

    /// 펼친 글꼴 목록. 다른 것을 모두 그린 뒤 맨 위에 그린다.
    pub(super) fn paint_picker(&self, dc: HDC) {
        let Some(p) = &self.picker else { return };
        let t = &self.theme;
        let area = self.picker_box(p);
        let rows: Vec<(usize, Rect)> =
            (0..SHOWN.min(p.names.len())).map(|i| (p.top + i, self.picker_row(area, i))).collect();
        {
            let canvas = Canvas::on_dc(dc);
            canvas.round(area, 8.0 * self.scale, Some(argb(255, t.control)), Some((self.scale, argb(255, t.muted))));
            for &(i, r) in &rows {
                if self.hover == Hit::Button(Action::Font(i)) || i == p.at {
                    let fill = if i == p.at { mix(t.control, t.accent, 30) } else { t.hover };
                    canvas.round(r, 5.0 * self.scale, Some(argb(255, fill)), None);
                }
            }
            if let Some((_, bar)) = self.picker_bar(area, p) {
                canvas.round(bar, 3.0 * self.scale, Some(argb(255, t.muted)), None);
            }
        }
        for (i, r) in rows {
            // 어떤 모양인지 보이도록 그 글꼴로 쓴다.
            let name = if i == 0 { default_font() } else { &p.names[i] };
            let r = Rect { left: r.left + self.px(10), ..r };
            text(dc, &Font::named(name, self.px(14), 400), t.text, r, &p.names[i], DT_LEFT);
        }
    }
}
