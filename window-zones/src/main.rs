#![cfg_attr(windows, windows_subsystem = "windows")]

fn main() {
    #[cfg(windows)]
    window_zones::win::app::run();
    #[cfg(not(windows))]
    eprintln!("Windows 11에서 실행하는 프로그램입니다.");
}
