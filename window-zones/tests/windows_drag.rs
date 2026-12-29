//! 진짜 창을 진짜 마우스 입력으로 끌어 보는 시험. Windows에서만 돈다.
//!
//! 프로그램을 따로 띄우고, 시험용 창을 끌어 놓은 뒤 창의 실제 위치를 잰다.
//! `ZONES_EXE`로 시험할 실행 파일을, `ZONES_SHOTS`로 화면 사진을 남길 폴더를 정할 수 있다.

#[cfg(not(windows))]
fn main() {}

#[cfg(windows)]
fn main() {
    windows::main();
}

#[cfg(windows)]
mod windows {
    use std::path::PathBuf;
    use std::process::{Child, Command};
    use std::ptr::{null, null_mut};
    use std::sync::atomic::{AtomicI32, Ordering::SeqCst};
    use std::sync::mpsc;
    use std::thread::sleep;
    use std::time::{Duration, Instant};
    use window_zones::core::config::{Config, DragKey, ThemeMode};
    use window_zones::core::geometry::Rect;
    use window_zones::core::hotkey::Swap;
    use window_zones::core::joint::{self, moved, rescale};
    use window_zones::core::layout::Axis;
    use windows_sys::Win32::Foundation::*;
    use windows_sys::Win32::Graphics::Dwm::{DwmGetWindowAttribute, DWMWA_EXTENDED_FRAME_BOUNDS};
    use windows_sys::Win32::Graphics::Gdi::*;
    use windows_sys::Win32::System::LibraryLoader::GetModuleHandleW;
    use windows_sys::Win32::System::ProcessStatus::*;
    use windows_sys::Win32::System::Threading::*;
    use windows_sys::Win32::System::WindowsProgramming::{QueryProcessCycleTime, QueryThreadCycleTime};
    use windows_sys::Win32::UI::HiDpi::*;
    use windows_sys::Win32::UI::Input::KeyboardAndMouse::*;
    use windows_sys::Win32::UI::WindowsAndMessaging::*;

    fn wide(s: &str) -> Vec<u16> {
        s.encode_utf16().chain([0]).collect()
    }

    fn ms(n: u64) {
        sleep(Duration::from_millis(n));
    }

    /// 0보다 크면, 그 횟수만큼 창 크기를 뒤늦게 되돌리는 못된 앱 흉내를 낸다.
    static STUBBORN: AtomicI32 = AtomicI32::new(0);

    unsafe extern "system" fn proc(h: HWND, m: u32, w: WPARAM, l: LPARAM) -> LRESULT {
        match m {
            WM_WINDOWPOSCHANGED if STUBBORN.load(SeqCst) > 0 && !KeyState::held() => {
                SetTimer(h, 7, 25, None);
            }
            WM_TIMER if w == 7 => {
                KillTimer(h, 7);
                if STUBBORN.fetch_sub(1, SeqCst) > 0 {
                    SetWindowPos(h, null_mut(), 0, 0, 500, 400, SWP_NOMOVE | SWP_NOZORDER | SWP_NOACTIVATE);
                }
                return 0;
            }
            _ => {}
        }
        DefWindowProcW(h, m, w, l)
    }

    struct KeyState;
    impl KeyState {
        fn held() -> bool {
            unsafe { GetAsyncKeyState(VK_LBUTTON as i32) < 0 }
        }
    }

    /// 자기 스레드에서 메시지를 처리하는 시험용 창
    struct Window(HWND);

    impl Window {
        fn new(style: u32, r: Rect) -> Self {
            let (tx, rx) = mpsc::channel::<usize>();
            std::thread::spawn(move || unsafe {
                let class = wide("ZonesTestWindow");
                let wc = WNDCLASSW {
                    lpfnWndProc: Some(proc),
                    hInstance: GetModuleHandleW(null()),
                    lpszClassName: class.as_ptr(),
                    hbrBackground: (COLOR_WINDOW + 1) as usize as HBRUSH,
                    hCursor: LoadCursorW(null_mut(), IDC_ARROW),
                    ..Default::default()
                };
                RegisterClassW(&wc);
                let h = CreateWindowExW(
                    WS_EX_TOPMOST,
                    class.as_ptr(),
                    wide("시험 창").as_ptr(),
                    style | WS_VISIBLE,
                    r.left,
                    r.top,
                    r.width(),
                    r.height(),
                    null_mut(),
                    null_mut(),
                    GetModuleHandleW(null()),
                    null(),
                );
                tx.send(h as usize).unwrap();
                let mut m = MSG::default();
                while GetMessageW(&mut m, null_mut(), 0, 0) > 0 {
                    DispatchMessageW(&m);
                }
            });
            let h = Window(rx.recv().unwrap() as HWND);
            unsafe { SetForegroundWindow(h.0) };
            ms(250);
            h
        }

        fn rect(&self) -> Rect {
            unsafe {
                let mut r = RECT::default();
                GetWindowRect(self.0, &mut r);
                Rect::new(r.left, r.top, r.right, r.bottom)
            }
        }

        fn visible(&self) -> Rect {
            unsafe {
                let mut r = RECT::default();
                let hr = DwmGetWindowAttribute(self.0, DWMWA_EXTENDED_FRAME_BOUNDS as u32, &mut r as *mut _ as *mut _, 16);
                if hr != 0 || r.right <= r.left {
                    return self.rect();
                }
                Rect::new(r.left, r.top, r.right, r.bottom)
            }
        }

        /// 보이는 테두리가 `want`에 맞도록 바로 옮긴다.
        fn put(&self, want: Rect) {
            let (r, v) = (self.rect(), self.visible());
            let (l, t) = (want.left - (v.left - r.left), want.top - (v.top - r.top));
            let (w, h) = (want.width() + r.width() - v.width(), want.height() + r.height() - v.height());
            unsafe { SetWindowPos(self.0, null_mut(), l, t, w, h, SWP_NOZORDER | SWP_NOACTIVATE) };
            ms(100);
        }

        /// 최대화를 풀면 돌아갈 자리(보이지 않는 테두리 포함)
        fn normal(&self) -> Rect {
            let mut p = WINDOWPLACEMENT { length: size_of::<WINDOWPLACEMENT>() as u32, ..Default::default() };
            unsafe { GetWindowPlacement(self.0, &mut p) };
            let r = p.rcNormalPosition;
            Rect::new(r.left, r.top, r.right, r.bottom)
        }

        fn zoomed(&self) -> bool {
            unsafe { IsZoomed(self.0) != 0 }
        }

        /// 제목 표시줄에서 잡을 곳
        fn grip(&self) -> (i32, i32) {
            let v = self.visible();
            (v.left + 120, v.top + 14)
        }
    }

    impl Drop for Window {
        fn drop(&mut self) {
            unsafe { PostMessageW(self.0, WM_CLOSE, 0, 0) };
            ms(150);
        }
    }

    fn send(input: INPUT) {
        assert_eq!(unsafe { SendInput(1, &input, size_of::<INPUT>() as i32) }, 1, "입력을 보내지 못함");
    }

    fn key(vk: u16, down: bool) {
        let flags = if down { 0 } else { KEYEVENTF_KEYUP };
        send(INPUT {
            r#type: INPUT_KEYBOARD,
            Anonymous: INPUT_0 { ki: KEYBDINPUT { wVk: vk, wScan: 0, dwFlags: flags, time: 0, dwExtraInfo: 0 } },
        });
        ms(30);
    }

    /// 자판 배열과 상관없이 글자를 그대로 넣는다.
    fn type_text(text: &str) {
        for c in text.encode_utf16() {
            for flags in [KEYEVENTF_UNICODE, KEYEVENTF_UNICODE | KEYEVENTF_KEYUP] {
                send(INPUT {
                    r#type: INPUT_KEYBOARD,
                    Anonymous: INPUT_0 { ki: KEYBDINPUT { wVk: 0, wScan: c, dwFlags: flags, time: 0, dwExtraInfo: 0 } },
                });
            }
            ms(5);
        }
        ms(150);
    }

    fn tap(vk: u16) {
        key(vk, true);
        key(vk, false);
    }

    /// 단축키 하나를 누른다. 마지막이 글자 키다.
    fn chord(keys: &[u16]) {
        keys.iter().for_each(|&k| key(k, true));
        keys.iter().rev().for_each(|&k| key(k, false));
    }

    const SWAP_MONITORS: [u16; 3] = [VK_CONTROL, VK_MENU, VK_X];
    const SWAP_ZONES: [u16; 4] = [VK_CONTROL, VK_MENU, VK_SHIFT, VK_X];

    fn mouse(flags: u32, dx: i32, dy: i32) {
        send(INPUT {
            r#type: INPUT_MOUSE,
            Anonymous: INPUT_0 { mi: MOUSEINPUT { dx, dy, mouseData: 0, dwFlags: flags, time: 0, dwExtraInfo: 0 } },
        });
    }

    fn move_to(x: i32, y: i32) {
        unsafe {
            let (l, t) = (GetSystemMetrics(SM_XVIRTUALSCREEN), GetSystemMetrics(SM_YVIRTUALSCREEN));
            let (w, h) = (GetSystemMetrics(SM_CXVIRTUALSCREEN), GetSystemMetrics(SM_CYVIRTUALSCREEN));
            let n = |v: i32, s: i32, len: i32| (((v - s) as i64 * 65536 + 32768) / len as i64) as i32;
            mouse(MOUSEEVENTF_MOVE | MOUSEEVENTF_ABSOLUTE | MOUSEEVENTF_VIRTUALDESK, n(x, l, w), n(y, t, h));
        }
    }

    /// GitHub의 시험 장비는 시험 도중에 WSL 설치용 터미널을 스스로 띄운다. 클릭을 가로채지 않게 최소화한다.
    fn clear_way() {
        if std::env::var_os("GITHUB_ACTIONS").is_none() {
            return;
        }
        let class = wide("CASCADIA_HOSTING_WINDOW_CLASS");
        let mut h = null_mut();
        loop {
            h = unsafe { FindWindowExW(null_mut(), h, class.as_ptr(), null()) };
            if h.is_null() {
                return;
            }
            if unsafe { IsWindowVisible(h) != 0 && IsIconic(h) == 0 } {
                println!("시험 장비가 띄운 창을 최소화함: {}", describe(h));
                unsafe { ShowWindowAsync(h, SW_MINIMIZE) };
                ms(600);
            }
        }
    }

    fn press((x, y): (i32, i32)) {
        clear_way();
        move_to(x, y);
        ms(60);
        mouse(MOUSEEVENTF_LEFTDOWN, 0, 0);
        ms(60);
    }

    fn glide((x0, y0): (i32, i32), (x1, y1): (i32, i32)) {
        for i in 1..=12 {
            move_to(x0 + (x1 - x0) * i / 12, y0 + (y1 - y0) * i / 12);
            ms(15);
        }
        ms(60);
    }

    fn release() {
        mouse(MOUSEEVENTF_LEFTUP, 0, 0);
    }

    fn wait_for(limit: u64, mut f: impl FnMut() -> bool) -> bool {
        let start = Instant::now();
        while start.elapsed() < Duration::from_millis(limit) {
            if f() {
                return true;
            }
            ms(20);
        }
        f()
    }

    fn shoot(name: &str) {
        let Some(dir) = std::env::var_os("ZONES_SHOTS") else { return };
        std::fs::create_dir_all(&dir).unwrap();
        unsafe {
            let (x, y) = (GetSystemMetrics(SM_XVIRTUALSCREEN), GetSystemMetrics(SM_YVIRTUALSCREEN));
            let (w, h) = (GetSystemMetrics(SM_CXVIRTUALSCREEN), GetSystemMetrics(SM_CYVIRTUALSCREEN));
            let screen = GetDC(null_mut());
            let dc = CreateCompatibleDC(screen);
            let bitmap = CreateCompatibleBitmap(screen, w, h);
            SelectObject(dc, bitmap as _);
            BitBlt(dc, 0, 0, w, h, screen, x, y, SRCCOPY | CAPTUREBLT);
            let mut info = BITMAPINFO {
                bmiHeader: BITMAPINFOHEADER {
                    biSize: 40,
                    biWidth: w,
                    biHeight: -h,
                    biPlanes: 1,
                    biBitCount: 32,
                    ..Default::default()
                },
                ..Default::default()
            };
            let mut bits = vec![0u8; (w * h * 4) as usize];
            GetDIBits(dc, bitmap, 0, h as u32, bits.as_mut_ptr() as *mut _, &mut info, DIB_RGB_COLORS);
            DeleteDC(dc);
            DeleteObject(bitmap as _);
            ReleaseDC(null_mut(), screen);
            let mut out = b"BM".to_vec();
            out.extend((54 + bits.len() as u32).to_le_bytes());
            out.extend([0, 0, 0, 0, 54, 0, 0, 0, 40, 0, 0, 0]);
            out.extend(w.to_le_bytes());
            out.extend((-h).to_le_bytes());
            out.extend([1, 0, 32, 0]);
            out.extend([0u8; 24]);
            out.extend(bits);
            std::fs::write(PathBuf::from(dir).join(format!("{name}.bmp")), out).unwrap();
        }
    }

    struct App {
        child: Child,
        data: PathBuf,
    }

    impl App {
        /// 설정 파일을 미리 써 두고 시작한다.
        fn start_with(settings: &str) -> Self {
            let data = std::env::temp_dir().join(format!("zones-test-{}", std::process::id()));
            std::fs::create_dir_all(&data).unwrap();
            std::fs::write(data.join("설정.json"), settings).unwrap();
            App::start(&["--hidden"])
        }

        fn log(&self) -> String {
            std::fs::read_to_string(self.data.join("기록.txt")).unwrap_or_default()
        }

        fn config(&self) -> Config {
            let text = std::fs::read_to_string(self.data.join("설정.json")).unwrap_or_default();
            serde_json::from_str(&text).unwrap_or_default()
        }

        fn start(args: &[&str]) -> Self {
            let exe = std::env::var("ZONES_EXE").unwrap_or(env!("CARGO_BIN_EXE_window-zones").into());
            let data = std::env::temp_dir().join(format!("zones-test-{}", std::process::id()));
            let child = Command::new(exe).args(args).env("WINDOW_ZONES_DATA", &data).env("WINDOW_ZONES_TRACE", "1").spawn().unwrap();
            let class = wide("WindowZones.Main");
            assert!(wait_for(8000, || unsafe { !FindWindowW(class.as_ptr(), null()).is_null() }), "시작되지 않음");
            // 시작 작업을 마치고 메시지를 기다리기 시작할 때까지
            use std::os::windows::io::AsRawHandle;
            unsafe { WaitForInputIdle(child.as_raw_handle() as HANDLE, 8000) };
            ms(500);
            App { child, data }
        }

        /// 빗나갔을 때 프로그램이 남긴 기록의 끝부분을 보여 준다.
        fn explain(&self, w: &Window, want: Rect) {
            println!("맞추지 못함: 목표 {want:?} 실제 {:?}", w.visible());
            // 늦게라도 맞는지, 끝내 맞지 않는지 구분한다.
            let start = Instant::now();
            let late = wait_for(6000, || w.visible().near(&want, 2));
            println!("    {} ({}ms 더 기다림)", if late { "늦게 맞춤" } else { "끝내 맞지 않음" }, start.elapsed().as_millis());
            let log = std::fs::read_to_string(self.data.join("기록.txt")).unwrap_or_default();
            let lines: Vec<&str> = log.lines().collect();
            for line in &lines[lines.len().saturating_sub(6)..] {
                println!("    {line}");
            }
        }

        /// 실패가 있었으면 프로그램이 남긴 기록을 모두 보여 준다.
        /// 없었으면 최대화한 창을 옮긴 과정만 보여 준다.
        fn history(&self, failed: u32) {
            let log = std::fs::read_to_string(self.data.join("기록.txt")).unwrap_or_default();
            let wanted = log.lines().filter(|line| failed > 0 || line.contains("최대화"));
            wanted.for_each(|line| println!("    {line}"));
        }

        /// 지금까지 쓴 CPU 시간(밀리초). 작업 시간 기록은 15.6ms 단위라, 실제로 쓴 연산 횟수로 잰다.
        fn cpu(&self) -> f64 {
            use std::os::windows::io::AsRawHandle;
            use std::sync::OnceLock;
            static PER_MS: OnceLock<f64> = OnceLock::new();
            let per_ms = PER_MS.get_or_init(|| unsafe {
                let (mut a, mut b) = (0, 0);
                let start = Instant::now();
                QueryThreadCycleTime(GetCurrentThread(), &mut a);
                while start.elapsed() < Duration::from_millis(200) {
                    std::hint::spin_loop();
                }
                QueryThreadCycleTime(GetCurrentThread(), &mut b);
                (b - a) as f64 / start.elapsed().as_secs_f64() / 1000.0
            });
            let mut cycles = 0;
            unsafe { QueryProcessCycleTime(self.child.as_raw_handle() as HANDLE, &mut cycles) };
            cycles as f64 / per_ms
        }

        /// 쉬는 동안 쓴 CPU 시간. 시험 장비가 스스로 창을 띄우면 막대를 한 번 다시 맞추므로, 1ms를 넘으면 까닭을 남기고
        /// 두 번까지 다시 잰다. 끊임없이 감시하는 결함이라면 몇 번을 재도 넘는다.
        fn idle_cpu(&self, length: u64) -> f64 {
            let mut used = 0.0;
            for _ in 0..3 {
                let front = unsafe { GetForegroundWindow() };
                let before = self.cpu();
                ms(length);
                used = self.cpu() - before;
                if used < 1.0 {
                    break;
                }
                let now = unsafe { GetForegroundWindow() };
                println!("쉬는 동안 {used:.3}ms 씀. 맨 앞 창이 바뀜 {}: {} → {}", front != now, describe(front), describe(now));
            }
            used
        }

        /// 메모리(KB): 작업 집합과 전용
        fn memory(&self) -> (usize, usize) {
            use std::os::windows::io::AsRawHandle;
            let mut m = PROCESS_MEMORY_COUNTERS_EX::default();
            let size = size_of::<PROCESS_MEMORY_COUNTERS_EX>() as u32;
            unsafe { GetProcessMemoryInfo(self.child.as_raw_handle() as HANDLE, &mut m as *mut _ as *mut _, size) };
            (m.WorkingSetSize / 1024, m.PrivateUsage / 1024)
        }
    }

    impl Drop for App {
        fn drop(&mut self) {
            unsafe {
                PostMessageW(FindWindowW(wide("WindowZones.Main").as_ptr(), null()), WM_CLOSE, 0, 0);
            }
            if !wait_for(3000, || matches!(self.child.try_wait(), Ok(Some(_)))) {
                let _ = self.child.kill();
            }
            let _ = std::fs::remove_dir_all(&self.data);
        }
    }

    /// 이 프로그램이 띄운 파일 고르는 창
    fn file_dialog(app: &App) -> HWND {
        let class = wide("#32770");
        let mut h = null_mut();
        loop {
            h = unsafe { FindWindowExW(null_mut(), h, class.as_ptr(), null()) };
            let mut pid = 0;
            unsafe { GetWindowThreadProcessId(h, &mut pid) };
            if h.is_null() || pid == app.child.id() && unsafe { IsWindowVisible(h) } != 0 {
                return h;
            }
        }
    }

    /// 파일 고르는 창이 뜨면 경로를 적고 Enter를 누른다. 걸린 시간과 남은 창도 알려 준다.
    fn answer_file_dialog(app: &App, path: &std::path::Path) -> bool {
        let start = Instant::now();
        if !wait_for(25_000, || !file_dialog(app).is_null()) {
            println!("파일 창이 뜨지 않음. 맨 앞 창: {}", describe(unsafe { GetForegroundWindow() }));
            return false;
        }
        let dialog = file_dialog(app);
        println!("파일 창이 {}ms 만에 뜸: {}", start.elapsed().as_millis(), describe(dialog));
        // 이름 칸이 글자를 받을 준비가 될 때까지
        let thread = unsafe { GetWindowThreadProcessId(dialog, null_mut()) };
        let ready = wait_for(15_000, || unsafe {
            SetForegroundWindow(dialog);
            let mut info = GUITHREADINFO { cbSize: size_of::<GUITHREADINFO>() as u32, ..Default::default() };
            let mut class = [0u16; 32];
            GetGUIThreadInfo(thread, &mut info);
            let n = GetClassNameW(info.hwndFocus, class.as_mut_ptr(), 32);
            GetForegroundWindow() == dialog && String::from_utf16_lossy(&class[..n as usize]) == "Edit"
        });
        println!("이름 칸 준비 {ready} ({}ms)", start.elapsed().as_millis());
        ms(500);
        type_text(&path.to_string_lossy());
        shoot(&format!("파일창_{}", start.elapsed().as_millis()));
        tap(VK_RETURN);
        let closed = wait_for(15_000, || file_dialog(app).is_null());
        if !closed {
            println!("파일 창이 닫히지 않음. 맨 앞 창: {}", describe(unsafe { GetForegroundWindow() }));
        }
        closed
    }

    fn describe(h: HWND) -> String {
        unsafe {
            let (mut class, mut title, mut path, mut pid, mut size) = ([0u16; 128], [0u16; 128], [0u16; 260], 0, 260);
            GetClassNameW(h, class.as_mut_ptr(), 128);
            GetWindowTextW(h, title.as_mut_ptr(), 128);
            GetWindowThreadProcessId(h, &mut pid);
            let process = OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, 0, pid);
            QueryFullProcessImageNameW(process, 0, path.as_mut_ptr(), &mut size);
            CloseHandle(process);
            let mut r = RECT::default();
            GetWindowRect(h, &mut r);
            let s = |b: &[u16]| String::from_utf16_lossy(&b[..b.iter().position(|&c| c == 0).unwrap_or(b.len())]);
            let at = (r.left, r.top, r.right, r.bottom);
            format!("{} '{}' {} {at:?}", s(&class), s(&title), s(&path))
        }
    }

    /// 시험 창에 마우스가 닿는지 먼저 확인한다. 다른 창이 덮고 있으면 무엇인지 알려 준다.
    fn reachable(w: &Window) -> bool {
        let (x, y) = w.grip();
        move_to(x, y);
        ms(100);
        unsafe {
            let mut c = POINT { x: 0, y: 0 };
            GetCursorPos(&mut c);
            let under = GetAncestor(WindowFromPoint(POINT { x, y }), GA_ROOT);
            println!("커서 목표 {:?} 실제 {:?}", (x, y), (c.x, c.y));
            println!("커서 아래 창: {}", describe(under));
            println!("맨 앞 창: {}", describe(GetForegroundWindow()));
            under == w.0 && (c.x - x).abs() <= 1 && (c.y - y).abs() <= 1
        }
    }

    fn work_area() -> Rect {
        let mut r = RECT::default();
        unsafe { SystemParametersInfoW(SPI_GETWORKAREA, 0, &mut r as *mut _ as *mut _, 0) };
        Rect::new(r.left, r.top, r.right, r.bottom)
    }

    /// 주 모니터를 뺀 나머지의 작업 영역과 배율
    fn other_monitors() -> Vec<(Rect, f32)> {
        unsafe extern "system" fn each(m: HMONITOR, _: HDC, _: *mut RECT, out: LPARAM) -> i32 {
            let mut i = MONITORINFO { cbSize: size_of::<MONITORINFO>() as u32, ..Default::default() };
            let (mut dpi, mut y) = (96, 96);
            GetMonitorInfoW(m, &mut i);
            GetDpiForMonitor(m, MDT_EFFECTIVE_DPI, &mut dpi, &mut y);
            if i.dwFlags & MONITORINFOF_PRIMARY == 0 {
                let w = i.rcWork;
                (*(out as *mut Vec<(Rect, f32)>)).push((Rect::new(w.left, w.top, w.right, w.bottom), dpi as f32 / 96.0));
            }
            1
        }
        let mut out = Vec::new();
        unsafe { EnumDisplayMonitors(null_mut(), null(), Some(each), &mut out as *mut _ as LPARAM) };
        out
    }

    /// 화면 해상도를 바꾼다. `None`이면 원래대로.
    fn set_resolution(size: Option<(u32, u32)>) -> bool {
        unsafe {
            let Some((w, h)) = size else {
                return ChangeDisplaySettingsW(null(), 0) == DISP_CHANGE_SUCCESSFUL;
            };
            let mode = DEVMODEW {
                dmSize: size_of::<DEVMODEW>() as u16,
                dmPelsWidth: w,
                dmPelsHeight: h,
                dmFields: DM_PELSWIDTH | DM_PELSHEIGHT,
                ..Default::default()
            };
            ChangeDisplaySettingsW(&mode, CDS_FULLSCREEN) == DISP_CHANGE_SUCCESSFUL
        }
    }

    fn halves(work: Rect, scale: f32) -> (Rect, Rect) {
        halves_with(work, (8.0 * scale).round() as i32)
    }

    fn halves_with(work: Rect, gap: i32) -> (Rect, Rect) {
        let (near, far) = (gap / 2, gap - gap / 2);
        let all = work.inset(gap);
        if work.height() > work.width() {
            let mid = work.top + (work.height() + 1) / 2;
            (Rect { bottom: mid - near, ..all }, Rect { top: mid + far, ..all })
        } else {
            let mid = work.left + (work.width() + 1) / 2;
            (Rect { right: mid - near, ..all }, Rect { left: mid + far, ..all })
        }
    }

    fn center(r: Rect) -> (i32, i32) {
        ((r.left + r.right) / 2, (r.top + r.bottom) / 2)
    }

    /// Shift를 누른 채 창을 끌어 `want` 한가운데에 놓는다.
    fn carry(w: &Window, want: Rect) {
        key(VK_SHIFT, true);
        press(w.grip());
        glide(w.grip(), center(want));
        release();
        key(VK_SHIFT, false);
        wait_for(2500, || w.visible().near(&want, 2));
    }

    /// 그 자리에서 마우스를 받는 창이 조절 막대인지
    fn on_handle((x, y): (i32, i32)) -> bool {
        unsafe {
            let mut class = [0u16; 64];
            let n = GetClassNameW(WindowFromPoint(POINT { x, y }), class.as_mut_ptr(), 64);
            String::from_utf16_lossy(&class[..n as usize]).starts_with("WindowZones.Handle")
        }
    }

    fn pixel((x, y): (i32, i32)) -> u32 {
        unsafe {
            let dc = GetDC(null_mut());
            let color = GetPixel(dc, x, y);
            ReleaseDC(null_mut(), dc);
            color
        }
    }

    struct Report {
        failed: u32,
    }

    impl Report {
        fn check(&mut self, name: &str, ok: bool, detail: String) {
            println!("[{}] {name}  {detail}", if ok { "통과" } else { "실패" });
            self.failed += !ok as u32;
        }

        /// 창이 `want`에 자리 잡고 그대로 머무는지
        fn lands(&mut self, name: &str, w: &Window, want: Rect) {
            self.lands_within(2500, name, w, want);
        }

        fn lands_within(&mut self, limit: u64, name: &str, w: &Window, want: Rect) {
            let start = Instant::now();
            let ok = wait_for(limit, || w.visible().near(&want, 2));
            let took = start.elapsed().as_millis();
            ms(350);
            let now = w.visible();
            self.check(name, ok && now.near(&want, 2), format!("목표 {want:?} 실제 {now:?} ({took}ms)"));
        }
    }

    fn main_window() -> HWND {
        unsafe { FindWindowW(wide("WindowZones.Main").as_ptr(), null()) }
    }

    fn editor_window() -> HWND {
        unsafe { FindWindowW(wide("WindowZones.Editor").as_ptr(), null()) }
    }

    /// 편집 창 안의 자리(배율 100% 기준)를 누른다.
    fn click_at(scale: f32, x: i32, y: i32) {
        let mut p = POINT { x: (x as f32 * scale) as i32, y: (y as f32 * scale) as i32 };
        unsafe { ClientToScreen(editor_window(), &mut p) };
        // 시험 장비가 띄운 창이 덮고 있으면 비켜난 다음에 누른다.
        let ready = wait_for(5000, || {
            clear_way();
            unsafe { GetAncestor(WindowFromPoint(p), GA_ROOT) == editor_window() }
        });
        if !ready {
            println!("편집 창을 누를 수 없음: {}", describe(unsafe { WindowFromPoint(p) }));
        }
        press((p.x, p.y));
        release();
        ms(200);
    }

    fn reg(args: &[&str]) -> bool {
        let quiet = std::process::Stdio::null;
        Command::new("reg").args(args).stdout(quiet()).stderr(quiet()).status().is_ok_and(|s| s.success())
    }

    /// 끌 때 누르는 키를 Ctrl이나 Alt로 바꿔도 되는지
    fn drag_keys(t: &mut Report, home: Rect, (left, right): (Rect, Rect)) {
        for (key_name, vk) in [("ctrl", VK_CONTROL), ("alt", VK_MENU)] {
            let app = App::start_with(&format!(r#"{{"drag_key":"{key_name}"}}"#));
            let w = Window::new(WS_OVERLAPPEDWINDOW, home);
            for (name, want) in [("오른쪽", right), ("왼쪽", left)] {
                key(vk, true);
                press(w.grip());
                glide(w.grip(), center(want));
                release();
                key(vk, false);
                t.lands(&format!("{key_name} 누르고 끌기: {name} 영역"), &w, want);
                let mut info = GUITHREADINFO { cbSize: size_of::<GUITHREADINFO>() as u32, ..Default::default() };
                unsafe { GetGUIThreadInfo(GetWindowThreadProcessId(w.0, null_mut()), &mut info) };
                let menu = info.flags & (GUI_INMENUMODE | GUI_SYSTEMMENUMODE) != 0;
                t.check(&format!("{key_name}를 떼도 앱 메뉴가 열리지 않음"), !menu, format!("{:x}", info.flags));
                if menu {
                    tap(VK_ESCAPE);
                }
            }
            carry(&w, right);
            ms(500);
            t.check(&format!("{key_name}로 바꾸면 Shift에는 반응하지 않음"), !w.visible().near(&right, 2), format!("{:?}", w.visible()));
            drop(w);
            drop(app);
        }
    }

    /// 깨진 설정과 비정상 종료를 기록하고 되살아나는지
    fn troubles(t: &mut Report) {
        {
            let app = App::start_with(r#"{"gap":4,"theme":"보라","font_size":16}"#);
            let c = app.config();
            let saved = c.gap == 4 && c.font_size == 16 && app.data.join("설정.json.손상").exists();
            t.check("깨진 설정은 읽을 수 있는 것만 살림", saved, format!("간격 {} 글자 {}", c.gap, c.font_size));
            t.check("깨진 설정을 오류로 기록", app.log().contains("[오류] 설정 파일이 깨져"), String::new());
            shoot("오류알림");
        }
        for (mode, want) in [("panic", "시험용 오류"), ("fault", "윈도우 예외 c0000005"), ("system", "윈도우 예외 c0000005")] {
            std::env::set_var("WINDOW_ZONES_CRASH", mode);
            let mut app = App::start(&["--hidden"]);
            std::env::remove_var("WINDOW_ZONES_CRASH");
            let first = app.child.id();
            let ended = wait_for(6000, || matches!(app.child.try_wait(), Ok(Some(_))));
            let process = || {
                let mut pid = 0;
                unsafe { GetWindowThreadProcessId(main_window(), &mut pid) };
                pid
            };
            let again = wait_for(8000, || process() != 0 && process() != first);
            let log = app.log();
            let line = log.lines().find(|l| l.contains("[오류] 비정상 종료")).unwrap_or("기록 없음").to_string();
            t.check(&format!("비정상 종료({mode})를 기록"), ended && line.contains(want), line);
            t.check(&format!("비정상 종료({mode}) 뒤 스스로 다시 켜짐"), again, format!("{first} → {}", process()));
            ms(1500);
            shoot(&format!("다시켜짐_{mode}"));
            t.check("다시 켜진 뒤에는 표시를 지움", !app.data.join("비정상 종료.txt").exists(), String::new());
            let now = main_window();
            unsafe { PostMessageW(now, WM_CLOSE, 0, 0) };
            let closed = wait_for(4000, || main_window().is_null()) && !app.data.join("실행 중.txt").exists();
            t.check("다시 켜진 프로그램이 정상적으로 끝남", closed, String::new());
        }
    }

    /// 편집 창의 설정 화면. 열린 채로 시작해 영역 화면으로 돌려놓는다.
    fn settings_page(t: &mut Report, app: &App, scale: f32) {
        let click = |x: i32, y: i32| click_at(scale, x, y);
        let config = || app.config();
        let width = || unsafe {
            let mut r = RECT::default();
            GetClientRect(editor_window(), &mut r);
            r.right
        };
        click(808, 38);
        shoot("설정");

        let start = Instant::now();
        click(306, 132);
        println!("글꼴 목록을 펼치는 데 {}ms", start.elapsed().as_millis());
        shoot("설정_글꼴목록");
        tap(VK_DOWN);
        tap(VK_RETURN);
        let chosen = wait_for(2000, || !config().font.is_empty());
        shoot("설정_글꼴바꾼뒤");
        t.check("글꼴 고르기", chosen, config().font);
        click(306, 132);
        tap(VK_HOME);
        tap(VK_RETURN);
        t.check("기본 글꼴로 돌아가기", wait_for(2000, || config().font.is_empty()), config().font);
        click(306, 132);
        tap(VK_ESCAPE);
        t.check("Esc는 글꼴 목록만 닫음", !editor_window().is_null() && config().font.is_empty(), String::new());

        let before = width();
        click(398, 172);
        let bigger = wait_for(2000, || config().font_size == 15 && width() > before);
        shoot("설정_글자크기");
        t.check("글자 크기를 키우면 창도 함께 커짐", bigger, format!("{} {before} → {}", config().font_size, width()));
        click_at(scale * width() as f32 / before as f32, 314, 172);
        let same = wait_for(2000, || config().font_size == 14 && width() == before);
        t.check("글자 크기를 되돌리면 창도 원래 크기", same, format!("{} {}", config().font_size, width()));

        click(307, 316);
        click(398, 356);
        let c = config();
        shoot("설정_색");
        t.check("영역 표시 색과 진하기", c.mark_color == Some(0xea580c) && c.mark_strength == 60, format!("{:?} {}", c.mark_color, c.mark_strength));
        click(738, 132);
        t.check("끌 때 누르는 키 고르기", wait_for(2000, || config().drag_key == DragKey::Ctrl), format!("{:?}", config().drag_key));
        click(818, 252);
        t.check("조절 막대 끄기", wait_for(2000, || !config().handles), String::new());
        click(818, 396);
        t.check("오류 알림 끄기", wait_for(2000, || !config().alerts), String::new());

        let run = r"HKCU\Software\Microsoft\Windows\CurrentVersion\Run";
        let approved = r"HKCU\Software\Microsoft\Windows\CurrentVersion\Explorer\StartupApproved\Run";
        let there = |k: &str| reg(&["query", k, "/v", "창맞춤"]);
        let clean = !there(run);
        click(818, 356);
        t.check("자동 실행 켜기", clean && wait_for(3000, || there(run)), String::new());
        // 작업 관리자에서 끈 상태를 흉내 낸다. 화면을 다시 열면 꺼진 것으로 보이고, 누르면 다시 켜져야 한다.
        reg(&["add", approved, "/v", "창맞춤", "/t", "REG_BINARY", "/d", "030000000000000000000000", "/f"]);
        click(100, 38);
        click(808, 38);
        shoot("설정_작업관리자에서끔");
        click(818, 356);
        t.check("작업 관리자에서 꺼 둔 자동 실행도 다시 켜짐", wait_for(3000, || there(run) && !there(approved)), String::new());
        click(818, 356);
        t.check("자동 실행 끄기", wait_for(3000, || !there(run)), String::new());

        let changed = config();
        click(792, 476);
        let reset = wait_for(2000, || config() == changed.reset());
        shoot("설정_처음값");
        t.check("처음 값으로 되돌리기", reset && changed != changed.reset(), String::new());
        click(792, 476);
        t.check("되돌리기 취소", wait_for(2000, || config() == changed), String::new());
        click(792, 476);
        t.check("다시 처음 값으로", wait_for(2000, || config() == changed.reset()), String::new());

        t.check("기록에 환경이 남음", app.log().contains("[안내] 시작 "), app.log().lines().next().unwrap_or_default().into());
        click(806, 436);
        t.check("오류 기록 지우기", wait_for(2000, || !app.log().contains("[안내] 시작 ")), String::new());
        click(100, 38);
    }

    /// 맞춰 둔 두 창 사이의 조절 막대. 두 창 모두 이미 제자리에 있어야 한다.
    fn resize_pair(t: &mut Report, app: &App, place: &str, (a, ra): (&Window, Rect), (b, rb): (&Window, Rect)) {
        let j = joint::find(&[ra, rb], 64).pop().expect("맞닿은 두 창");
        let columns = j.axis == Axis::Columns;
        let spot = center(j.strip);
        let along = |p: (i32, i32), d: i32| if columns { (p.0 + d, p.1) } else { (p.0, p.1 + d) };
        let saved = || std::fs::read_to_string(app.data.join("설정.json")).unwrap_or_default();
        let before = saved();

        move_to(ra.left + 60, ra.top + 60);
        let there = wait_for(2000, || on_handle(spot));
        t.check(&format!("{place}: 두 창 사이에 막대가 놓임"), there, format!("{:?}", j.strip));
        ms(150);
        let plain = pixel(spot);
        move_to(spot.0, spot.1);
        let lit = wait_for(1000, || pixel(spot) != plain);
        shoot(&format!("막대_{place}"));
        t.check(&format!("{place}: 마우스를 대면 막대가 보임"), lit, format!("{plain:06x} → {:06x}", pixel(spot)));
        move_to(ra.left + 60, ra.top + 60);
        let gone = wait_for(1000, || pixel(spot) == plain);
        t.check(&format!("{place}: 마우스를 치우면 막대가 사라짐"), gone, String::new());

        let (na, nb) = (moved(j.axis, true, ra, 120), moved(j.axis, false, rb, 120));
        press(spot);
        glide(spot, along(spot, 120));
        let live = wait_for(1000, || a.visible().near(&na, 2) && b.visible().near(&nb, 2));
        shoot(&format!("막대끄는중_{place}"));
        t.check(&format!("{place}: 끄는 동안 두 창이 따라 움직임"), live, format!("{:?} {:?}", a.visible(), b.visible()));
        release();
        t.lands(&format!("{place}: 놓은 뒤 앞 창"), a, na);
        t.lands(&format!("{place}: 놓은 뒤 뒤 창"), b, nb);
        t.check(&format!("{place}: 저장된 배치는 그대로"), saved() == before, String::new());

        let spot = along(spot, 120);
        t.check(&format!("{place}: 막대가 새 경계로 옮겨 감"), wait_for(2000, || on_handle(spot)), String::new());
        press(spot);
        glide(spot, along(spot, -200));
        let pulled = moved(j.axis, true, na, -200);
        let moving = wait_for(1000, || a.visible().near(&pulled, 2));
        t.check(&format!("{place}: Esc를 누르기 전에는 움직이고 있음"), moving, format!("{:?}", a.visible()));
        key(VK_ESCAPE, true);
        key(VK_ESCAPE, false);
        ms(150);
        release();
        t.lands(&format!("{place}: 끌다가 Esc를 누르면 앞 창 제자리"), a, na);
        t.lands(&format!("{place}: 끌다가 Esc를 누르면 뒤 창 제자리"), b, nb);

        wait_for(2000, || on_handle(spot));
        key(VK_SHIFT, true);
        press(spot);
        glide(spot, along(spot, -200));
        key(VK_ESCAPE, true);
        key(VK_ESCAPE, false);
        ms(150);
        release();
        key(VK_SHIFT, false);
        t.lands(&format!("{place}: Shift를 누른 채 Esc를 눌러도 앞 창 제자리"), a, na);

        wait_for(2000, || on_handle(spot));
        press(spot);
        glide(spot, along(spot, -120));
        release();
        t.lands(&format!("{place}: 되돌려 끌기 앞 창"), a, ra);
        t.lands(&format!("{place}: 되돌려 끌기 뒤 창"), b, rb);
    }

    /// 주어진 창들을 앞에 있는 것부터 차례로
    fn stacking(windows: &[&Window]) -> Vec<usize> {
        let mut out = Vec::new();
        let mut h = unsafe { GetTopWindow(null_mut()) };
        while !h.is_null() {
            out.extend(windows.iter().position(|w| w.0 == h));
            h = unsafe { GetWindow(h, GW_HWNDNEXT) };
        }
        out
    }

    /// 단축키로 창 맞바꾸기. `areas`는 모니터 1과 2의 작업 영역이다.
    /// `real`이면 진짜 마우스로 맞춘 창과 조절 막대까지 시험한다. `split`이면 한 화면을 둘로 나눈 흉내라 최대화한 창의 크기는 보지 않는다.
    fn swaps(t: &mut Report, areas: [Rect; 2], scale: f32, real: bool, split: bool) {
        let [one, two] = areas;
        println!("맞바꾸기 시험: 모니터 1 {one:?}, 모니터 2 {two:?}");
        let ((a1, a2), (b1, b2)) = (halves(one, scale), halves(two, scale));
        let make = || {
            let w = Window::new(WS_OVERLAPPEDWINDOW, Rect::new(one.left + 20, one.top + 20, one.left + 420, one.top + 260));
            unsafe { SetWindowPos(w.0, HWND_NOTOPMOST, 0, 0, 0, 0, SWP_NOMOVE | SWP_NOSIZE) };
            w
        };
        let fit = |w: &Window, want: Rect| if real { carry(w, want) } else { w.put(want) };
        let a = make();
        fit(&a, a1);
        let b = make();
        fit(&b, b2);
        let free = Rect::new(one.left + 37, one.top + 61, one.left + 437, one.top + 301);
        let c = make();
        c.put(free);
        let folded = make();
        let hidden = folded.normal();
        unsafe { ShowWindow(folded.0, SW_MINIMIZE) };
        ms(400);
        let free = c.visible();
        let away = rescale(free, one, two);
        // 켜기 전이나 뒤나, 네 창 모두 준비한 자리에 있어야 한다.
        t.lands("맞바꾸기 준비: 모니터 1의 영역 1", &a, a1);
        t.lands("맞바꾸기 준비: 모니터 2의 영역 2", &b, b2);

        shoot("맞바꾸기_전");
        chord(&SWAP_MONITORS);
        t.lands("모니터 맞바꾸기: 1의 영역 1 창은 2의 영역 1로", &a, b1);
        t.lands("모니터 맞바꾸기: 2의 영역 2 창은 1의 영역 2로", &b, a2);
        t.lands("모니터 맞바꾸기: 영역 밖의 창도 같은 위치로", &c, away);
        shoot("맞바꾸기_뒤");
        let still = unsafe { IsIconic(folded.0) } != 0 && folded.normal() == hidden;
        t.check("최소화한 창은 그대로", still, format!("{:?}", folded.normal()));
        chord(&SWAP_MONITORS);
        t.lands("한 번 더 누르면 앞 창 제자리", &a, a1);
        t.lands("한 번 더 누르면 뒤 창 제자리", &b, b2);
        t.lands("한 번 더 누르면 영역 밖의 창도 제자리", &c, free);
        for _ in 0..4 {
            chord(&SWAP_MONITORS);
        }
        t.lands("빠르게 네 번 누르면 앞 창 제자리", &a, a1);
        t.lands("빠르게 네 번 누르면 뒤 창 제자리", &b, b2);
        t.lands("빠르게 네 번 누르면 영역 밖의 창도 제자리", &c, free);

        // 최대화한 창: 최대화한 채로 옮기고, 앞뒤 순서와 쓰던 창을 바꾸지 않는다.
        let border = |w: &Window, want: Rect| {
            let (r, v) = (w.rect(), w.visible());
            Rect::new(want.left + r.left - v.left, want.top + r.top - v.top, want.right + r.right - v.right, want.bottom + r.bottom - v.bottom)
        };
        let (there, back) = (border(&a, b1), border(&a, a1));
        unsafe {
            ShowWindow(a.0, SW_MAXIMIZE);
            ms(500);
            SetWindowPos(b.0, HWND_TOP, 0, 0, 0, 0, SWP_NOMOVE | SWP_NOSIZE);
            SetForegroundWindow(c.0);
        }
        ms(400);
        let all = [&a, &b, &c];
        let order = stacking(&all);
        let front = unsafe { GetForegroundWindow() };
        for (name, area, normal) in [("다른 모니터로", two, there), ("다시 원래 모니터로", one, back)] {
            chord(&SWAP_MONITORS);
            // Wine은 다른 프로그램 창의 최대화 전 자리를 알려 주지 않아 진짜 윈도우에서만 본다.
            let arrived = || a.zoomed() && (!real || a.normal().near(&normal, 2)) && (split || a.visible().near(&area, 12));
            let ok = wait_for(4000, arrived);
            t.check(&format!("최대화한 창을 최대화한 채 {name}"), ok, format!("최대화 {} {:?}, 풀면 {:?} (목표 {normal:?})", a.zoomed(), a.visible(), a.normal()));
            let ok = wait_for(2000, || stacking(&all) == order && unsafe { GetForegroundWindow() } == front);
            ms(300);
            let same = stacking(&all) == order && unsafe { GetForegroundWindow() } == front;
            t.check("최대화한 창을 옮겨도 앞뒤 순서와 쓰던 창은 그대로", ok && same, format!("{order:?} → {:?}, 맨 앞 {}", stacking(&all), describe(unsafe { GetForegroundWindow() })));
        }
        unsafe { ShowWindow(a.0, SW_RESTORE) };
        if !real {
            ms(300);
            a.put(a1);
        }
        t.lands("최대화를 풀면 영역으로 돌아옴", &a, a1);

        // 한 모니터 안에서 영역끼리
        c.put(Rect::new(two.left + 50, two.top + 50, two.left + 450, two.top + 290));
        unsafe { SetForegroundWindow(b.0) };
        ms(200);
        fit(&b, a2);
        t.lands("영역 맞바꾸기 준비", &b, a2);
        let elsewhere = c.visible();
        move_to(center(a1).0, center(a1).1);
        ms(300);
        chord(&SWAP_ZONES);
        t.lands("영역 맞바꾸기: 1의 창은 2로", &a, a2);
        t.lands("영역 맞바꾸기: 2의 창은 1로", &b, a1);
        t.check("다른 모니터의 창은 그대로", c.visible() == elsewhere, format!("{:?}", c.visible()));
        chord(&SWAP_ZONES);
        t.lands("영역 맞바꾸기: 한 번 더 누르면 제자리 (앞)", &a, a1);
        t.lands("영역 맞바꾸기: 한 번 더 누르면 제자리 (뒤)", &b, a2);

        if real {
            // 조절 막대로 바꾼 크기는 자리에 남고 창만 바뀐다.
            let j = joint::find(&[a1, a2], 64).pop().expect("맞닿은 두 창");
            let spot = center(j.strip);
            let to = if j.axis == Axis::Columns { (spot.0 + 50, spot.1) } else { (spot.0, spot.1 + 50) };
            let there = wait_for(3000, || on_handle(spot));
            press(spot);
            glide(spot, to);
            release();
            let (n1, n2) = (moved(j.axis, true, a1, 50), moved(j.axis, false, a2, 50));
            t.check("맞바꾸기 전에 막대가 있음", there, String::new());
            t.lands("크기를 조절한 두 창 (앞)", &a, n1);
            chord(&SWAP_ZONES);
            t.lands("조절한 크기는 자리에 남음 (앞)", &a, n2);
            t.lands("조절한 크기는 자리에 남음 (뒤)", &b, n1);
            t.check("바꾼 뒤에도 막대가 있음", wait_for(3000, || on_handle(to)), String::new());
            chord(&SWAP_MONITORS);
            t.lands("조절한 크기 그대로 다른 모니터로 (앞)", &a, rescale(n2, one, two));
            t.lands("조절한 크기 그대로 다른 모니터로 (뒤)", &b, rescale(n1, one, two));
        }
    }

    /// 이동 알림과 창 움직임을 흉내 내어 Shift로 끌어 놓은 것처럼 한다.
    fn pretend(w: &Window, want: Rect, shot: &str) {
        use windows_sys::Win32::UI::Accessibility::NotifyWinEvent;
        let (r, from, to) = (w.rect(), w.grip(), center(want));
        key(VK_SHIFT, true);
        move_to(from.0, from.1);
        unsafe { NotifyWinEvent(EVENT_SYSTEM_MOVESIZESTART, w.0, OBJID_WINDOW, 0) };
        for n in 1..=8 {
            let (dx, dy) = ((to.0 - from.0) * n / 8, (to.1 - from.1) * n / 8);
            move_to(from.0 + dx, from.1 + dy);
            let flags = SWP_NOSIZE | SWP_NOZORDER | SWP_NOACTIVATE | SWP_ASYNCWINDOWPOS;
            unsafe { SetWindowPos(w.0, null_mut(), r.left + dx, r.top + dy, 0, 0, flags) };
            // Wine은 실제 키보드와 맞춘다며 보낸 Shift를 지워서 계속 다시 누른다.
            key(VK_SHIFT, true);
        }
        ms(80);
        key(VK_SHIFT, true);
        shoot(shot);
        unsafe { NotifyWinEvent(EVENT_SYSTEM_MOVESIZEEND, w.0, OBJID_WINDOW, 0) };
        key(VK_SHIFT, false);
    }

    /// 마우스로 창을 끌 수 없는 환경(Wine)에서 이동 알림과 창 움직임을 흉내 내어 모니터 사이 이동을 확인한다.
    fn simulated(work: Rect, scale: f32) -> u32 {
        let mut t = Report { failed: 0 };
        let mut areas = vec![(work, scale)];
        areas.extend(other_monitors());
        println!("모니터별 작업 영역: {areas:?}");
        let app = App::start(&["--hidden"]);
        let w = Window::new(WS_OVERLAPPEDWINDOW, Rect::new(work.left + 200, work.top + 80, work.left + 700, work.top + 380));
        for round in 0..2 {
            for (i, &(area, s)) in areas.iter().enumerate() {
                let (first, second) = halves(area, s);
                for (k, want) in [first, second].into_iter().enumerate() {
                    pretend(&w, want, &format!("모니터{}_{}", i + 1, k + 1));
                    let before = t.failed;
                    t.lands(&format!("{}바퀴: 모니터 {}의 영역 {}", round + 1, i + 1, k + 1), &w, want);
                    if t.failed > before {
                        app.explain(&w, want);
                    }
                }
            }
        }
        let v = Window::new(WS_OVERLAPPEDWINDOW, Rect::new(work.left + 200, work.top + 80, work.left + 700, work.top + 380));
        for (i, &(area, s)) in areas.iter().enumerate() {
            let (first, second) = halves(area, s);
            for (w, want) in [(&w, first), (&v, second)] {
                pretend(w, want, "막대준비");
                t.lands(&format!("모니터 {}에 두 창 맞추기", i + 1), w, want);
            }
            resize_pair(&mut t, &app, &format!("모니터 {}", i + 1), (&w, first), (&v, second));
        }
        drop(app);
        t.failed
    }

    pub fn main() {
        unsafe { SetProcessDpiAwarenessContext(DPI_AWARENESS_CONTEXT_PER_MONITOR_AWARE_V2) };
        let mut t = Report { failed: 0 };
        let work = work_area();
        let scale = unsafe { GetDpiForSystem() } as f32 / 96.0;
        println!("작업 영역 {work:?}, 배율 {scale}, 모니터 {}대", unsafe { GetSystemMetrics(SM_CMONITORS) });

        if std::env::var("ZONES_SIMULATE").is_ok_and(|v| v == "swap") {
            let other = other_monitors().first().expect("모니터 두 대").0;
            let areas = if other.left < work.left { [other, work] } else { [work, other] };
            let app = App::start(&["--hidden"]);
            swaps(&mut t, areas, scale, false, false);
            app.history(t.failed);
            drop(app);
            std::process::exit((t.failed != 0) as i32);
        }
        if std::env::var("ZONES_SIMULATE").is_ok_and(|v| v == "settings") {
            troubles(&mut t);
            let app = App::start(&[]);
            wait_for(3000, || !editor_window().is_null());
            ms(500);
            settings_page(&mut t, &app, scale);
            drop(app);
            println!("\n실패 {}건", t.failed);
            std::process::exit((t.failed != 0) as i32);
        }
        if std::env::var_os("ZONES_SIMULATE").is_some() {
            std::process::exit((simulated(work, scale) != 0) as i32);
        }

        // 화면을 반으로 나눈 기본 배치에서 기대하는 자리
        let mid = work.left + (work.width() + 1) / 2;
        let (left, right) = halves(work, scale);
        let in_left = (work.left + work.width() / 4, work.top + work.height() / 2);
        let in_right = (work.left + work.width() * 3 / 4, work.top + work.height() / 2);
        let home = Rect::new(work.left + 200, work.top + 80, work.left + 700, work.top + 380);

        {
            let w = Window::new(WS_OVERLAPPEDWINDOW, home);
            // 시작 메뉴처럼 잠깐 떠 있는 창은 Esc로 닫고 다시 본다.
            let mut ok = reachable(&w);
            for _ in 0..5 {
                if ok {
                    break;
                }
                key(VK_ESCAPE, true);
                key(VK_ESCAPE, false);
                ms(1000);
                unsafe { SetForegroundWindow(w.0) };
                ok = reachable(&w);
            }
            if !ok {
                println!("[실패] 시험 환경: 다른 창이 시험 창을 덮고 있어 마우스가 닿지 않음");
                std::process::exit(2);
            }
        }

        // 막 켠 직후의 첫 끌기는 화면 표시가 늦을 수 있다. 그때도 놓은 자리로 가야 한다.
        let mut missed = 0;
        for i in 0..6 {
            let app = App::start(&["--hidden"]);
            let w = Window::new(WS_OVERLAPPEDWINDOW, home);
            let (to, want) = if i % 2 == 0 { (in_right, right) } else { (in_left, left) };
            let from = w.grip();
            key(VK_SHIFT, true);
            press(from);
            for k in 1..=5 {
                move_to(from.0 + (to.0 - from.0) * k / 5, from.1 + (to.1 - from.1) * k / 5);
                ms(8);
            }
            release();
            key(VK_SHIFT, false);
            if !wait_for(1500, || w.visible().near(&want, 2)) {
                missed += 1;
                app.explain(&w, want);
            }
            drop(app);
        }
        t.check("켠 직후 첫 끌기 6번", missed == 0, format!("빗나감 {missed}번"));

        let app = App::start(&["--hidden"]);

        {
            let w = Window::new(WS_OVERLAPPEDWINDOW, home);
            let spot = || unsafe {
                let dc = GetDC(null_mut());
                let color = GetPixel(dc, right.left + 30, right.bottom - 30);
                ReleaseDC(null_mut(), dc);
                color
            };
            let before = spot();
            key(VK_SHIFT, true);
            press(w.grip());
            glide(w.grip(), in_right);
            shoot("끄는중");
            let during = spot();
            t.check("끄는 동안 영역이 화면에 보임", before != during, format!("{before:06x} → {during:06x}"));
            release();
            key(VK_SHIFT, false);
            t.lands("Shift 누르고 끌기: 오른쪽 영역", &w, right);

            press(w.grip());
            glide(w.grip(), (in_left.0, in_left.1 - 60));
            key(VK_SHIFT, true);
            ms(60);
            release();
            key(VK_SHIFT, false);
            t.lands("끌다가 Shift 누르기: 왼쪽 영역", &w, left);

            let size = (w.rect().width(), w.rect().height());
            press(w.grip());
            glide(w.grip(), in_right);
            release();
            ms(500);
            let r = w.rect();
            let free = (r.width(), r.height()) == size && !w.visible().near(&right, 2);
            t.check("Shift 없이 끌면 그대로", free, format!("{r:?}"));
        }
        {
            let w = Window::new(WS_OVERLAPPEDWINDOW, home);
            key(VK_SHIFT, true);
            press(w.grip());
            glide(w.grip(), (mid, in_left.1));
            shoot("두영역합치기");
            release();
            key(VK_SHIFT, false);
            t.lands("경계에 놓기: 두 영역 합치기", &w, left.union(&right));
        }
        {
            let w = Window::new(WS_OVERLAPPEDWINDOW, home);
            let v = w.visible();
            let edge = (v.right - 1, (v.top + v.bottom) / 2);
            key(VK_SHIFT, true);
            press(edge);
            glide(edge, (edge.0 + 150, edge.1));
            release();
            key(VK_SHIFT, false);
            ms(500);
            let n = w.visible();
            let ok = n.left == v.left && n.top == v.top && n.right > v.right + 50 && n.bottom == v.bottom;
            t.check("테두리로 크기만 바꿀 때는 끼어들지 않음", ok, format!("{v:?} → {n:?}"));
        }
        {
            let w = Window::new(WS_OVERLAPPEDWINDOW, home);
            let before = w.rect();
            key(VK_SHIFT, true);
            press(w.grip());
            glide(w.grip(), in_right);
            key(VK_ESCAPE, true);
            key(VK_ESCAPE, false);
            ms(150);
            release();
            key(VK_SHIFT, false);
            ms(500);
            t.check("Esc로 취소하면 제자리", w.rect() == before, format!("{before:?} → {:?}", w.rect()));
        }
        {
            let w = Window::new(WS_OVERLAPPEDWINDOW, home);
            unsafe { ShowWindowAsync(w.0, SW_MAXIMIZE) };
            ms(600);
            let grip = (work.left + work.width() / 3, work.top + 12);
            key(VK_SHIFT, true);
            press(grip);
            glide(grip, in_left);
            release();
            key(VK_SHIFT, false);
            t.lands("최대화된 창을 끌어내려 놓기", &w, left);
        }
        {
            let w = Window::new(WS_OVERLAPPED | WS_CAPTION | WS_SYSMENU, home);
            let (vw, vh) = (w.visible().width(), w.visible().height());
            key(VK_SHIFT, true);
            press(w.grip());
            glide(w.grip(), in_right);
            release();
            key(VK_SHIFT, false);
            let x = right.left + (right.width() - vw) / 2;
            let y = right.top + (right.height() - vh) / 2;
            t.lands("크기가 고정된 창은 가운데로", &w, Rect::new(x, y, x + vw, y + vh));
        }
        {
            let w = Window::new(WS_OVERLAPPEDWINDOW, home);
            key(VK_SHIFT, true);
            press(w.grip());
            glide(w.grip(), in_left);
            STUBBORN.store(2, SeqCst);
            release();
            key(VK_SHIFT, false);
            ms(600);
            STUBBORN.store(0, SeqCst);
            t.lands("앱이 크기를 되돌려도 다시 맞춤", &w, left);

            // 모니터 구성이 바뀌었다가 돌아와도 맞춰 둔 창이 영역을 따라간다.
            let full = unsafe { (GetSystemMetrics(SM_CXSCREEN), GetSystemMetrics(SM_CYSCREEN)) };
            let sizes = [(1280, 720), (1280, 800), (800, 600), (1920, 1080)];
            let changed = sizes.into_iter().find(|&(x, y)| (x as i32, y as i32) != full && set_resolution(Some((x, y))));
            if let Some(size) = changed {
                ms(800);
                let now = work_area();
                t.lands_within(4000, &format!("해상도를 {size:?}로 바꾸면 따라 맞춤"), &w, halves(now, scale).0);
                set_resolution(None);
                ms(800);
                t.lands_within(4000, "해상도를 되돌리면 제자리로", &w, left);
            } else {
                println!("[건너뜀] 해상도를 바꿀 수 없는 환경");
            }
        }
        let others = other_monitors();
        if others.is_empty() {
            println!("[건너뜀] 모니터가 한 대뿐이라 모니터 사이 이동은 시험하지 않음");
        }
        for (i, (area, s)) in others.into_iter().enumerate() {
            let w = Window::new(WS_OVERLAPPEDWINDOW, home);
            let (first, second) = halves(area, s);
            for (name, want) in [("첫", first), ("둘째", second), ("첫", first)] {
                key(VK_SHIFT, true);
                press(w.grip());
                glide(w.grip(), center(want));
                release();
                key(VK_SHIFT, false);
                t.lands(&format!("다른 모니터 {} (배율 {s})의 {name} 영역", i + 2), &w, want);
            }
            key(VK_SHIFT, true);
            press(w.grip());
            glide(w.grip(), in_right);
            release();
            key(VK_SHIFT, false);
            t.lands("다시 주 모니터로", &w, right);
        }
        {
            // 여러 번 빠르게 옮겨도 매번 맞는지
            let w = Window::new(WS_OVERLAPPEDWINDOW, home);
            let mut missed = 0;
            for i in 0..40 {
                let (to, want) = if i % 2 == 0 { (in_right, right) } else { (in_left, left) };
                key(VK_SHIFT, true);
                press(w.grip());
                let from = w.grip();
                for k in 1..=4 {
                    move_to(from.0 + (to.0 - from.0) * k / 4, from.1 + (to.1 - from.1) * k / 4);
                    ms(8);
                }
                release();
                key(VK_SHIFT, false);
                if !wait_for(1500, || w.visible().near(&want, 2)) {
                    missed += 1;
                    app.explain(&w, want);
                }
            }
            t.check("빠르게 40번 연속 옮기기", missed == 0, format!("빗나감 {missed}번"));
        }

        {
            let a = Window::new(WS_OVERLAPPEDWINDOW, home);
            carry(&a, left);
            // 같은 자리에 겹쳐 띄우면 뒤 창을 잡을 수 없으므로 옮긴 다음에 만든다.
            let b = Window::new(WS_OVERLAPPEDWINDOW, home);
            carry(&b, right);
            resize_pair(&mut t, &app, "좌우", (&a, left), (&b, right));

            // 앱이 허용하는 최소 크기에서 멈추고, 두 창은 겹치지도 벌어지지도 않는다.
            let spot = center(Rect { left: left.right, right: right.left, ..left });
            let gap = right.left - left.right;
            wait_for(2000, || on_handle(spot));
            press(spot);
            glide(spot, (work.left + 5, spot.1));
            release();
            ms(700);
            let (va, vb) = (a.visible(), b.visible());
            let ok = va.width() >= 130 && va.width() < 400 && (vb.left - va.right - gap).abs() <= 2 && vb.right == right.right;
            t.check("끝까지 끌면 최소 크기에서 멈춤", ok, format!("{va:?} {vb:?}"));

            let spot = (va.right + gap / 2, spot.1);
            wait_for(2000, || on_handle(spot));
            press(spot);
            let goal = left.right + 150;
            glide(spot, (spot.0 + goal - va.right, spot.1));
            release();
            let (na, nb) = (Rect { right: goal, ..left }, Rect { left: goal + gap, ..right });
            t.lands("최소 크기에서 다시 넓히기", &a, na);
            t.lands("함께 줄어든 옆 창", &b, nb);
            let spot = (goal + gap / 2, spot.1);

            // 다음에 Shift로 놓는 창은 원래 크기의 영역으로 간다.
            {
                let c = Window::new(WS_OVERLAPPEDWINDOW, home);
                carry(&c, right);
                t.lands("조절한 뒤 새로 놓은 창은 원래 영역 크기", &c, right);
            }

            // 막대 자리를 덮은 다른 창의 클릭을 가로채면 안 된다.
            {
                let cover = Window::new(WS_OVERLAPPEDWINDOW, Rect::new(spot.0 - 250, spot.1 - 150, spot.0 + 250, spot.1 + 150));
                ms(400);
                let under = unsafe { GetAncestor(WindowFromPoint(POINT { x: spot.0, y: spot.1 }), GA_ROOT) };
                t.check("위를 덮은 창은 막대보다 앞", under == cover.0, describe(under));
            }
            t.check("덮은 창을 닫으면 막대가 다시 닿음", wait_for(2500, || on_handle(spot)), String::new());

            unsafe { ShowWindowAsync(b.0, SW_MINIMIZE) };
            t.check("한 창을 최소화하면 막대도 치움", wait_for(2500, || !on_handle(spot)), String::new());
            unsafe { ShowWindowAsync(b.0, SW_RESTORE) };
            t.check("창을 다시 열면 막대도 돌아옴", wait_for(3000, || on_handle(spot)), String::new());
            unsafe { ShowWindowAsync(b.0, SW_MAXIMIZE) };
            ms(800);
            move_to(spot.0, spot.1);
            t.check("최대화한 창 위에는 막대가 없음", wait_for(2000, || !on_handle(spot)), String::new());
            unsafe { ShowWindowAsync(b.0, SW_RESTORE) };
            t.check("최대화를 풀면 막대도 돌아옴", wait_for(4000, || on_handle(spot)), String::new());

            // 화면 크기가 바뀌었다 돌아와도 조절한 비율을 지킨다.
            let full = unsafe { (GetSystemMetrics(SM_CXSCREEN), GetSystemMetrics(SM_CYSCREEN)) };
            let sizes = [(1280, 720), (1280, 800), (1920, 1080)];
            if sizes.into_iter().any(|(x, y)| (x as i32, y as i32) != full && set_resolution(Some((x, y)))) {
                ms(800);
                let now = work_area();
                t.lands_within(4000, "해상도를 바꿔도 조절한 비율 유지", &a, rescale(na, work, now));
                set_resolution(None);
                ms(800);
                t.lands_within(4000, "해상도를 되돌리면 앞 창 제자리", &a, na);
                t.lands_within(4000, "해상도를 되돌리면 뒤 창 제자리", &b, nb);
            }

            t.check("쉬기 전 막대가 있음", wait_for(2500, || on_handle(spot)), String::new());
            move_to(work.left + 60, work.top + 200);
            ms(500);
            let cpu = app.idle_cpu(4000);
            t.check("막대가 있어도 쉬는 동안 CPU를 쓰지 않음", cpu < 1.0, format!("4초 동안 {cpu:.3}ms"));

            // 맞춰 둔 창 위에서 마우스를 계속 움직여도 부담이 없어야 한다.
            let before = app.cpu();
            let start = Instant::now();
            let mut i = 0;
            while start.elapsed() < Duration::from_secs(3) {
                i += 1;
                move_to(left.left + 60 + i % 300, left.top + 100 + i % 200);
                ms(4);
            }
            let cpu = (app.cpu() - before) / start.elapsed().as_millis() as f64 * 100.0;
            t.check("창 위에서 마우스를 움직여도 가벼움", cpu < 1.0, format!("{i}번 움직이는 동안 CPU {cpu:.3}%"));

            // 단축키 등으로 창이 옮겨지면 막대가 사라진다.
            unsafe { SetWindowPos(b.0, null_mut(), home.left, home.top, 0, 0, SWP_NOSIZE | SWP_NOZORDER | SWP_NOACTIVATE) };
            ms(200);
            move_to(spot.0, spot.1);
            t.check("창이 옮겨졌으면 막대가 비켜 줌", wait_for(1000, || !on_handle(spot)), String::new());
        }

        let cpu = app.idle_cpu(5000);
        t.check("쉬는 동안 CPU를 쓰지 않음", cpu < 1.0, format!("5초 동안 {cpu:.3}ms"));
        let m = app.memory();
        println!("메모리: 작업 집합 {}KB, 전용 {}KB (편집 창을 열기 전)", m.0, m.1);
        drop(app);

        // 간격을 0으로 두면 틈이 없다. 그래도 경계를 잡아 끌 수 있어야 한다.
        {
            let app = App::start_with(r#"{"gap":0}"#);
            let (left, right) = halves_with(work, 0);
            let a = Window::new(WS_OVERLAPPEDWINDOW, home);
            carry(&a, left);
            let b = Window::new(WS_OVERLAPPEDWINDOW, home);
            carry(&b, right);
            resize_pair(&mut t, &app, "간격 0", (&a, left), (&b, right));
        }

        // 단축키로 맞바꾸기. 모니터가 한 대면 화면을 둘로 나눠 두 대인 것처럼 한다.
        {
            let other = other_monitors().first().map(|o| o.0);
            let areas = match other {
                Some(o) if o.left < work.left => [o, work],
                Some(o) => [work, o],
                None => {
                    let middle = unsafe { GetSystemMetrics(SM_CXSCREEN) } / 2;
                    std::env::set_var("WINDOW_ZONES_SPLIT", "1");
                    [Rect { right: middle, ..work }, Rect { left: middle, ..work }]
                }
            };
            let app = App::start(&["--hidden"]);
            let before = t.failed;
            swaps(&mut t, areas, scale, true, other.is_none());
            app.history(t.failed - before);
            drop(app);
            std::env::remove_var("WINDOW_ZONES_SPLIT");
        }

        drag_keys(&mut t, home, (left, right));
        troubles(&mut t);

        // 편집 창: 눌러 보고 결과가 저장되는지 확인한다.
        let app = App::start(&[]);
        let find = editor_window;
        t.check("그냥 실행하면 편집 창이 열림", wait_for(3000, || !find().is_null()), String::new());
        let editor = find();
        unsafe { SetForegroundWindow(editor) };
        ms(500);
        shoot("편집창");
        // 둥근 단추의 모서리 바깥은 배경이어야 한다.
        let corner = unsafe {
            let dc = GetDC(editor);
            let at = |x: f32, y: f32| GetPixel(dc, (x * scale) as i32, (y * scale) as i32);
            let pair = (at(24.0, 20.0), at(10.0, 10.0));
            ReleaseDC(editor, dc);
            pair
        };
        t.check("단추 모서리가 매끈함", corner.0 == corner.1, format!("{:06x} {:06x}", corner.0, corner.1));
        let click = |x: i32, y: i32| click_at(scale, x, y);
        let saved = || std::fs::read_to_string(app.data.join("설정.json")).unwrap_or_default();
        let zones = |s: &str| s.matches("\"zone\"").count();
        click(182, 140); // 3등분
        t.check("준비된 배치 고르기", wait_for(2000, || zones(&saved()) == 3), saved().len().to_string());
        click(470, 496); // 위아래로 나누기
        t.check("영역 나누기", wait_for(2000, || zones(&saved()) == 4), saved().len().to_string());
        click(610, 496); // 지우기
        t.check("영역 지우기", wait_for(2000, || zones(&saved()) == 3), saved().len().to_string());
        click(720, 496); // 되돌리기
        t.check("되돌리기", wait_for(2000, || zones(&saved()) == 4), saved().len().to_string());
        click(210, 496); // 간격 +
        t.check("간격 늘리기", wait_for(2000, || saved().contains("\"gap\": 10")), String::new());
        shoot("편집창_수정후");

        // 화면 색
        let config = || serde_json::from_str::<Config>(&saved()).unwrap_or_default();
        let back = || unsafe {
            let dc = GetDC(editor);
            let color = GetPixel(dc, (10.0 * scale) as i32, (10.0 * scale) as i32);
            ReleaseDC(editor, dc);
            color
        };
        let auto = back();
        click(808, 38);
        for (x, mode, color) in [(302, ThemeMode::Light, 0xf5f5f5), (380, ThemeMode::Dark, 0x1f1f1f), (224, ThemeMode::System, auto)] {
            click(x, 212);
            let ok = wait_for(2000, || config().theme == mode && back() == color);
            shoot(&format!("편집창_{mode:?}"));
            t.check(&format!("화면 색 {mode:?}"), ok, format!("{:06x}", back()));
        }
        click(100, 38);
        settings_page(&mut t, &app, scale);

        // 최대화
        let client = || unsafe {
            let mut r = RECT::default();
            GetClientRect(editor, &mut r);
            ((r.right as f32 / scale) as i32, (r.bottom as f32 / scale) as i32)
        };
        let normal = client();
        let double_click = || {
            for _ in 0..2 {
                let mut p = POINT { x: client().0 / 2, y: 0 };
                unsafe { ClientToScreen(editor, &mut p) };
                press((p.x, p.y - 14));
                release();
            }
        };
        double_click();
        let big = wait_for(3000, || unsafe { IsZoomed(editor) } != 0);
        ms(500);
        let size = client();
        t.check("제목을 두 번 눌러 최대화", big && size.0 > normal.0, format!("{normal:?} → {size:?}"));
        shoot("편집창_최대화");
        // 넓어진 창에서도 설정과 라이트 단추를 제자리에서 누를 수 있는지
        click(size.0 - 24 - 48, 38);
        let column = ((size.0 - 64) / 2).min(520);
        let light = (size.0 - column * 2 - 16) / 2 + column - 16 - 78 - 36;
        click(light, 212);
        t.check("최대화한 창에서 단추 누르기", wait_for(2000, || back() == 0xf5f5f5), format!("{:06x}", back()));
        shoot("편집창_최대화_라이트");
        click(light - 78, 212);
        click(100, 38);
        double_click();
        let again = wait_for(3000, || client() == normal);
        t.check("다시 두 번 눌러 원래 크기로", again, format!("{:?}", client()));
        unsafe { SetWindowPos(editor, null_mut(), 0, 0, 300, 200, SWP_NOMOVE | SWP_NOZORDER) };
        ms(300);
        t.check("너무 작게 줄어들지 않음", client() == normal, format!("{:?}", client()));

        // 내 배치
        let names = || config().mine.into_iter().map(|m| m.name).collect::<Vec<_>>();
        let now = || config().monitors[0].layout.clone();
        let custom = now();
        click(820, 496);
        ms(200);
        shoot("편집창_이름");
        tap(VK_RETURN);
        t.check("이름을 그대로 두고 저장", wait_for(2000, || names() == ["내 배치 1"]), format!("{:?}", names()));
        click(820, 496);
        type_text("업무용");
        tap(VK_RETURN);
        t.check("이름을 적어 저장", wait_for(2000, || names() == ["내 배치 1", "업무용"]), format!("{:?}", names()));
        shoot("편집창_내배치");
        click(820, 496);
        type_text("취소할 이름");
        tap(VK_ESCAPE);
        ms(300);
        t.check("Esc를 누르면 저장하지 않고 창도 그대로", names().len() == 2 && find() == editor, format!("{:?}", names()));
        click(74, 79);
        click(74, 140); // 준비된 배치: 반반
        t.check("준비된 배치로 바꾸기", wait_for(2000, || now().count() == 2), now().count().to_string());
        click(182, 79);
        click(74, 160); // 내 배치 1
        t.check("내 배치를 눌러 되살리기", wait_for(2000, || now() == custom), now().count().to_string());
        click(218, 114); // 업무용 지우기
        t.check("내 배치 지우기", wait_for(2000, || names() == ["내 배치 1"]), format!("{:?}", names()));
        click(720, 496);
        t.check("지운 배치 되돌리기", wait_for(2000, || names().len() == 2), format!("{:?}", names()));

        // 단축키 정하기
        click(808, 38);
        let hotkeys = || Swap::ALL.map(|s| config().hotkey(s).map_or("없음".into(), |h| h.label()));
        let logged = || std::fs::read_to_string(app.data.join("기록.txt")).unwrap_or_default().contains("단축키를 등록하지 못함");
        t.check("처음 단축키", hotkeys() == ["Ctrl+Alt+X", "Ctrl+Alt+Shift+X"] && !logged(), format!("{:?}", hotkeys()));
        click(755, 212);
        key(VK_CONTROL, true);
        key(VK_SHIFT, true);
        shoot("편집창_단축키");
        tap(VK_F8);
        key(VK_SHIFT, false);
        key(VK_CONTROL, false);
        t.check("영역 단축키 바꾸기", wait_for(2000, || hotkeys()[1] == "Ctrl+Shift+F8"), format!("{:?}", hotkeys()));
        shoot("편집창_단축키_정한뒤");
        click(755, 172);
        chord(&[VK_CONTROL, VK_C]);
        ms(200);
        t.check("늘 쓰는 키는 받지 않음", hotkeys()[0] == "Ctrl+Alt+X", format!("{:?}", hotkeys()));
        chord(&[VK_MENU, VK_SHIFT, VK_K]);
        t.check("이어서 모니터 단축키 바꾸기", wait_for(2000, || hotkeys()[0] == "Alt+Shift+K"), format!("{:?}", hotkeys()));
        click(755, 172);
        tap(VK_ESCAPE);
        ms(200);
        t.check("Esc를 누르면 단축키도 창도 그대로", hotkeys()[0] == "Alt+Shift+K" && find() == editor, format!("{:?}", hotkeys()));
        click(755, 172);
        tap(VK_BACK);
        t.check("Backspace로 단축키 없애기", wait_for(2000, || hotkeys()[0] == "없음"), format!("{:?}", hotkeys()));
        click(755, 172);
        chord(&[VK_CONTROL, VK_SHIFT, VK_F8]);
        t.check("같은 키를 고르면 다른 쪽은 비움", wait_for(2000, || hotkeys() == ["Ctrl+Shift+F8", "없음"]), format!("{:?}", hotkeys()));
        t.check("여기까지 등록에 실패한 단축키는 없음", !logged(), String::new());
        unsafe { RegisterHotKey(null_mut(), 1, MOD_CONTROL | MOD_ALT, VK_J as u32) };
        click(755, 212);
        // 다른 프로그램이 등록한 키는 편집 창에 오지 않으므로 고르지 못하고 그대로 남는다.
        chord(&[VK_CONTROL, VK_MENU, VK_J]);
        ms(200);
        t.check("다른 프로그램이 쓰는 키는 정해지지 않음", hotkeys()[1] == "없음", format!("{:?}", hotkeys()));
        shoot("편집창_단축키_겹침");
        unsafe { UnregisterHotKey(null_mut(), 1) };
        chord(&[VK_CONTROL, VK_MENU, VK_J]);
        t.check("그 프로그램이 놓아주면 정할 수 있음", wait_for(2000, || hotkeys()[1] == "Ctrl+Alt+J"), format!("{:?}", hotkeys()));

        // 내보내기와 불러오기
        click(100, 38);
        let file = app.data.join("내보낸 설정.json");
        let before = config();
        click(728, 552);
        let ok = answer_file_dialog(&app, &file) && wait_for(3000, || file.exists());
        t.check("설정 내보내기", ok, file.display().to_string());
        click(210, 496);
        click(218, 114);
        let changed = wait_for(2000, || config().gap == before.gap + 2 && names().len() == 1);
        click(816, 552);
        let ok = answer_file_dialog(&app, &file) && wait_for(3000, || config() == before);
        t.check("설정 불러오기", changed && ok, format!("간격 {} {:?}", config().gap, names()));
        shoot("편집창_불러온뒤");
        let again = Command::new(std::env::var("ZONES_EXE").unwrap_or(env!("CARGO_BIN_EXE_window-zones").into()))
            .env("WINDOW_ZONES_DATA", &app.data)
            .spawn()
            .unwrap()
            .wait();
        t.check("두 번 실행해도 하나만 남음", again.is_ok_and(|s| s.success()) && find() == editor, String::new());
        key(VK_ESCAPE, true);
        key(VK_ESCAPE, false);
        t.check("Esc로 편집 창 닫기", wait_for(1500, || find().is_null()), String::new());
        ms(500);
        let m = app.memory();
        println!("메모리: 작업 집합 {}KB, 전용 {}KB (편집 창을 닫은 뒤)", m.0, m.1);

        // 방금 만든 배치(세 칸, 한 칸은 위아래로 나눔)를 창 네 개로 채우고 모든 경계를 끌어 본다.
        let config: Config = serde_json::from_str(&saved()).unwrap();
        let mut now = config.monitors[0].layout.zones(work, (config.gap as f32 * scale).round() as i32);
        let all: Vec<Window> = now
            .iter()
            .map(|&want| {
                let w = Window::new(WS_OVERLAPPEDWINDOW, home);
                carry(&w, want);
                w
            })
            .collect();
        let mut axes = Vec::new();
        for i in 0..joint::find(&now, 64).len() {
            let j = joint::find(&now, 64).remove(i);
            // 여러 창이 만나는 모서리를 피해 잡는다.
            let r = now[j.before[0]];
            let (spot, to) = match j.axis {
                Axis::Columns => ((center(j.strip).0, r.top + 60), (center(j.strip).0 + 40, r.top + 60)),
                Axis::Rows => ((r.left + 60, center(j.strip).1), (r.left + 60, center(j.strip).1 + 40)),
            };
            let there = wait_for(3000, || on_handle(spot));
            press(spot);
            glide(spot, to);
            release();
            j.before.iter().for_each(|&k| now[k] = moved(j.axis, true, now[k], 40));
            j.after.iter().for_each(|&k| now[k] = moved(j.axis, false, now[k], 40));
            let fit = || all.iter().zip(&now).all(|(w, r)| w.visible().near(r, 2));
            let ok = there && wait_for(2500, fit);
            shoot(&format!("네칸_{i}"));
            let real: Vec<Rect> = all.iter().map(|w| w.visible()).collect();
            t.check(&format!("네 칸의 {:?} 경계 {}: 맞닿은 창만 함께", j.axis, i + 1), ok, format!("목표 {now:?} 실제 {real:?}"));
            axes.push(j.axis);
        }
        t.check("좌우·위아래 경계를 모두 시험함", axes.contains(&Axis::Columns) && axes.contains(&Axis::Rows), format!("{axes:?}"));
        // 편집 창에서 정한 단축키로 네 칸을 한 바퀴 돌린다.
        let start: Vec<Rect> = all.iter().map(|w| w.visible()).collect();
        move_to(center(work).0, center(work).1);
        for step in 1..=all.len() {
            chord(&[VK_CONTROL, VK_MENU, VK_J]);
            let want = |i: usize| start[(i + step) % start.len()];
            let ok = wait_for(2500, || all.iter().enumerate().all(|(i, w)| w.visible().near(&want(i), 2)));
            let real: Vec<Rect> = all.iter().map(|w| w.visible()).collect();
            t.check(&format!("새 단축키로 네 칸 돌리기 {step}번"), ok, format!("{real:?}"));
        }
        drop(all);
        drop(app);

        println!("\n실패 {}건", t.failed);
        std::process::exit(if t.failed == 0 { 0 } else { 1 });
    }
}
