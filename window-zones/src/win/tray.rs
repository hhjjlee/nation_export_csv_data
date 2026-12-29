//! 시계 옆 아이콘과 메뉴.
use super::app::{MSG_TRAY, TRAY_ID};
use super::session;
use super::startup;
use super::util::{module, wide, APP_NAME};
use crate::core::hotkey::Swap;
use crate::core::layout::{presets, Node};
use std::ptr::null;
use std::sync::atomic::{AtomicBool, Ordering::Relaxed};
use windows_sys::Win32::Foundation::{HWND, POINT};
use windows_sys::Win32::UI::Shell::*;
use windows_sys::Win32::UI::WindowsAndMessaging::*;

pub enum Command {
    Edit,
    Settings,
    Preset { monitor: usize, preset: usize },
    Swap(Swap),
    Handles,
    Pause,
    Autostart,
    Admin,
    Quit,
}

const EDIT: usize = 1;
const PAUSE: usize = 2;
const AUTOSTART: usize = 3;
const ADMIN: usize = 4;
const QUIT: usize = 5;
const HANDLES: usize = 6;
const SETTINGS: usize = 7;
const SWAP: usize = 10;
const PRESET: usize = 1000;

fn data(hwnd: HWND) -> NOTIFYICONDATAW {
    NOTIFYICONDATAW { cbSize: size_of::<NOTIFYICONDATAW>() as u32, hWnd: hwnd, uID: TRAY_ID, ..Default::default() }
}

fn copy(to: &mut [u16], text: &str) {
    let last = to.len() - 1;
    for (t, c) in to[..last].iter_mut().zip(text.encode_utf16()) {
        *t = c;
    }
}

pub fn icon(size: i32) -> HICON {
    // 문자열 자리에 번호를 넣는 윈도우의 약속. 실행 파일에 들어 있는 1번 아이콘을 가리킨다.
    let id = std::ptr::without_provenance(1);
    // SAFETY: 번호로 찾으므로 포인터를 읽지 않는다.
    unsafe { LoadImageW(module(), id, IMAGE_ICON, size, size, LR_SHARED) as HICON }
}

/// 아이콘을 등록한다. 작업 표시줄이 아직 준비되지 않았으면 false.
pub fn add(hwnd: HWND, paused: bool) -> bool {
    let mut d = data(hwnd);
    d.uFlags = NIF_ICON | NIF_MESSAGE | NIF_TIP;
    d.uCallbackMessage = MSG_TRAY;
    // SAFETY: 구조체는 호출 동안 살아 있다.
    unsafe {
        d.hIcon = icon(GetSystemMetrics(SM_CXSMICON));
        copy(&mut d.szTip, &if paused { format!("{APP_NAME} (멈춤)") } else { format!("{APP_NAME} · {} 누르고 창 끌기", session::drag_key_name()) });
        Shell_NotifyIconW(NIM_MODIFY, &d) != 0 || Shell_NotifyIconW(NIM_ADD, &d) != 0
    }
}

pub fn remove(hwnd: HWND) {
    // SAFETY: 등록되지 않았으면 실패만 돌려준다.
    unsafe { Shell_NotifyIconW(NIM_DELETE, &data(hwnd)) };
}

/// 마지막으로 띄운 알림이 오류인지. 오류 알림을 누르면 설정을 연다.
static ERROR_SHOWN: AtomicBool = AtomicBool::new(false);

pub fn error_shown() -> bool {
    ERROR_SHOWN.load(Relaxed)
}

pub fn notify(hwnd: HWND, title: &str, text: &str) {
    ERROR_SHOWN.store(false, Relaxed);
    balloon(hwnd, NIIF_INFO, title, text);
}

/// 띄우지 못하면 false.
pub fn notify_error(hwnd: HWND, title: &str, text: &str) -> bool {
    ERROR_SHOWN.store(true, Relaxed);
    balloon(hwnd, NIIF_WARNING, title, text)
}

fn balloon(hwnd: HWND, kind: u32, title: &str, text: &str) -> bool {
    let mut d = data(hwnd);
    d.uFlags = NIF_INFO;
    d.dwInfoFlags = kind | NIIF_RESPECT_QUIET_TIME;
    copy(&mut d.szInfoTitle, title);
    copy(&mut d.szInfo, text);
    // SAFETY: 구조체는 호출 동안 살아 있다.
    unsafe { Shell_NotifyIconW(NIM_MODIFY, &d) != 0 }
}

/// 메뉴에 보일 것
pub struct Items<'a> {
    /// 모니터 이름과 지금 배치
    pub monitors: &'a [(String, Node)],
    /// 고를 수 있는 배치
    pub choices: &'a [(String, Node)],
    /// 창 맞바꾸기의 단축키. `Swap::ALL` 순서이며 없으면 빈 글자.
    pub hotkeys: [String; 2],
    pub handles: bool,
    pub paused: bool,
}

/// 메뉴를 띄우고 고른 항목을 돌려준다.
pub fn menu(hwnd: HWND, items: &Items) -> Option<Command> {
    let Items { monitors, choices, hotkeys, handles, paused } = items;
    let (handles, paused) = (*handles, *paused);
    let check = |on: bool| if on { MF_CHECKED } else { MF_UNCHECKED };
    // SAFETY: 메뉴는 끝에서 해제하고, 하위 메뉴는 함께 해제된다.
    let id = unsafe {
        let menu = CreatePopupMenu();
        let add = |m: HMENU, flags: u32, id: usize, text: &str| AppendMenuW(m, MF_STRING | flags, id, wide(text).as_ptr());
        add(menu, 0, EDIT, "영역 편집");
        add(menu, 0, SETTINGS, "설정");
        SetMenuDefaultItem(menu, EDIT as u32, 0);
        AppendMenuW(menu, MF_SEPARATOR, 0, null());
        for (m, (name, layout)) in monitors.iter().enumerate() {
            let sub = CreatePopupMenu();
            for (p, (label, node)) in choices.iter().enumerate() {
                if p == presets().len() {
                    AppendMenuW(sub, MF_SEPARATOR, 0, null());
                }
                // 메뉴에서 &는 단축키 표시라 두 번 적어야 글자로 나온다.
                let label = &label.replace('&', "&&");
                add(sub, check(node == layout), PRESET + m * 100 + p, label);
            }
            add(menu, MF_POPUP, sub as usize, name);
        }
        AppendMenuW(menu, MF_SEPARATOR, 0, null());
        for (i, (swap, hotkey)) in Swap::ALL.iter().zip(hotkeys).enumerate() {
            let off = paused || *swap == Swap::Monitors && monitors.len() < 2;
            add(menu, if off { MF_GRAYED } else { 0 }, SWAP + i, &format!("{}\t{hotkey}", swap.name()));
        }
        AppendMenuW(menu, MF_SEPARATOR, 0, null());
        add(menu, check(handles), HANDLES, "창 사이 조절 막대");
        add(menu, check(paused), PAUSE, "잠시 멈춤");
        add(menu, check(startup::autostart()), AUTOSTART, "윈도우 시작 시 자동 실행");
        if startup::is_admin() {
            add(menu, MF_GRAYED, ADMIN, "관리자 권한으로 실행 중");
        } else {
            add(menu, 0, ADMIN, "관리자 권한으로 다시 시작");
        }
        AppendMenuW(menu, MF_SEPARATOR, 0, null());
        add(menu, 0, QUIT, "끝내기");

        let mut p = POINT { x: 0, y: 0 };
        GetCursorPos(&mut p);
        // 이 두 줄이 없으면 바깥을 눌러도 메뉴가 닫히지 않는다.
        SetForegroundWindow(hwnd);
        let id = TrackPopupMenu(menu, TPM_RETURNCMD | TPM_NONOTIFY | TPM_RIGHTBUTTON, p.x, p.y, 0, hwnd, null());
        PostMessageW(hwnd, WM_NULL, 0, 0);
        DestroyMenu(menu);
        id as usize
    };
    Some(match id {
        EDIT => Command::Edit,
        SETTINGS => Command::Settings,
        HANDLES => Command::Handles,
        SWAP | 11 => Command::Swap(Swap::ALL[id - SWAP]),
        PAUSE => Command::Pause,
        AUTOSTART => Command::Autostart,
        ADMIN => Command::Admin,
        QUIT => Command::Quit,
        id if id >= PRESET => Command::Preset { monitor: (id - PRESET) / 100, preset: (id - PRESET) % 100 },
        _ => return None,
    })
}

pub fn alert(owner: HWND, text: &str) {
    // SAFETY: 문자열은 호출이 끝날 때까지 살아 있다.
    unsafe { MessageBoxW(owner, wide(text).as_ptr(), wide(APP_NAME).as_ptr(), MB_OK | MB_ICONINFORMATION) };
}
