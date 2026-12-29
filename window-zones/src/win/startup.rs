//! 자동 실행 등록, 관리자 권한, 충돌하는 프로그램 확인.
use super::util::{from_wide, wide, APP_NAME};
use std::ptr::{null, null_mut};
use windows_sys::Win32::Foundation::{CloseHandle, INVALID_HANDLE_VALUE};
use windows_sys::Win32::System::Diagnostics::ToolHelp::*;
use windows_sys::Win32::System::Registry::*;
use windows_sys::Win32::UI::Shell::{IsUserAnAdmin, ShellExecuteW};
use windows_sys::Win32::UI::WindowsAndMessaging::SW_SHOWNORMAL;

const RUN_KEY: &str = r"Software\Microsoft\Windows\CurrentVersion\Run";
/// 작업 관리자의 "시작 앱"에서 끈 것이 적히는 곳
const APPROVED_KEY: &str = r"Software\Microsoft\Windows\CurrentVersion\Explorer\StartupApproved\Run";
/// 편집 창을 열지 않고 시작
pub const ARG_HIDDEN: &str = "--hidden";
/// 먼저 떠 있던 것이 끝나기를 기다렸다가 시작
pub const ARG_TAKEOVER: &str = "--takeover";
/// 비정상 종료 뒤에 스스로 다시 켠 것
pub const ARG_RESTARTED: &str = "--restarted";

fn exe() -> String {
    std::env::current_exe().map(|p| p.to_string_lossy().into_owned()).unwrap_or_default()
}

pub fn autostart() -> bool {
    // SAFETY: 값이 있는지만 확인한다.
    unsafe {
        RegGetValueW(
            HKEY_CURRENT_USER,
            wide(RUN_KEY).as_ptr(),
            wide(APP_NAME).as_ptr(),
            RRF_RT_REG_SZ,
            null_mut(),
            null_mut(),
            null_mut(),
        ) == 0
            && !turned_off()
    }
}

/// 등록은 되어 있지만 작업 관리자나 윈도우 설정에서 꺼 두었는지
fn turned_off() -> bool {
    let (mut value, mut size) = ([0u8; 32], 32u32);
    // SAFETY: 버퍼와 그 크기를 넘긴다.
    let status = unsafe {
        RegGetValueW(
            HKEY_CURRENT_USER,
            wide(APPROVED_KEY).as_ptr(),
            wide(APP_NAME).as_ptr(),
            RRF_RT_REG_BINARY,
            null_mut(),
            value.as_mut_ptr() as *mut _,
            &mut size,
        )
    };
    // 첫 바이트가 홀수면 꺼진 것이다.
    status == 0 && size > 0 && value[0] & 1 == 1
}

pub fn set_autostart(on: bool) -> bool {
    let (key, name) = (wide(RUN_KEY), wide(APP_NAME));
    // SAFETY: 문자열은 호출이 끝날 때까지 살아 있고, 크기는 바이트 단위로 넘긴다.
    unsafe {
        if on {
            let value = wide(&format!("\"{}\" {ARG_HIDDEN}", exe()));
            let bytes = (value.len() * 2) as u32;
            // 작업 관리자에서 꺼 둔 표시가 남아 있으면 등록해도 켜지지 않는다.
            RegDeleteKeyValueW(HKEY_CURRENT_USER, wide(APPROVED_KEY).as_ptr(), name.as_ptr());
            RegSetKeyValueW(HKEY_CURRENT_USER, key.as_ptr(), name.as_ptr(), REG_SZ, value.as_ptr() as *const _, bytes) == 0
        } else {
            RegDeleteKeyValueW(HKEY_CURRENT_USER, key.as_ptr(), name.as_ptr()) == 0
        }
    }
}

pub fn is_admin() -> bool {
    // SAFETY: 인자가 없다.
    unsafe { IsUserAnAdmin() != 0 }
}

/// 관리자 권한으로 새로 띄운다. 사용자가 승인하면 true.
pub fn relaunch_as_admin() -> bool {
    let args = format!("{ARG_HIDDEN} {ARG_TAKEOVER}");
    // SAFETY: 문자열은 호출이 끝날 때까지 살아 있다.
    let r = unsafe {
        ShellExecuteW(
            null_mut(),
            wide("runas").as_ptr(),
            wide(&exe()).as_ptr(),
            wide(&args).as_ptr(),
            null(),
            SW_SHOWNORMAL,
        )
    };
    r as isize > 32
}

/// FancyZones도 Shift+끌기를 쓰므로 함께 켜져 있으면 서로 창을 옮긴다.
pub fn fancyzones_running() -> bool {
    // SAFETY: 구조체 크기를 채우고, 핸들은 닫는다.
    unsafe {
        let snapshot = CreateToolhelp32Snapshot(TH32CS_SNAPPROCESS, 0);
        if snapshot == INVALID_HANDLE_VALUE {
            return false;
        }
        let mut entry = PROCESSENTRY32W { dwSize: size_of::<PROCESSENTRY32W>() as u32, ..Default::default() };
        let mut more = Process32FirstW(snapshot, &mut entry) != 0;
        let mut found = false;
        while more && !found {
            found = from_wide(&entry.szExeFile).eq_ignore_ascii_case("PowerToys.FancyZones.exe");
            more = Process32NextW(snapshot, &mut entry) != 0;
        }
        CloseHandle(snapshot);
        found
    }
}
