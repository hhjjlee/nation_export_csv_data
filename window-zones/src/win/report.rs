//! 오류를 파일로 남기고, 켜져 있으면 알림도 띄운다.
use super::app::MSG_ALERT;
use super::startup::{ARG_HIDDEN, ARG_RESTARTED, ARG_TAKEOVER};
use super::tray;
use super::util::{data_dir, from_wide, tick, wide};
use crate::core::journal::{self, Level, Summary};
use std::io::Write;
use std::path::PathBuf;
use std::ptr::null_mut;
use std::sync::atomic::{AtomicBool, AtomicIsize, Ordering::Relaxed};
use std::sync::Mutex;
use windows_sys::Wdk::System::SystemServices::RtlGetVersion;
use windows_sys::Win32::Foundation::{
    EXCEPTION_ACCESS_VIOLATION, EXCEPTION_ILLEGAL_INSTRUCTION, EXCEPTION_INT_DIVIDE_BY_ZERO, HMODULE, HWND, SYSTEMTIME,
};
use windows_sys::Win32::System::Diagnostics::Debug::{
    AddVectoredExceptionHandler, SetUnhandledExceptionFilter, EXCEPTION_POINTERS,
};
use windows_sys::Win32::System::LibraryLoader::*;
use windows_sys::Win32::System::SystemInformation::{GetLocalTime, OSVERSIONINFOW};
use windows_sys::Win32::System::Threading::{GetCurrentProcess, TerminateProcess};
use windows_sys::Win32::UI::Shell::ShellExecuteW;
use windows_sys::Win32::UI::WindowsAndMessaging::{PostMessageW, SW_SHOWNORMAL};

/// 기록 파일이 이보다 커지면 이전 파일로 넘기고 새로 시작한다.
const LIMIT: u64 = 256 * 1024;
/// 같은 오류는 잠잠해지고 이만큼 지난 뒤에만 다시 알린다.
const QUIET_MS: u32 = 10 * 60 * 1000;
/// 다시 켠 뒤 이 안에 또 멈추면 더는 다시 켜지 않는다.
const STABLE_MS: u32 = 60 * 1000;

static ALERTS: AtomicBool = AtomicBool::new(true);
static MAIN: AtomicIsize = AtomicIsize::new(0);
static CRASHED: AtomicBool = AtomicBool::new(false);
/// 아직 띄우지 않은 알림
static WAITING: Mutex<Vec<String>> = Mutex::new(Vec::new());
/// 이미 알린 오류와 마지막으로 난 때
static SEEN: Mutex<Vec<(String, u32)>> = Mutex::new(Vec::new());

pub fn set_alerts(on: bool) {
    ALERTS.store(on, Relaxed);
}

/// 알림을 띄울 창을 정한다.
pub fn set_window(hwnd: HWND) {
    MAIN.store(hwnd as isize, Relaxed);
}

pub fn path() -> PathBuf {
    data_dir().join("기록.txt")
}

fn older() -> PathBuf {
    data_dir().join("기록_이전.txt")
}

/// 비정상 종료를 다음에 켤 때 알리기 위한 표시
fn mark() -> PathBuf {
    data_dir().join("비정상 종료.txt")
}

/// 켜져 있는 동안만 있는 파일. 다음에 켤 때 남아 있으면 정상적으로 끝나지 않은 것이다.
fn running() -> PathBuf {
    data_dir().join("실행 중.txt")
}

fn write(level: Level, message: &str) {
    let mut t = SYSTEMTIME::default();
    // SAFETY: 지역 변수에 값을 받는다.
    unsafe { GetLocalTime(&mut t) };
    let time = format!("{:04}-{:02}-{:02} {:02}:{:02}:{:02}", t.wYear, t.wMonth, t.wDay, t.wHour, t.wMinute, t.wSecond);
    let _ = std::fs::create_dir_all(data_dir());
    if std::fs::metadata(path()).is_ok_and(|m| m.len() > LIMIT) {
        let _ = std::fs::rename(path(), older());
    }
    if let Ok(mut f) = std::fs::OpenOptions::new().create(true).append(true).open(path()) {
        let _ = writeln!(f, "{}", journal::line(&time, level, message));
    }
}

pub fn info(message: &str) {
    write(Level::Info, message);
}

pub fn warn(message: &str) {
    write(Level::Warning, message);
}

/// 오류를 남긴다. `title`이 같은 오류가 이어지면 알림은 한 번만 띄운다.
pub fn error(title: &str, detail: &str) {
    write(Level::Error, &format!("{title}: {detail}"));
    let Ok(mut seen) = SEEN.lock() else { return };
    let now = tick();
    let again = match seen.iter_mut().find(|s| s.0 == title) {
        Some(s) => now.wrapping_sub(std::mem::replace(&mut s.1, now)) < QUIET_MS,
        None => {
            seen.push((title.into(), now));
            false
        }
    };
    if !again {
        alert(title);
    }
    changed();
}

fn alert(title: &str) {
    if ALERTS.load(Relaxed) {
        if let Ok(mut w) = WAITING.lock() {
            w.push(title.into());
        }
    }
}

/// 알림은 상태를 잡고 있지 않을 때 띄우도록 메시지로 미룬다.
fn changed() {
    // SAFETY: 창이 아직 없으면 아무 일도 하지 않는다.
    unsafe {
        let main = MAIN.load(Relaxed) as HWND;
        if !main.is_null() {
            PostMessageW(main, MSG_ALERT, 0, 0);
        }
    }
}

/// 밀린 알림을 띄운다. 시계 옆 아이콘이 아직 없으면 남겨 둔다.
pub fn show_waiting(hwnd: HWND) {
    let waiting = WAITING.lock().map(|mut w| std::mem::take(&mut *w)).unwrap_or_default();
    let Some(last) = waiting.last() else { return };
    let title = if waiting.len() > 1 { format!("{last} 외 {}건", waiting.len() - 1) } else { last.clone() };
    if !tray::notify_error(hwnd, &title, "오류 기록에 남겼어요. 이 알림을 누르면 설정이 열립니다.") {
        if let Ok(mut w) = WAITING.lock() {
            w.splice(0..0, waiting);
        }
    }
}

/// 기록 파일이 있으면 오류 개수와 마지막 때. 없으면 None.
pub fn summary() -> Option<Summary> {
    let read = |p: PathBuf| std::fs::read(p).map(|b| String::from_utf8_lossy(&b).into_owned());
    match (read(older()), read(path())) {
        (Err(_), Err(_)) => None,
        (old, new) => Some(journal::summary(&(old.unwrap_or_default() + &new.unwrap_or_default()))),
    }
}

/// 기록 파일을 메모장 같은 기본 앱으로 연다.
pub fn open() -> bool {
    let file = if path().exists() { path() } else { older() };
    // SAFETY: 문자열은 호출이 끝날 때까지 살아 있다.
    let r = unsafe {
        let (verb, file) = (wide("open"), wide(&file.to_string_lossy()));
        ShellExecuteW(null_mut(), verb.as_ptr(), file.as_ptr(), std::ptr::null(), std::ptr::null(), SW_SHOWNORMAL)
    };
    r as isize > 32
}

pub fn clear() -> std::io::Result<()> {
    if let Ok(mut seen) = SEEN.lock() {
        seen.clear();
    }
    for file in [older(), path()] {
        match std::fs::remove_file(file) {
            Err(e) if e.kind() != std::io::ErrorKind::NotFound => return Err(e),
            _ => {}
        }
    }
    Ok(())
}

/// `10.0.26100`
pub fn windows_version() -> String {
    let mut v = OSVERSIONINFOW { dwOSVersionInfoSize: size_of::<OSVERSIONINFOW>() as u32, ..Default::default() };
    // SAFETY: 크기를 채운 구조체를 넘긴다.
    unsafe { RtlGetVersion(&mut v) };
    format!("{}.{}.{}", v.dwMajorVersion, v.dwMinorVersion, v.dwBuildNumber)
}

/// 비정상 종료를 붙잡아 기록하고 다시 켠다.
pub fn catch_crashes() {
    std::panic::set_hook(Box::new(|info| crash(&info.to_string())));
    // SAFETY: 프로그램이 끝날 때까지 있는 함수를 등록한다.
    unsafe {
        AddVectoredExceptionHandler(0, Some(on_own_exception));
        SetUnhandledExceptionFilter(Some(on_exception));
    }
}

/// 예외가 난 모듈과 그 안에서의 위치
unsafe fn place(e: *const EXCEPTION_POINTERS) -> (HMODULE, String) {
    let record = &*(*e).ExceptionRecord;
    let (mut module, mut path) = (null_mut(), [0u16; 512]);
    let flags = GET_MODULE_HANDLE_EX_FLAG_FROM_ADDRESS | GET_MODULE_HANDLE_EX_FLAG_UNCHANGED_REFCOUNT;
    GetModuleHandleExW(flags, record.ExceptionAddress as *const u16, &mut module);
    GetModuleFileNameW(module, path.as_mut_ptr(), path.len() as u32);
    let path = from_wide(&path);
    let name = path.rsplit('\\').next().unwrap_or_default();
    let at = (record.ExceptionAddress as usize).wrapping_sub(module as usize);
    (module, format!("윈도우 예외 {:08x}, 위치 {name}+{at:x}", record.ExceptionCode))
}

/// 창맞춤 코드에서 난 치명적인 예외. 창 메시지를 처리하는 도중에 나면 윈도우가 삼킬 수 있어 먼저 본다.
/// 다른 모듈에서 난 것은 그쪽에서 처리하고 넘어가는 일이 흔하므로 끝내 아무도 처리하지 않을 때만 기록한다.
unsafe extern "system" fn on_own_exception(e: *mut EXCEPTION_POINTERS) -> i32 {
    let code = (*(*e).ExceptionRecord).ExceptionCode;
    if matches!(code, EXCEPTION_ACCESS_VIOLATION | EXCEPTION_ILLEGAL_INSTRUCTION | EXCEPTION_INT_DIVIDE_BY_ZERO) {
        let (module, what) = place(e);
        if module == super::util::module() {
            crash(&what);
            TerminateProcess(GetCurrentProcess(), code as u32);
        }
    }
    // EXCEPTION_CONTINUE_SEARCH
    0
}

unsafe extern "system" fn on_exception(e: *const EXCEPTION_POINTERS) -> i32 {
    crash(&place(e).1);
    // EXCEPTION_EXECUTE_HANDLER: 윈도우의 오류 창 없이 끝낸다.
    1
}

fn crash(what: &str) {
    if CRASHED.swap(true, Relaxed) {
        return;
    }
    write(Level::Error, &format!("비정상 종료: {what}"));
    let main = MAIN.load(Relaxed) as HWND;
    if !main.is_null() {
        // 주인 없는 아이콘이 남지 않게 한다.
        tray::remove(main);
    }
    let again = std::env::args().any(|a| a == ARG_RESTARTED) && super::util::running_ms() < STABLE_MS;
    if !again {
        let _ = std::fs::write(mark(), what);
        let exe = std::env::current_exe().unwrap_or_default();
        if std::process::Command::new(exe).args([ARG_HIDDEN, ARG_TAKEOVER, ARG_RESTARTED]).spawn().is_ok() {
            return;
        }
    }
    // 메시지가 이 스레드로 다시 들어오지 않도록 다른 스레드에서 띄운다.
    let text = format!("오류가 나서 창맞춤을 끝냅니다. 다시 실행해 주세요.\n\n기록: {}", path().display());
    let _ = std::thread::spawn(move || tray::alert(null_mut(), &text)).join();
}

/// 지난번에 비정상 종료했으면 알린다. 기록은 그때 이미 남겼다.
pub fn check_last_run() {
    if std::fs::remove_file(mark()).is_ok() {
        alert("창맞춤에 오류가 나서 다시 켰어요");
        changed();
    } else if running().exists() {
        warn("지난번에 정상적으로 끝나지 않음 (강제 종료, 전원 꺼짐, 기록되지 않은 오류)");
    }
    let _ = std::fs::create_dir_all(data_dir());
    let _ = std::fs::write(running(), "");
}

/// 정상적으로 끝난다.
pub fn finished() {
    let _ = std::fs::remove_file(running());
}
