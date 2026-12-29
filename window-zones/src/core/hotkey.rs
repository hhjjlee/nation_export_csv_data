//! 단축키 하나. 저장 모양과 이름, 쓸 수 있는 조합인지를 정한다.
use serde::{Deserialize, Serialize};

/// 단축키로 하는 일
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Swap {
    /// 모니터 1과 모니터 2의 창을 맞바꾼다
    Monitors,
    /// 한 모니터 안에서 영역의 창을 맞바꾼다
    Zones,
}

impl Swap {
    pub const ALL: [Swap; 2] = [Swap::Monitors, Swap::Zones];

    pub fn name(self) -> &'static str {
        match self {
            Swap::Monitors => "모니터끼리 창 바꾸기",
            Swap::Zones => "영역끼리 창 바꾸기",
        }
    }
}

#[derive(Clone, Copy, Debug, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(default)]
pub struct Hotkey {
    pub ctrl: bool,
    pub alt: bool,
    pub shift: bool,
    /// 윈도우의 가상 키 번호
    pub key: u16,
}

const F1: u16 = 0x70;
const F4: u16 = 0x73;
const F24: u16 = 0x87;

/// 단축키에 쓸 수 있는 키의 이름. 쓸 수 없는 키면 None.
fn key_name(key: u16) -> Option<String> {
    let fixed = match key {
        0x30..=0x39 | 0x41..=0x5A => return Some((key as u8 as char).to_string()),
        0x60..=0x69 => return Some(format!("숫자판 {}", key - 0x60)),
        F1..=F24 => return Some(format!("F{}", key - F1 + 1)),
        0x20 => "Space",
        0x21 => "PageUp",
        0x22 => "PageDown",
        0x23 => "End",
        0x24 => "Home",
        0x25 => "←",
        0x26 => "↑",
        0x27 => "→",
        0x28 => "↓",
        0x2D => "Insert",
        0xBA => ";",
        0xBB => "=",
        0xBC => ",",
        0xBD => "-",
        0xBE => ".",
        0xBF => "/",
        0xC0 => "`",
        0xDB => "[",
        0xDC => "\\",
        0xDD => "]",
        0xDE => "'",
        _ => return None,
    };
    Some(fixed.into())
}

impl Hotkey {
    /// 복사(Ctrl+C)나 창 닫기(Alt+F4)처럼 다른 앱에서 늘 쓰는 키를 빼앗지 않는 조합인지.
    pub fn is_valid(&self) -> bool {
        let held = self.ctrl as u8 + self.alt as u8 + self.shift as u8;
        let function = (F1..=F24).contains(&self.key);
        let close = self.key == F4 && self.alt && held == 1;
        key_name(self.key).is_some() && !close && held >= if function { 1 } else { 2 }
    }

    /// `Ctrl+Alt+X`. 아직 마지막 키를 누르지 않았으면 `Ctrl+Alt+`.
    pub fn label(&self) -> String {
        let mut out = String::new();
        for (on, name) in [(self.ctrl, "Ctrl+"), (self.alt, "Alt+"), (self.shift, "Shift+")] {
            if on {
                out += name;
            }
        }
        out + &key_name(self.key).unwrap_or_default()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn hotkey(ctrl: bool, alt: bool, shift: bool, key: u16) -> Hotkey {
        Hotkey { ctrl, alt, shift, key }
    }

    #[test]
    fn 늘_쓰는_키는_단축키로_받지_않는다() {
        let c = b'C' as u16;
        assert!(!hotkey(false, false, false, c).is_valid());
        assert!(!hotkey(true, false, false, c).is_valid());
        assert!(!hotkey(false, false, true, c).is_valid());
        assert!(hotkey(true, true, false, c).is_valid());
        assert!(hotkey(false, true, true, c).is_valid());
        assert!(!hotkey(false, false, false, F1).is_valid());
        assert!(hotkey(true, false, false, F1).is_valid());
        assert!(!hotkey(false, true, false, F4).is_valid(), "Alt+F4는 창 닫기");
        assert!(!hotkey(true, true, false, 0x2E).is_valid(), "Ctrl+Alt+Delete는 윈도우가 쓴다");
    }

    #[test]
    fn 이름을_읽기_쉽게_적는다() {
        assert_eq!(hotkey(true, true, true, b'X' as u16).label(), "Ctrl+Alt+Shift+X");
        assert_eq!(hotkey(false, true, true, 0x25).label(), "Alt+Shift+←");
        assert_eq!(hotkey(true, false, false, F4).label(), "Ctrl+F4");
        assert_eq!(hotkey(true, true, false, 0).label(), "Ctrl+Alt+");
    }
}
