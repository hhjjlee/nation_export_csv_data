use super::util::registry_dword;
use crate::core::config::ThemeMode;
use std::sync::atomic::{AtomicU32, AtomicU8, Ordering::Relaxed};

/// 사용자가 고른 화면 색. 편집 창, 영역 표시, 조절 막대가 함께 쓴다.
static MODE: AtomicU8 = AtomicU8::new(ThemeMode::System as u8);

pub fn set_mode(mode: ThemeMode) {
    MODE.store(mode as u8, Relaxed);
}

/// 색을 따로 고르지 않았다는 표시
const ACCENT: u32 = u32::MAX;
static MARK: AtomicU32 = AtomicU32::new(ACCENT);
static STRENGTH: AtomicU32 = AtomicU32::new(50);

/// 영역 표시의 색과 진하기(퍼센트)
pub fn set_mark(color: Option<u32>, strength: i32) {
    MARK.store(color.unwrap_or(ACCENT), Relaxed);
    STRENGTH.store(strength.clamp(0, 100) as u32, Relaxed);
}

/// 영역 표시를 칠할 때의 불투명도(0~255)
pub fn mark_alpha() -> u32 {
    STRENGTH.load(Relaxed) * 255 / 100
}

fn is_dark() -> bool {
    match MODE.load(Relaxed) {
        m if m == ThemeMode::Light as u8 => false,
        m if m == ThemeMode::Dark as u8 => true,
        _ => {
            registry_dword(r"Software\Microsoft\Windows\CurrentVersion\Themes\Personalize", "AppsUseLightTheme") == Some(0)
        }
    }
}

#[derive(Clone, Copy, PartialEq, Eq)]
pub struct Theme {
    pub dark: bool,
    /// 모두 0xRRGGBB
    pub background: u32,
    pub panel: u32,
    pub control: u32,
    pub hover: u32,
    pub border: u32,
    pub text: u32,
    pub muted: u32,
    pub accent: u32,
    pub on_accent: u32,
    /// 영역 표시와 조절 막대의 색
    pub mark: u32,
}

fn luminance(rgb: u32) -> u32 {
    let (r, g, b) = (rgb >> 16 & 255, rgb >> 8 & 255, rgb & 255);
    (r * 299 + g * 587 + b * 114) / 1000
}

/// 윈도우 설정의 강조색.
fn system_accent() -> u32 {
    match registry_dword(r"Software\Microsoft\Windows\DWM", "AccentColor") {
        // 저장 형식은 0xAABBGGRR
        Some(c) => (c & 0xff) << 16 | (c & 0xff00) | (c >> 16 & 0xff),
        None => 0x2563eb,
    }
}

pub fn mix(a: u32, b: u32, percent_b: u32) -> u32 {
    let ch = |s: u32| ((a >> s & 255) * (100 - percent_b) + (b >> s & 255) * percent_b) / 100;
    ch(16) << 16 | ch(8) << 8 | ch(0)
}

pub fn current() -> Theme {
    let dark = is_dark();
    let mut accent = system_accent();
    // 배경에 묻히는 강조색은 밝기를 조절한다.
    if dark && luminance(accent) < 90 {
        accent = mix(accent, 0xffffff, 35);
    } else if !dark && luminance(accent) > 170 {
        accent = mix(accent, 0x000000, 35);
    }
    let mark = match MARK.load(Relaxed) {
        ACCENT => accent,
        color => color,
    };
    let on_accent = if luminance(accent) > 140 { 0x111111 } else { 0xffffff };
    if dark {
        Theme {
            dark,
            background: 0x1f1f1f,
            panel: 0x2a2a2a,
            control: 0x363636,
            hover: 0x424242,
            border: 0x4d4d4d,
            text: 0xf5f5f5,
            muted: 0xb8b8b8,
            accent,
            on_accent,
            mark,
        }
    } else {
        Theme {
            dark,
            background: 0xf5f5f5,
            panel: 0xffffff,
            control: 0xffffff,
            hover: 0xe9e9e9,
            border: 0xcfcfcf,
            text: 0x1a1a1a,
            muted: 0x595959,
            accent,
            on_accent,
            mark,
        }
    }
}
