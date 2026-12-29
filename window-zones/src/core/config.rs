use super::hotkey::{Hotkey, Swap};
use super::layout::{default_for, presets, Node};
use serde::{Deserialize, Serialize};
use std::fs;
use std::io;
use std::path::Path;

pub const MAX_GAP: i32 = 32;
/// 저장할 수 있는 내 배치 수와 이름 길이
pub const MAX_MINE: usize = 8;
pub const MAX_NAME: usize = 20;

/// 모니터를 알아보는 정보.
#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct MonitorKey {
    /// 윈도우가 주는 장치 경로. 단자를 바꿔 꽂으면 달라질 수 있다.
    pub id: String,
    pub width: i32,
    pub height: i32,
}

impl MonitorKey {
    /// 장치 경로 가운데 제조사·모델 부분. `\\?\DISPLAY#GSM5B08#5&1a..#{..}`에서 `GSM5B08`.
    fn model(&self) -> Option<&str> {
        let mut parts = self.id.split('#');
        parts.next()?.ends_with("DISPLAY").then(|| parts.next()).flatten()
    }

    fn looks_like(&self, o: &MonitorKey) -> bool {
        self.model().is_some() && self.model() == o.model() && self.width == o.width && self.height == o.height
    }
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct Saved {
    pub monitor: MonitorKey,
    pub layout: Node,
}

/// 사용자가 이름을 붙여 둔 배치
#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct Mine {
    pub name: String,
    pub layout: Node,
}

/// 화면 색. `System`은 윈도우 설정을 따른다.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum ThemeMode {
    #[default]
    System,
    Light,
    Dark,
}

/// 글자 크기의 범위와 처음 값(배율 100% 기준 픽셀)
pub const FONT_SIZES: std::ops::RangeInclusive<i32> = 12..=20;
pub const FONT_SIZE: i32 = 14;
/// 영역 표시 진하기의 범위(퍼센트). 10씩 바뀐다.
pub const STRENGTHS: std::ops::RangeInclusive<i32> = 10..=90;

/// 창을 끌 때 영역이 나타나게 하는 키
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum DragKey {
    #[default]
    Shift,
    Ctrl,
    Alt,
}

impl DragKey {
    pub const ALL: [DragKey; 3] = [DragKey::Shift, DragKey::Ctrl, DragKey::Alt];

    pub fn name(self) -> &'static str {
        ["Shift", "Ctrl", "Alt"][self as usize]
    }

    /// 윈도우의 가상 키 번호
    pub fn code(self) -> u16 {
        [0x10, 0x11, 0x12][self as usize]
    }
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(default)]
pub struct Config {
    /// 영역 사이 간격(배율 100% 기준 픽셀).
    pub gap: i32,
    /// 맞춰 둔 창 사이에 조절 막대를 둘지
    pub handles: bool,
    pub theme: ThemeMode,
    pub monitors: Vec<Saved>,
    pub mine: Vec<Mine>,
    /// 창을 맞바꾸는 단축키. 쓰지 않으면 None.
    pub swap_monitors: Option<Hotkey>,
    pub swap_zones: Option<Hotkey>,
    /// 창맞춤 화면의 글꼴. 비어 있으면 Pretendard, 없으면 맑은 고딕.
    pub font: String,
    pub font_size: i32,
    /// 영역 표시와 조절 막대의 색(0xRRGGBB). None이면 윈도우 강조색.
    pub mark_color: Option<u32>,
    /// 영역 표시가 얼마나 진한지(퍼센트)
    pub mark_strength: i32,
    pub drag_key: DragKey,
    /// 오류가 나면 기록과 함께 알림도 띄울지
    pub alerts: bool,
}

/// 설정 파일을 읽은 결과
#[derive(Debug, PartialEq)]
pub enum Loaded {
    /// 처음 켰다
    Missing,
    Good(Config),
    /// 파일이 깨져 있었다. 읽을 수 있는 항목만 살린 설정과 이유.
    Damaged(Config, String),
    /// 파일은 있는데 열지 못했다. 덮어쓰면 안 된다.
    Unreadable(String),
}

impl Default for Config {
    fn default() -> Self {
        let x = Hotkey { ctrl: true, alt: true, shift: false, key: b'X' as u16 };
        Self {
            gap: 8,
            handles: true,
            theme: ThemeMode::System,
            monitors: Vec::new(),
            mine: Vec::new(),
            swap_monitors: Some(x),
            swap_zones: Some(Hotkey { shift: true, ..x }),
            font: String::new(),
            font_size: FONT_SIZE,
            mark_color: None,
            mark_strength: 50,
            drag_key: DragKey::Shift,
            alerts: true,
        }
    }
}

impl Config {
    /// 이 모니터에 저장해 둔 항목. 경로가 바뀌었어도 같은 모델·해상도면 이어서 쓴다.
    /// 단, 지금 연결된 다른 모니터의 것은 가져오지 않는다.
    fn position(&self, key: &MonitorKey, connected: &[MonitorKey]) -> Option<usize> {
        self.monitors.iter().position(|s| s.monitor.id == key.id).or_else(|| {
            self.monitors.iter().rposition(|s| {
                s.monitor.looks_like(key) && !connected.iter().any(|c| c.id == s.monitor.id)
            })
        })
    }

    pub fn layout(&self, key: &MonitorKey, connected: &[MonitorKey]) -> Node {
        match self.position(key, connected) {
            Some(i) => self.monitors[i].layout.clone(),
            None => default_for(key.width, key.height),
        }
    }

    pub fn set_layout(&mut self, key: &MonitorKey, layout: Node) {
        self.monitors.retain(|s| s.monitor.id != key.id);
        self.monitors.push(Saved { monitor: key.clone(), layout });
        // 거쳐 간 모니터가 끝없이 쌓이지 않도록 오래된 것부터 버린다.
        if self.monitors.len() > 32 {
            self.monitors.remove(0);
        }
    }

    fn sanitize(mut self) -> Self {
        self.gap = self.gap.clamp(0, MAX_GAP);
        self.monitors.retain(|s| s.layout.is_valid());
        self.mine.retain_mut(|m| {
            m.name = clean_name(&m.name);
            !m.name.is_empty() && m.layout.is_valid()
        });
        self.mine.truncate(MAX_MINE);
        self.font = clean(&self.font, 31);
        self.font_size = self.font_size.clamp(*FONT_SIZES.start(), *FONT_SIZES.end());
        self.mark_strength = self.mark_strength.clamp(*STRENGTHS.start(), *STRENGTHS.end());
        self.mark_color = self.mark_color.map(|c| c & 0xff_ffff);
        self.swap_monitors = self.swap_monitors.filter(Hotkey::is_valid);
        self.swap_zones = self.swap_zones.filter(|h| h.is_valid() && self.swap_monitors != Some(*h));
        self
    }

    /// 처음 값으로 되돌린다. 모니터별 배치, 간격, 내 배치는 남긴다.
    pub fn reset(&self) -> Self {
        Self { gap: self.gap, monitors: self.monitors.clone(), mine: self.mine.clone(), ..Self::default() }
    }

    pub fn hotkey(&self, swap: Swap) -> Option<Hotkey> {
        match swap {
            Swap::Monitors => self.swap_monitors,
            Swap::Zones => self.swap_zones,
        }
    }

    /// 단축키를 바꾼다. 다른 일에 쓰던 키면 그쪽은 비우고 true를 돌려준다.
    pub fn set_hotkey(&mut self, swap: Swap, hotkey: Option<Hotkey>) -> bool {
        let (mine, other) = match swap {
            Swap::Monitors => (&mut self.swap_monitors, &mut self.swap_zones),
            Swap::Zones => (&mut self.swap_zones, &mut self.swap_monitors),
        };
        *mine = hotkey;
        let taken = hotkey.is_some() && *other == hotkey;
        if taken {
            *other = None;
        }
        taken
    }

    /// 새 배치에 미리 적어 둘 이름. 아직 쓰지 않은 가장 작은 번호를 붙인다.
    pub fn next_name(&self) -> String {
        let name = |n: usize| format!("내 배치 {n}");
        (1..).map(name).find(|n| !self.mine.iter().any(|m| m.name == *n)).unwrap_or_default()
    }

    /// 배치에 이름을 붙여 저장한다. 같은 이름이 있으면 덮어쓴다. 이름이 비었거나 자리가 없으면 false.
    pub fn keep(&mut self, name: &str, layout: Node) -> bool {
        let name = clean_name(name);
        if name.is_empty() {
            return false;
        }
        if let Some(m) = self.mine.iter_mut().find(|m| m.name == name) {
            m.layout = layout;
            return true;
        }
        let room = self.mine.len() < MAX_MINE;
        if room {
            self.mine.push(Mine { name, layout });
        }
        room
    }

    /// 고를 수 있는 모든 배치. 준비된 배치 다음에 내 배치가 온다.
    pub fn choices(&self) -> Vec<(String, Node)> {
        let ready = presets().into_iter().map(|(name, layout)| (name.to_string(), layout));
        ready.chain(self.mine.iter().map(|m| (m.name.clone(), m.layout.clone()))).collect()
    }

    /// 내보낸 파일을 읽는다. 이 프로그램의 설정이 아니면 None.
    /// 파일에 없는 모니터가 지금 연결되어 있으면 `current`의 배치를 이어 쓴다.
    pub fn import(path: &Path, current: &Config, connected: &[MonitorKey]) -> Option<Self> {
        let text = fs::read_to_string(path).ok()?;
        let value: serde_json::Value = serde_json::from_str(text.trim_start_matches('\u{feff}')).ok()?;
        // 항목이 빠져 있어도 기본값으로 읽히므로, 다른 프로그램의 파일은 여기서 걸러 낸다.
        if value.get("gap").is_none() || value.get("monitors").is_none() {
            return None;
        }
        // 예전 버전에서 내보내 항목이 모자란 파일이면, 없는 항목은 지금 설정을 그대로 둔다.
        let mut merged = serde_json::to_value(current).ok()?;
        for (name, v) in value.as_object()? {
            merged[name] = v.clone();
        }
        let mut new = serde_json::from_value::<Config>(merged).ok()?.sanitize();
        for key in connected {
            if new.position(key, connected).is_none() && current.position(key, connected).is_some() {
                new.set_layout(key, current.layout(key, connected));
            }
        }
        Some(new)
    }

    /// 설정을 읽는다. 깨졌으면 원본을 `.손상`으로 남기고 읽을 수 있는 항목만 쓴다.
    pub fn load(path: &Path) -> Loaded {
        let bytes = match fs::read(path) {
            Ok(bytes) => bytes,
            Err(e) if e.kind() == io::ErrorKind::NotFound => return Loaded::Missing,
            Err(e) => return Loaded::Unreadable(e.to_string()),
        };
        let text = String::from_utf8_lossy(&bytes);
        let text = text.trim_start_matches('\u{feff}');
        match serde_json::from_str::<Config>(text) {
            Ok(c) => Loaded::Good(c.sanitize()),
            Err(e) => {
                let _ = fs::rename(path, path.with_extension("json.손상"));
                Loaded::Damaged(Self::salvage(text).sanitize(), e.to_string())
            }
        }
    }

    /// 항목을 하나씩 넣어 보며 읽히는 것만 남긴다.
    fn salvage(text: &str) -> Self {
        let mut kept = Self::default();
        let Ok(serde_json::Value::Object(items)) = serde_json::from_str(text) else { return kept };
        for (name, v) in items {
            let Ok(mut whole) = serde_json::to_value(&kept) else { continue };
            whole[&name] = v;
            if let Ok(c) = serde_json::from_value(whole) {
                kept = c;
            }
        }
        kept
    }

    /// 임시 파일에 쓴 뒤 바꿔치기해서, 저장 중 전원이 꺼져도 설정이 깨지지 않게 한다.
    pub fn save(&self, path: &Path) -> io::Result<()> {
        if let Some(dir) = path.parent() {
            fs::create_dir_all(dir)?;
        }
        let tmp = path.with_extension("json.임시");
        fs::write(&tmp, serde_json::to_vec_pretty(self)?)?;
        fs::rename(&tmp, path)
    }
}

fn clean_name(name: &str) -> String {
    clean(name, MAX_NAME)
}

fn clean(text: &str, longest: usize) -> String {
    let text: String = text.chars().filter(|c| !c.is_control()).collect();
    text.trim().chars().take(longest).collect::<String>().trim_end().to_string()
}

#[cfg(test)]
mod tests {
    use super::super::layout::presets;
    use super::*;

    fn key(id: &str) -> MonitorKey {
        MonitorKey { id: id.into(), width: 2560, height: 1440 }
    }

    const A: &str = r"\\?\DISPLAY#GSM5B08#5&1a2b&0&UID1#{e6f0}";
    const B: &str = r"\\?\DISPLAY#GSM5B08#5&1a2b&0&UID2#{e6f0}";
    const C: &str = r"\\?\DISPLAY#GSM5B08#5&9999&0&UID7#{e6f0}";
    const D: &str = r"\\?\DISPLAY#DEL40F3#5&9999&0&UID7#{e6f0}";

    #[test]
    fn 같은_모델_두_대도_따로_기억한다() {
        let mut c = Config::default();
        let on = [key(A), key(B)];
        c.set_layout(&on[0], presets()[1].1.clone());
        assert_eq!(c.layout(&on[0], &on).count(), 3);
        // B는 아직 고른 적이 없으므로 A의 배치를 가져오지 않는다.
        assert_eq!(c.layout(&on[1], &on).count(), 2);
        c.set_layout(&on[1], Node::Zone);
        assert_eq!(c.layout(&on[0], &on).count(), 3);
        assert_eq!(c.layout(&on[1], &on).count(), 1);
    }

    #[test]
    fn 단자를_바꿔_꽂아도_배치를_이어_쓴다() {
        let mut c = Config::default();
        c.set_layout(&key(A), presets()[6].1.clone());
        assert_eq!(c.layout(&key(C), &[key(C)]).count(), 4);
        assert_eq!(c.layout(&key(D), &[key(D)]).count(), 2);
    }

    #[test]
    fn 저장하고_다시_읽는다() {
        let dir = std::env::temp_dir().join(format!("wz-{}", std::process::id()));
        let path = dir.join("안쪽").join("설정.json");
        assert_eq!(Config::load(&path), Loaded::Missing);
        let mut c = Config { gap: 12, theme: ThemeMode::Dark, ..Default::default() };
        c.set_layout(&key(A), presets()[7].1.clone());
        assert!(c.keep("업무용", presets()[2].1.clone()));
        c.save(&path).unwrap();
        c.save(&path).unwrap();
        assert_eq!(Config::load(&path), Loaded::Good(c));

        fs::write(&path, "{깨진 파일").unwrap();
        assert!(matches!(Config::load(&path), Loaded::Damaged(c, _) if c == Config::default()));
        assert!(path.with_extension("json.손상").exists());

        // 잘못된 값은 그 항목만 버린다.
        fs::write(&path, r#"{"gap":999,"monitors":[{"monitor":{"id":"x","width":1,"height":1},"layout":{"split":{"axis":"rows","parts":[]}}}]}"#).unwrap();
        assert_eq!(Config::load(&path), Loaded::Good(Config { gap: MAX_GAP, ..Default::default() }));
        fs::remove_dir_all(dir).unwrap();
    }

    #[test]
    fn 내_배치를_이름으로_저장하고_덮어쓴다() {
        let mut c = Config::default();
        assert_eq!(c.next_name(), "내 배치 1");
        assert!(c.keep("내 배치 1", presets()[1].1.clone()));
        assert_eq!(c.next_name(), "내 배치 2");
        assert!(c.keep("  업무용\n", presets()[2].1.clone()));
        assert!(c.keep("업무용", presets()[3].1.clone()));
        assert_eq!(c.mine.len(), 2);
        assert_eq!(c.mine[1], Mine { name: "업무용".into(), layout: presets()[3].1.clone() });
        assert!(!c.keep("   ", Node::Zone));
        assert_eq!(c.choices().len(), presets().len() + 2);

        while c.mine.len() < MAX_MINE {
            assert!(c.keep(&c.next_name(), Node::Zone));
        }
        assert!(!c.keep("하나 더", Node::Zone));
        // 가득 찼어도 이미 있는 이름은 고칠 수 있다.
        assert!(c.keep("업무용", Node::Zone));
    }

    #[test]
    fn 내보낸_설정을_다시_불러온다() {
        let dir = std::env::temp_dir().join(format!("wz-import-{}", std::process::id()));
        let path = dir.join("창맞춤_설정.json");
        let mut old = Config { gap: 0, theme: ThemeMode::Light, ..Default::default() };
        old.set_layout(&key(A), presets()[1].1.clone());
        old.keep("업무용", presets()[6].1.clone());
        old.save(&path).unwrap();
        assert_eq!(Config::import(&path, &Config::default(), &[key(A)]), Some(old.clone()));

        // 파일에 없는 모니터는 지금 배치를 이어 쓰고, 같은 모델은 파일의 배치를 쓴다.
        let mut now = Config::default();
        now.set_layout(&key(C), Node::Zone);
        now.set_layout(&key(D), Node::Zone);
        let on = [key(C), key(D)];
        let new = Config::import(&path, &now, &on).unwrap();
        assert_eq!((new.gap, new.mine.len()), (0, 1));
        assert_eq!((new.layout(&on[0], &on).count(), new.layout(&on[1], &on).count()), (3, 1));

        for wrong in ["{}", "[1]", "글자", r#"{"gap":"넓게","monitors":[]}"#] {
            fs::write(&path, wrong).unwrap();
            assert_eq!(Config::import(&path, &now, &on), None, "{wrong}");
        }
        assert_eq!(Config::import(&dir.join("없음.json"), &now, &on), None);
        fs::remove_dir_all(dir).unwrap();
    }

    #[test]
    fn 단축키를_저장하고_겹치면_하나만_남긴다() {
        let mut c = Config::default();
        assert_eq!(c.hotkey(Swap::Monitors).unwrap().label(), "Ctrl+Alt+X");
        assert_eq!(c.hotkey(Swap::Zones).unwrap().label(), "Ctrl+Alt+Shift+X");
        let f9 = Hotkey { ctrl: true, key: 0x78, ..Default::default() };
        assert!(!c.set_hotkey(Swap::Zones, Some(f9)));
        assert!(c.set_hotkey(Swap::Monitors, Some(f9)));
        assert_eq!((c.swap_monitors, c.swap_zones), (Some(f9), None));
        // 비운 단축키는 다시 켜도 비어 있어야 한다.
        let text = serde_json::to_string(&c).unwrap();
        assert_eq!(serde_json::from_str::<Config>(&text).unwrap().sanitize(), c);
        // 단축키가 없던 때의 설정은 기본값으로 시작한다.
        let old: Config = serde_json::from_str(r#"{"gap":0}"#).unwrap();
        assert_eq!(old.swap_monitors, Config::default().swap_monitors);
    }

    #[test]
    fn 예전_파일을_불러와도_단축키는_그대로다() {
        let path = std::env::temp_dir().join(format!("zones-hotkey-{}.json", std::process::id()));
        fs::write(&path, r#"{"gap":4,"monitors":[]}"#).unwrap();
        let current = Config { swap_monitors: None, ..Default::default() };
        let new = Config::import(&path, &current, &[]);
        fs::remove_file(&path).unwrap();
        let new = new.unwrap();
        assert_eq!((new.gap, new.swap_monitors, new.swap_zones), (4, None, current.swap_zones));
    }

    #[test]
    fn 처음으로_되돌려도_배치는_남는다() {
        let mut c = Config { gap: 0, font: "굴림".into(), font_size: 18, mark_color: Some(1), ..Default::default() };
        c.drag_key = DragKey::Ctrl;
        c.swap_zones = None;
        c.set_layout(&key(A), presets()[1].1.clone());
        c.keep("업무", presets()[2].1.clone());
        let r = c.reset();
        assert_eq!((r.gap, &r.monitors, &r.mine), (0, &c.monitors, &c.mine));
        assert_eq!(Config { gap: 8, monitors: vec![], mine: vec![], ..r }, Config::default());
    }

    #[test]
    fn 이상한_값은_쓸_수_있는_범위로_고친다() {
        let c = Config { font_size: 99, mark_strength: 0, font: " 맑은\n 고딕 ".into(), ..Default::default() }.sanitize();
        assert_eq!((c.font_size, c.mark_strength, c.font.as_str()), (20, 10, "맑은 고딕"));
    }

    #[test]
    fn 한_항목이_깨져도_나머지는_살린다() {
        let path = std::env::temp_dir().join(format!("zones-damaged-{}.json", std::process::id()));
        let moved = path.with_extension("json.손상");
        assert_eq!(Config::load(&path), Loaded::Missing);
        fs::write(&path, r#"{"gap":4,"theme":"보라","font_size":16,"drag_key":"ctrl","mine":7}"#).unwrap();
        let Loaded::Damaged(c, why) = Config::load(&path) else { panic!("깨진 파일") };
        let want = Config { gap: 4, font_size: 16, drag_key: DragKey::Ctrl, ..Default::default() };
        assert_eq!(c, want);
        assert!(!why.is_empty() && moved.exists() && !path.exists());
        fs::write(&path, "{\"gap\":").unwrap();
        assert!(matches!(Config::load(&path), Loaded::Damaged(c, _) if c == Config::default()));
        fs::remove_file(&moved).unwrap();
    }
}
