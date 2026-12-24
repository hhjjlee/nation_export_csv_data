//! 프로그램 전체 상태와 메시지 처리.
use super::handles::{away, in_place, Edge, Handles, Member};
use super::monitors::{self, Monitor};
use super::overlay::Overlay;
use super::place::{fits, Placer};
use super::session::{Session, Start};
use super::startup::{self, ARG_HIDDEN, ARG_TAKEOVER};
use super::tray::{self, Command};
use super::util::{data_dir, log, module, trace, wide, APP_NAME};
use super::{editor, monitors::keys, theme};
use crate::core::config::{Config, MAX_GAP};
use crate::core::geometry::Rect;
use crate::core::joint::{self, rescale};
use crate::core::layout::rect_of;
use std::cell::{Cell, RefCell};
use std::collections::HashMap;
use std::path::PathBuf;
use std::ptr::{null, null_mut};
use std::sync::atomic::{AtomicBool, Ordering::Relaxed};
use std::sync::OnceLock;
use std::time::Instant;
use windows_sys::Win32::Foundation::*;
use windows_sys::Win32::System::LibraryLoader::{GetModuleHandleW, GetProcAddress};
use windows_sys::Win32::System::Threading::{CreateMutexW, ReleaseMutex, WaitForSingleObject};
use windows_sys::Win32::UI::Accessibility::{SetWinEventHook, UnhookWinEvent, HWINEVENTHOOK};
use windows_sys::Win32::UI::Input::KeyboardAndMouse::{RegisterHotKey, UnregisterHotKey, MOD_SHIFT, VK_ESCAPE};
use windows_sys::Win32::UI::WindowsAndMessaging::*;

pub const TRAY_ID: u32 = 1;
pub const MSG_TRAY: u32 = WM_APP + 1;
const MSG_MOVE_START: u32 = WM_APP + 2;
const MSG_MOVE_END: u32 = WM_APP + 3;
const MSG_STACK: u32 = WM_APP + 4;

const TIMER_DRAG: usize = 1;
const TIMER_PLACE: usize = 2;
const TIMER_DISPLAY: usize = 3;
const TIMER_TRAY: usize = 4;
const TIMER_HANDLES: usize = 5;
const TIMER_RESIZE: usize = 6;
/// Shift를 누르고 있어도 Esc가 듣도록 두 가지를 등록한다.
const HOTKEYS: [(i32, u32); 2] = [(1, 0), (2, MOD_SHIFT)];

/// 맞춰 둔 창이 둘 이상일 때만 창 전환 알림에 반응한다.
static PAIRED: AtomicBool = AtomicBool::new(false);

thread_local! {
    /// 알림을 받은 순간의 모습. 처리가 밀려도 이것을 기준으로 삼는다.
    static STARTED: Cell<Option<Start>> = const { Cell::new(None) };
}

const CLASS: &str = "WindowZones.Main";

/// 영역에 맞춰 둔 창. 모니터가 꺼졌다 켜지면 이 정보로 되돌린다.
struct Tracked {
    process: u32,
    monitor: String,
    zones: Vec<usize>,
    target: Rect,
    /// 조절 막대로 바꾼 크기와 그때의 작업 영역. 저장된 배치와 달라도 화면이 바뀌면 같은 비율로 되돌린다.
    custom: Option<(Rect, Rect)>,
}

struct App {
    hwnd: HWND,
    config: Config,
    path: PathBuf,
    monitors: Vec<Monitor>,
    overlay: Overlay,
    session: Option<Session>,
    placer: Placer,
    handles: Handles,
    watch: Watch,
    tracked: HashMap<isize, Tracked>,
    paused: bool,
    warned_admin: bool,
}

thread_local! {
    static APP: RefCell<Option<App>> = const { RefCell::new(None) };
}

fn with<R>(f: impl FnOnce(&mut App) -> R) -> Option<R> {
    APP.with(|a| match a.try_borrow_mut() {
        Ok(mut a) => a.as_mut().map(f),
        Err(_) => {
            log("상태가 사용 중이라 메시지를 건너뜀");
            None
        }
    })
}

fn process_of(hwnd: HWND) -> u32 {
    let mut pid = 0;
    // SAFETY: 잘못된 창이면 0으로 남는다.
    unsafe { GetWindowThreadProcessId(hwnd, &mut pid) };
    pid
}

/// Win+방향키 등 윈도우 기능으로 붙여 둔 창인지. 오래된 윈도우에는 없는 함수라 있을 때만 쓴다.
fn arranged(hwnd: HWND) -> bool {
    static FUNCTION: OnceLock<Option<unsafe extern "system" fn(HWND) -> i32>> = OnceLock::new();
    let f = FUNCTION.get_or_init(|| {
        // SAFETY: user32는 항상 올라와 있고, 함수 모양은 공개 문서와 같다.
        unsafe {
            let address = GetProcAddress(GetModuleHandleW(wide("user32.dll").as_ptr()), c"IsWindowArranged".as_ptr() as _);
            address.map(|a| std::mem::transmute::<unsafe extern "system" fn() -> isize, _>(a))
        }
    });
    // SAFETY: 잘못된 창이면 0.
    f.is_some_and(|f| unsafe { f(hwnd) } != 0)
}

/// 맞춰 둔 창이 움직이거나 최대화되는 것을 알려 달라고 한 창 스레드들.
/// 시스템 전체가 아니라 그 창들의 스레드만 지켜봐서 다른 앱을 쓰는 동안에는 할 일이 없다.
#[derive(Default)]
struct Watch(HashMap<(u32, u32), HWINEVENTHOOK>);

impl Watch {
    fn set(&mut self, windows: Vec<HWND>) {
        let mut wanted: Vec<(u32, u32)> = windows.iter().map(|&h| thread_of(h)).filter(|t| t.1 != 0).collect();
        wanted.sort_unstable();
        wanted.dedup();
        self.0.retain(|t, hook| {
            let keep = wanted.contains(t);
            if !keep {
                // SAFETY: 이 스레드에서 등록한 알림이다.
                unsafe { UnhookWinEvent(*hook) };
            }
            keep
        });
        for t in wanted {
            self.0.entry(t).or_insert_with(|| listen(EVENT_OBJECT_LOCATIONCHANGE, EVENT_OBJECT_LOCATIONCHANGE, t));
        }
    }
}

/// 창을 만든 프로세스와 스레드. 사라진 창이면 0.
fn thread_of(hwnd: HWND) -> (u32, u32) {
    let mut process = 0;
    // SAFETY: 잘못된 창이면 0을 돌려준다.
    let thread = unsafe { GetWindowThreadProcessId(hwnd, &mut process) };
    (process, thread)
}

/// 알림을 등록한다. 프로세스와 스레드가 0이면 모든 앱.
fn listen(first: u32, last: u32, (process, thread): (u32, u32)) -> HWINEVENTHOOK {
    let flags = WINEVENT_OUTOFCONTEXT | WINEVENT_SKIPOWNPROCESS;
    // SAFETY: 콜백은 이 스레드의 메시지 루프에서만 불린다.
    unsafe { SetWinEventHook(first, last, null_mut(), Some(on_event), process, thread, flags) }
}

impl App {
    fn timer(&self, id: usize, ms: u32) {
        // SAFETY: 자기 창의 타이머.
        unsafe { SetTimer(self.hwnd, id, ms, None) };
    }

    fn stop_timer(&self, id: usize) {
        // SAFETY: 없는 타이머면 실패만 돌려준다.
        unsafe { KillTimer(self.hwnd, id) };
    }

    fn move_started(&mut self, hwnd: HWND) {
        self.end_session();
        self.finish_resize(true);
        self.handles.clear();
        if self.paused {
            return;
        }
        // 이 창을 맞추던 중이었다면 사용자의 손을 따른다.
        self.placer.cancel(hwnd);
        let clock = Instant::now();
        let start = STARTED.take().filter(|s| s.hwnd == hwnd).or_else(|| Start::measure(hwnd));
        self.session = start.map(|s| Session::begin(s, &self.config));
        trace(|| format!("시작: 준비에 {:?}", clock.elapsed()));
        if self.session.is_some() {
            self.timer(TIMER_DRAG, 15);
        }
    }

    fn end_session(&mut self) -> Option<Session> {
        self.stop_timer(TIMER_DRAG);
        self.overlay.hide();
        self.session.take()
    }

    fn drag_tick(&mut self) {
        match &mut self.session {
            Some(s) if s.alive() => s.update(&mut self.overlay),
            _ => {
                self.end_session();
                self.refresh_handles_soon();
            }
        }
    }

    fn move_ended(&mut self, hwnd: HWND, ended: u32) {
        self.stop_timer(TIMER_DRAG);
        self.refresh_handles_soon();
        // 사용자가 직접 옮겼으면 예전 자리는 잊는다. Esc로 취소해 그대로면 남겨 둔다.
        if self.tracked.get(&(hwnd as isize)).is_some_and(|t| !fits(hwnd, t.target)) {
            self.tracked.remove(&(hwnd as isize));
        }
        let Some(session) = self.session.take() else { return };
        if session.hwnd != hwnd {
            self.overlay.hide();
            return;
        }
        let Some(target) = session.finish(ended, &mut self.overlay) else { return };
        self.tracked.retain(|&h, t| process_of(h as HWND) == t.process);
        self.tracked.insert(
            hwnd as isize,
            Tracked {
                process: process_of(hwnd),
                monitor: target.monitor.key.id,
                zones: target.selection.zones,
                target: target.selection.rect,
                custom: None,
            },
        );
        self.place(hwnd, target.selection.rect);
    }

    fn place(&mut self, hwnd: HWND, target: Rect) {
        self.placer.add(hwnd, target);
        self.run_placer();
        self.timer(TIMER_PLACE, 20);
    }

    fn run_placer(&mut self) {
        if self.placer.run() && !self.warned_admin {
            self.warned_admin = true;
            tray::notify(
                self.hwnd,
                "옮길 수 없는 창이에요",
                "관리자 권한으로 켠 앱입니다. 트레이 아이콘 메뉴에서 '관리자 권한으로 다시 시작'을 눌러 주세요.",
            );
        }
        if self.placer.is_idle() {
            self.stop_timer(TIMER_PLACE);
            self.refresh_handles_soon();
        }
    }

    fn refresh_handles_soon(&self) {
        self.timer(TIMER_HANDLES, 50);
    }

    /// 지금 맞춰져 있는 창들 사이에 조절 막대를 놓는다.
    fn refresh_handles(&mut self) {
        self.stop_timer(TIMER_HANDLES);
        if self.handles.dragging() || !self.placer.is_idle() {
            return; // 끝나면 다시 불린다.
        }
        self.tracked.retain(|&h, t| process_of(h as HWND) == t.process);
        let on = self.config.handles && !self.paused && self.session.is_none();
        PAIRED.store(on && self.tracked.len() >= 2, Relaxed);
        if !on || self.tracked.len() < 2 {
            self.handles.clear();
            self.watch.set(Vec::new());
            return;
        }
        self.watch.set(self.tracked.keys().map(|&h| h as HWND).collect());
        let mut edges = Vec::new();
        for m in &self.monitors {
            let mut here: Vec<(HWND, Rect)> = self
                .tracked
                .iter()
                .filter(|(&h, t)| t.monitor == m.key.id && in_place(h as HWND, t.target))
                .map(|(&h, t)| (h as HWND, t.target))
                .collect();
            here.sort_by_key(|w| w.0 as isize);
            let rects: Vec<Rect> = here.iter().map(|w| w.1).collect();
            for j in joint::find(&rects, m.px(MAX_GAP)) {
                let member = |before: bool| move |&i: &usize| (i, before);
                let members = j.before.iter().map(member(true)).chain(j.after.iter().map(member(false)));
                let members = members.map(|(i, before)| Member { hwnd: here[i].0, rect: here[i].1, before }).collect();
                edges.push(Edge { axis: j.axis, strip: j.strip, members, scale: m.scale });
            }
        }
        self.handles.set(edges);
    }

    fn finish_resize(&mut self, keep: bool) {
        if !self.handles.dragging() {
            return;
        }
        self.stop_timer(TIMER_RESIZE);
        // SAFETY: 등록하지 않았으면 실패만 돌려준다.
        HOTKEYS.iter().for_each(|&(id, _)| unsafe {
            UnregisterHotKey(self.hwnd, id);
        });
        for (hwnd, rect) in self.handles.finish(keep) {
            if let Some(t) = self.tracked.get_mut(&(hwnd as isize)) {
                if t.target != rect {
                    t.target = rect;
                    t.custom = self.monitors.iter().find(|m| m.key.id == t.monitor).map(|m| (rect, m.work));
                }
            }
            self.place(hwnd, rect);
        }
    }

    /// 화면 구성이 바뀐 뒤, 맞춰 두었던 창을 제자리로 돌려놓는다.
    fn displays_changed(&mut self) {
        self.stop_timer(TIMER_DISPLAY);
        self.refresh_handles_soon();
        let now = monitors::all();
        if now == self.monitors || now.is_empty() {
            return;
        }
        let same_screens = now.len() == self.monitors.len()
            && now.iter().zip(&self.monitors).all(|(a, b)| a.key == b.key && a.bounds == b.bounds);
        self.monitors = now;
        let connected = keys(&self.monitors);
        self.tracked.retain(|&h, t| process_of(h as HWND) == t.process);
        let mut moves = Vec::new();
        for (&h, t) in &mut self.tracked {
            let hwnd = h as HWND;
            // 연결이 끊긴 모니터의 창은 다시 연결될 때까지 기억만 해 둔다.
            let Some(m) = self.monitors.iter().find(|m| m.key.id == t.monitor) else { continue };
            let folded = away(hwnd);
            // 작업 표시줄만 바뀐 것이라면, 아직 그 자리에 있던 창만 따라 움직인다.
            if folded || arranged(hwnd) || (same_screens && !fits(hwnd, t.target)) {
                continue;
            }
            let zones = self.config.layout(&m.key, &connected).zones(m.work, m.px(self.config.gap));
            let custom = t.custom.map(|(rect, work)| rescale(rect, work, m.work));
            if let Some(rect) = custom.or_else(|| rect_of(&zones, &t.zones)) {
                t.target = rect;
                moves.push((hwnd, rect));
            }
        }
        for (hwnd, rect) in moves {
            self.place(hwnd, rect);
        }
    }

    fn store(&mut self, config: Config) -> bool {
        let connected = keys(&self.monitors);
        for m in &self.monitors {
            // 영역 개수가 달라지면 예전 번호는 의미가 없다.
            if self.config.layout(&m.key, &connected).count() != config.layout(&m.key, &connected).count() {
                self.tracked.retain(|_, t| t.monitor != m.key.id);
            }
        }
        self.config = config;
        theme::set_mode(self.config.theme);
        self.refresh_handles_soon();
        match self.config.save(&self.path) {
            Ok(()) => true,
            Err(e) => {
                log(&format!("설정 저장 실패: {e}"));
                false
            }
        }
    }
}

/// 편집 창에서 쓸 지금 설정과 모니터 목록.
pub fn snapshot() -> (Config, Vec<Monitor>) {
    with(|a| {
        a.monitors = monitors::all();
        (a.config.clone(), a.monitors.clone())
    })
    .unwrap_or_default()
}

/// 바뀐 설정을 바로 적용하고 저장한다. 저장하지 못하면 false.
pub fn store(config: Config) -> bool {
    with(|a| a.store(config)).unwrap_or(false)
}

pub fn monitor_name(index: usize, m: &Monitor) -> String {
    let primary = if m.primary { " (주)" } else { "" };
    format!("모니터 {} · {}×{}{primary}", index + 1, m.key.width, m.key.height)
}

fn open_menu(hwnd: HWND) {
    let (config, monitors) = snapshot();
    let connected = keys(&monitors);
    let items: Vec<_> =
        monitors.iter().enumerate().map(|(i, m)| (monitor_name(i, m), config.layout(&m.key, &connected))).collect();
    let paused = with(|a| a.paused).unwrap_or(false);
    let handles = config.handles;
    // 메뉴가 떠 있는 동안에도 메시지가 돌기 때문에 상태를 잡지 않은 채로 부른다.
    match tray::menu(hwnd, &items, &config.choices(), handles, paused) {
        Some(Command::Edit) => editor::open(),
        Some(Command::Preset { monitor, preset }) => {
            if let (Some(m), Some((_, node))) = (monitors.get(monitor), config.choices().into_iter().nth(preset)) {
                let mut config = config;
                config.set_layout(&m.key, node);
                store(config);
                editor::reload();
            }
        }
        Some(Command::Handles) => {
            store(Config { handles: !handles, ..config });
            editor::reload();
        }
        Some(Command::Pause) => {
            let paused = with(|a| {
                a.paused = !a.paused;
                a.end_session();
                a.refresh_handles();
                a.paused
            });
            tray::add(hwnd, paused.unwrap_or(false));
        }
        Some(Command::Autostart) => {
            if !startup::set_autostart(!startup::autostart()) {
                tray::alert(hwnd, "자동 실행 설정을 바꾸지 못했습니다. 회사 정책으로 막혀 있을 수 있습니다.");
            }
        }
        Some(Command::Admin) => {
            if startup::relaunch_as_admin() {
                // SAFETY: 자기 창을 닫는다.
                unsafe { DestroyWindow(hwnd) };
            }
        }
        // SAFETY: 자기 창을 닫는다.
        Some(Command::Quit) => unsafe {
            DestroyWindow(hwnd);
        },
        None => {}
    }
}

/// 막대에 마우스가 닿았다. 창이 이미 다른 데로 갔다면 막대를 바로 치워 아래 창을 쓸 수 있게 한다.
pub fn handle_hover(hwnd: HWND) {
    with(|a| {
        if !a.handles.hover(hwnd) {
            a.refresh_handles();
        }
    });
}

pub fn handle_leave(hwnd: HWND) {
    with(|a| a.handles.leave(hwnd));
}

pub fn handle_grab(hwnd: HWND) {
    with(|a| {
        if a.handles.grab(hwnd) {
            a.timer(TIMER_RESIZE, 15);
            // 끄는 동안의 Esc는 앞에 있는 앱이 아니라 여기서 받는다.
            // SAFETY: 끝날 때 해제한다.
            HOTKEYS.iter().for_each(|&(id, modifier)| unsafe {
                RegisterHotKey(a.hwnd, id, modifier, VK_ESCAPE as u32);
            });
        } else {
            a.refresh_handles();
        }
    });
}

pub fn handle_release() {
    with(|a| {
        // 마지막 순간의 마우스 위치까지 반영한다.
        a.handles.follow();
        a.finish_resize(true);
    });
}

fn message_id(name: &str) -> u32 {
    // SAFETY: 같은 이름이면 같은 번호를 돌려준다.
    unsafe { RegisterWindowMessageW(wide(name).as_ptr()) }
}

fn msg_open() -> u32 {
    static ID: OnceLock<u32> = OnceLock::new();
    *ID.get_or_init(|| message_id("WindowZones.OpenEditor"))
}

fn msg_taskbar() -> u32 {
    static ID: OnceLock<u32> = OnceLock::new();
    *ID.get_or_init(|| message_id("TaskbarCreated"))
}

/// 창 이동의 시작과 끝, 창 전환을 알려 준다. 여기서는 시작 순간을 재고 큐에 넣기만 한다.
unsafe extern "system" fn on_event(_: HWINEVENTHOOK, event: u32, hwnd: HWND, object: i32, child: i32, _: u32, time: u32) {
    if object != OBJID_WINDOW || child != 0 {
        return;
    }
    let message = match event {
        EVENT_SYSTEM_MOVESIZESTART => {
            STARTED.set(Start::measure(hwnd));
            MSG_MOVE_START
        }
        EVENT_SYSTEM_MOVESIZEEND => MSG_MOVE_END,
        // 메뉴나 단추 같은 안쪽 창의 움직임은 상관없다.
        EVENT_OBJECT_LOCATIONCHANGE if GetAncestor(hwnd, GA_ROOT) != hwnd => return,
        // 창 전환, 최소화, 맞춰 둔 창의 움직임. 막대를 다시 맞춘다.
        _ if PAIRED.load(Relaxed) => MSG_STACK,
        _ => return,
    };
    PostMessageW(FindWindowW(wide(CLASS).as_ptr(), null()), message, hwnd as usize, time as isize);
    if message != MSG_STACK {
        trace(|| format!("알림 {event}: 발생 {time}"));
    }
}

unsafe extern "system" fn main_proc(hwnd: HWND, message: u32, wparam: WPARAM, lparam: LPARAM) -> LRESULT {
    match message {
        MSG_MOVE_START => {
            with(|a| a.move_started(wparam as HWND));
        }
        MSG_MOVE_END => {
            with(|a| a.move_ended(wparam as HWND, lparam as u32));
        }
        MSG_STACK => {
            SetTimer(hwnd, TIMER_HANDLES, 30, None);
        }
        WM_HOTKEY => {
            with(|a| a.finish_resize(false));
        }
        MSG_TRAY => match lparam as u32 {
            WM_LBUTTONUP => editor::open(),
            WM_RBUTTONUP => open_menu(hwnd),
            _ => {}
        },
        WM_TIMER => match wparam {
            TIMER_DRAG => {
                with(|a| a.drag_tick());
            }
            TIMER_PLACE => {
                with(|a| a.run_placer());
            }
            TIMER_HANDLES => {
                with(|a| a.refresh_handles());
            }
            TIMER_RESIZE => {
                with(|a| {
                    if !a.handles.follow() {
                        a.finish_resize(true);
                    }
                });
            }
            TIMER_DISPLAY => {
                with(|a| a.displays_changed());
                editor::monitors_changed();
            }
            TIMER_TRAY if tray::add(hwnd, false) => {
                KillTimer(hwnd, TIMER_TRAY);
            }
            _ => {}
        },
        WM_DISPLAYCHANGE | WM_SETTINGCHANGE => {
            // 모니터가 켜질 때 알림이 여러 번 이어진다. 잠잠해진 뒤 한 번만 처리한다.
            SetTimer(hwnd, TIMER_DISPLAY, 1200, None);
            return DefWindowProcW(hwnd, message, wparam, lparam);
        }
        WM_DESTROY => {
            tray::remove(hwnd);
            PostQuitMessage(0);
        }
        m if m == msg_open() => editor::open(),
        m if m == msg_taskbar() => {
            tray::add(hwnd, with(|a| a.paused).unwrap_or(false));
        }
        _ => return DefWindowProcW(hwnd, message, wparam, lparam),
    }
    0
}

/// 하나만 실행되게 한다. 이미 실행 중이면 None.
fn single_instance(takeover: bool) -> Option<HANDLE> {
    // SAFETY: 핸들은 프로그램이 끝날 때까지 갖고 있는다.
    unsafe {
        let mutex = CreateMutexW(null(), 0, wide("Local\\WindowZones.Single").as_ptr());
        if mutex.is_null() {
            return None;
        }
        let wait = WaitForSingleObject(mutex, if takeover { 8000 } else { 0 });
        (wait == WAIT_OBJECT_0 || wait == WAIT_ABANDONED).then_some(mutex)
    }
}

pub fn run() {
    std::panic::set_hook(Box::new(|info| log(&format!("비정상 종료: {info}"))));
    let args: Vec<String> = std::env::args().skip(1).collect();
    let hidden = args.iter().any(|a| a == ARG_HIDDEN);
    let Some(mutex) = single_instance(args.iter().any(|a| a == ARG_TAKEOVER)) else {
        if !hidden {
            // SAFETY: 이미 떠 있는 창에 편집 창을 열어 달라고 부탁한다.
            unsafe {
                let other = FindWindowW(wide(CLASS).as_ptr(), null());
                AllowSetForegroundWindow(process_of(other));
                PostMessageW(other, msg_open(), 0, 0);
            }
        }
        return;
    };

    let class = wide(CLASS);
    // SAFETY: 문자열과 구조체는 호출이 끝날 때까지 살아 있다.
    let hwnd = unsafe {
        let wc = WNDCLASSW {
            lpfnWndProc: Some(main_proc),
            hInstance: module(),
            lpszClassName: class.as_ptr(),
            ..Default::default()
        };
        RegisterClassW(&wc);
        // 화면 구성 변경 알림을 받으려면 보이지 않더라도 일반 최상위 창이어야 한다.
        let hwnd = CreateWindowExW(
            WS_EX_TOOLWINDOW,
            class.as_ptr(),
            wide(APP_NAME).as_ptr(),
            WS_POPUP,
            0,
            0,
            0,
            0,
            null_mut(),
            null_mut(),
            module(),
            null(),
        );
        // 관리자 권한으로 실행 중일 때도 탐색기와 두 번째 실행의 메시지를 받는다.
        for m in [msg_taskbar(), msg_open()] {
            ChangeWindowMessageFilterEx(hwnd, m, MSGFLT_ALLOW, null_mut());
        }
        hwnd
    };
    if hwnd.is_null() {
        log("창을 만들지 못함");
        return;
    }

    let path = data_dir().join("설정.json");
    let loaded = Config::load(&path);
    let first_run = loaded.is_none();
    let config = loaded.unwrap_or_default();
    theme::set_mode(config.theme);
    APP.with(|a| {
        *a.borrow_mut() = Some(App {
            hwnd,
            config,
            path,
            monitors: monitors::all(),
            overlay: Overlay::new(),
            session: None,
            placer: Placer::default(),
            handles: Handles::default(),
            watch: Watch::default(),
            tracked: HashMap::new(),
            paused: false,
            warned_admin: false,
        })
    });
    if first_run {
        with(|a| a.store(a.config.clone()));
    }
    if startup::autostart() {
        // 실행 파일을 다른 폴더로 옮겼어도 자동 실행이 이어지게 한다.
        startup::set_autostart(true);
    }

    let hooks = [
        (EVENT_SYSTEM_MOVESIZESTART, EVENT_SYSTEM_MOVESIZEEND),
        (EVENT_SYSTEM_FOREGROUND, EVENT_SYSTEM_FOREGROUND),
        (EVENT_SYSTEM_MINIMIZESTART, EVENT_SYSTEM_MINIMIZEEND),
    ]
    .map(|(first, last)| listen(first, last, (0, 0)));
    if hooks[0].is_null() {
        log("창 이동 알림을 등록하지 못함");
        tray::alert(null_mut(), "창 이동 알림을 등록하지 못해 시작할 수 없습니다.");
        return;
    }

    if !tray::add(hwnd, false) {
        // 부팅 직후라 작업 표시줄이 아직 없을 수 있다.
        // SAFETY: 자기 창의 타이머.
        unsafe { SetTimer(hwnd, TIMER_TRAY, 2000, None) };
    }
    if startup::fancyzones_running() {
        tray::notify(hwnd, "FancyZones가 켜져 있어요", "두 프로그램이 같은 조작을 씁니다. PowerToys 설정에서 FancyZones를 꺼 주세요.");
    }
    if !hidden {
        editor::open();
    }

    with(|a| a.overlay.warm_up());

    // SAFETY: 표준 메시지 루프.
    unsafe {
        let mut m = MSG::default();
        while GetMessageW(&mut m, null_mut(), 0, 0) > 0 {
            TranslateMessage(&m);
            DispatchMessageW(&m);
        }
        for hook in hooks {
            UnhookWinEvent(hook);
        }
        ReleaseMutex(mutex);
        CloseHandle(mutex);
    }
}
