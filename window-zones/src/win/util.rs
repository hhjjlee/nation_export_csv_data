use crate::core::geometry::{Point, Rect};
use std::path::PathBuf;
use std::ptr::{null, null_mut};
use windows_sys::Win32::Foundation::{CloseHandle, FILETIME, HWND, POINT, RECT};
use windows_sys::Win32::Graphics::Dwm::{DwmGetWindowAttribute, DWMWA_EXTENDED_FRAME_BOUNDS};
use windows_sys::Win32::System::Registry::{RegGetValueW, HKEY_CURRENT_USER, RRF_RT_REG_DWORD};
use windows_sys::Win32::System::SystemInformation::GetSystemTimeAsFileTime;
use windows_sys::Win32::System::Threading::{
    GetCurrentProcess, GetProcessTimes, OpenProcess, QueryFullProcessImageNameW, PROCESS_QUERY_LIMITED_INFORMATION,
};
use windows_sys::Win32::UI::Input::KeyboardAndMouse::GetAsyncKeyState;
use windows_sys::Win32::UI::WindowsAndMessaging::{GetCursorPos, GetWindowRect, GetWindowThreadProcessId};

pub const APP_NAME: &str = "창맞춤";

pub fn wide(s: &str) -> Vec<u16> {
    s.encode_utf16().chain([0]).collect()
}

pub fn from_wide(s: &[u16]) -> String {
    let end = s.iter().position(|&c| c == 0).unwrap_or(s.len());
    String::from_utf16_lossy(&s[..end])
}

pub fn to_rect(r: RECT) -> Rect {
    Rect::new(r.left, r.top, r.right, r.bottom)
}

pub fn to_native(r: Rect) -> RECT {
    RECT { left: r.left, top: r.top, right: r.right, bottom: r.bottom }
}

pub fn cursor() -> Option<Point> {
    let mut p = POINT { x: 0, y: 0 };
    // SAFETY: 지역 변수에 값을 받는다.
    (unsafe { GetCursorPos(&mut p) } != 0).then_some(Point { x: p.x, y: p.y })
}

pub fn key_down(key: u16) -> bool {
    // SAFETY: 인자 외의 조건이 없는 함수.
    unsafe { GetAsyncKeyState(key as i32) < 0 }
}

pub fn window_rect(hwnd: HWND) -> Option<Rect> {
    let mut r = RECT::default();
    // SAFETY: 잘못된 창이면 0을 돌려준다.
    (unsafe { GetWindowRect(hwnd, &mut r) } != 0).then(|| to_rect(r))
}

/// 눈에 보이는 창 테두리. 알 수 없으면 창 전체.
pub fn visible_rect(hwnd: HWND) -> Option<Rect> {
    let mut r = RECT::default();
    // SAFETY: 크기에 맞는 버퍼를 넘긴다.
    let hr = unsafe {
        DwmGetWindowAttribute(
            hwnd,
            DWMWA_EXTENDED_FRAME_BOUNDS as u32,
            &mut r as *mut RECT as *mut _,
            size_of::<RECT>() as u32,
        )
    };
    if hr == 0 && r.right > r.left {
        Some(to_rect(r))
    } else {
        window_rect(hwnd)
    }
}

pub fn registry_dword(key: &str, name: &str) -> Option<u32> {
    let (mut value, mut size) = (0u32, 4u32);
    // SAFETY: 4바이트 버퍼와 그 크기를 넘긴다.
    let status = unsafe {
        RegGetValueW(
            HKEY_CURRENT_USER,
            wide(key).as_ptr(),
            wide(name).as_ptr(),
            RRF_RT_REG_DWORD,
            null_mut(),
            &mut value as *mut u32 as *mut _,
            &mut size,
        )
    };
    (status == 0).then_some(value)
}

/// 설정과 기록을 두는 곳. 시험할 때는 환경 변수로 바꾼다.
pub fn data_dir() -> PathBuf {
    if let Some(dir) = std::env::var_os("WINDOW_ZONES_DATA") {
        return dir.into();
    }
    PathBuf::from(std::env::var_os("APPDATA").unwrap_or_default()).join(APP_NAME)
}

/// 자동 시험에서만 남기는 자세한 기록.
pub fn trace(message: impl FnOnce() -> String) {
    if std::env::var_os("WINDOW_ZONES_TRACE").is_some() {
        super::report::info(&format!("({}) {}", tick(), message()));
    }
}

/// 윈도우를 켠 뒤 흐른 밀리초. 창 알림의 발생 시각과 같은 기준이다.
pub fn tick() -> u32 {
    // SAFETY: 인자가 없다.
    unsafe { windows_sys::Win32::System::SystemInformation::GetTickCount() }
}

/// 이 프로그램이 켜져 있던 시간
pub fn running_ms() -> u32 {
    let mut t = [FILETIME::default(); 5];
    let [start, exit, kernel, user, now] = &mut t;
    // SAFETY: 지역 변수에 값을 받는다.
    unsafe {
        GetProcessTimes(GetCurrentProcess(), start, exit, kernel, user);
        GetSystemTimeAsFileTime(now);
    }
    // 100나노초 단위
    let value = |f: &FILETIME| (f.dwHighDateTime as u64) << 32 | f.dwLowDateTime as u64;
    (value(&t[4]).saturating_sub(value(&t[0])) / 10_000).min(u32::MAX as u64) as u32
}

/// 창을 만든 앱의 파일 이름. 창 제목은 개인 정보가 섞일 수 있어 기록에 쓰지 않는다.
pub fn app_name(hwnd: HWND) -> String {
    let (mut pid, mut path, mut size) = (0, [0u16; 512], 512);
    // SAFETY: 버퍼 길이를 함께 넘기고, 연 핸들은 닫는다.
    unsafe {
        GetWindowThreadProcessId(hwnd, &mut pid);
        let process = OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, 0, pid);
        if !process.is_null() {
            QueryFullProcessImageNameW(process, 0, path.as_mut_ptr(), &mut size);
            CloseHandle(process);
        }
    }
    let path = from_wide(&path);
    path.rsplit('\\').next().filter(|n| !n.is_empty()).unwrap_or("알 수 없는 앱").to_string()
}

pub fn module() -> windows_sys::Win32::Foundation::HINSTANCE {
    // SAFETY: 이름이 없으면 자기 자신의 모듈을 돌려준다.
    unsafe { windows_sys::Win32::System::LibraryLoader::GetModuleHandleW(null()) }
}
