//! 화면에 떠 있는 창 목록과 앞뒤 순서.
use super::util::{from_wide, visible_rect};
use windows_sys::core::BOOL;
use windows_sys::Win32::Foundation::{HWND, LPARAM};
use windows_sys::Win32::Graphics::Dwm::{DwmGetWindowAttribute, DWMWA_CLOAKED};
use windows_sys::Win32::UI::WindowsAndMessaging::*;

/// 바탕 화면, 작업 표시줄, 시작 메뉴처럼 윈도우가 쓰는 창
const SHELL: [&str; 6] =
    ["Progman", "WorkerW", "Shell_TrayWnd", "Shell_SecondaryTrayWnd", "Windows.UI.Core.CoreWindow", "#32768"];

/// 다른 가상 데스크톱에 있는 등의 이유로 보이지 않는 창
pub fn cloaked(hwnd: HWND) -> bool {
    let mut value = 0u32;
    // SAFETY: 4바이트 버퍼를 넘긴다. 실패하면 0으로 남는다.
    unsafe { DwmGetWindowAttribute(hwnd, DWMWA_CLOAKED as u32, &mut value as *mut u32 as *mut _, 4) };
    value != 0
}

/// 사용자가 쓰고 있는 창인지. 최소화한 창, 알림, 화면 위 표시 같은 것은 뺀다.
fn usable(hwnd: HWND) -> bool {
    // SAFETY: 잘못된 창이면 모두 0을 돌려준다. 다른 프로그램의 응답을 기다리는 호출은 없다.
    unsafe {
        if IsWindowVisible(hwnd) == 0 || IsIconic(hwnd) != 0 || cloaked(hwnd) {
            return false;
        }
        let (style, extra) = (GetWindowLongPtrW(hwnd, GWL_STYLE) as u32, GetWindowLongPtrW(hwnd, GWL_EXSTYLE) as u32);
        let titled = style & WS_CAPTION == WS_CAPTION;
        let floating = extra & (WS_EX_NOACTIVATE | WS_EX_TRANSPARENT) != 0 && extra & WS_EX_APPWINDOW == 0;
        if floating || extra & WS_EX_TOOLWINDOW != 0 && !titled || !titled && GetWindowTextLengthW(hwnd) == 0 {
            return false;
        }
        let mut class = [0u16; 64];
        GetClassNameW(hwnd, class.as_mut_ptr(), class.len() as i32);
        !SHELL.contains(&from_wide(&class).as_str()) && visible_rect(hwnd).is_some_and(|r| r.width() > 1 && r.height() > 1)
    }
}

fn all() -> Vec<HWND> {
    unsafe extern "system" fn each(hwnd: HWND, out: LPARAM) -> BOOL {
        (*(out as *mut Vec<HWND>)).push(hwnd);
        1
    }
    let mut out: Vec<HWND> = Vec::new();
    // SAFETY: 콜백은 이 호출이 끝나기 전에만 불린다.
    unsafe { EnumWindows(Some(each), &mut out as *mut _ as LPARAM) };
    out
}

/// 쓰고 있는 창을 앞에 있는 것부터 차례로.
pub fn usable_windows() -> Vec<HWND> {
    all().into_iter().filter(|&h| usable(h)).collect()
}

/// 최대화했다 옮긴 창은 맨 앞으로 튀어나온다. 옮기기 전의 앞뒤 순서를 기억했다가 되돌린다.
#[derive(Default)]
pub struct Order {
    windows: Vec<HWND>,
    front: Option<HWND>,
    tries: u8,
}

impl Order {
    pub fn remember(windows: &[HWND]) -> Self {
        // SAFETY: 잘못된 창이면 0을 돌려준다.
        unsafe {
            let front = Some(GetForegroundWindow()).filter(|f| windows.contains(f));
            // 항상 위에 있는 창은 순서가 섞이지 않는다.
            let normal = |h: &HWND| GetWindowLongPtrW(*h, GWL_EXSTYLE) as u32 & WS_EX_TOPMOST == 0;
            Self { windows: windows.iter().copied().filter(normal).collect(), front, tries: 6 }
        }
    }

    /// 아직 되돌리지 못한 순서가 있는지
    pub fn pending(&self) -> bool {
        self.tries > 0
    }

    /// 순서를 맞춘다. 아직 확인할 것이 남았으면 true.
    pub fn restore(&mut self) -> bool {
        if self.tries == 0 {
            return false;
        }
        self.tries -= 1;
        // SAFETY: 기다리지 않는 호출이라 멈춘 앱에도 걸리지 않는다. 결과는 다음에 다시 본다.
        unsafe {
            if let Some(front) = self.front.filter(|&f| f != GetForegroundWindow()) {
                SetForegroundWindow(front);
            }
            self.windows.retain(|&h| IsWindow(h) != 0);
            let now: Vec<HWND> = all().into_iter().filter(|h| self.windows.contains(h)).collect();
            if now == self.windows {
                self.tries = 0;
                return false;
            }
            for pair in self.windows.windows(2) {
                let flags = SWP_NOMOVE | SWP_NOSIZE | SWP_NOACTIVATE | SWP_NOOWNERZORDER | SWP_ASYNCWINDOWPOS;
                SetWindowPos(pair[1], pair[0], 0, 0, 0, 0, flags);
            }
        }
        true
    }
}
