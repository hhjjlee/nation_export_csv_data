use super::util::{from_wide, to_rect};
use crate::core::config::MonitorKey;
use crate::core::geometry::Rect;
use std::ptr::{null, null_mut};
use windows_sys::core::BOOL;
use windows_sys::Win32::Foundation::{LPARAM, RECT};
use windows_sys::Win32::Graphics::Gdi::*;
use windows_sys::Win32::UI::HiDpi::{GetDpiForMonitor, MDT_EFFECTIVE_DPI};
use windows_sys::Win32::UI::WindowsAndMessaging::{EDD_GET_DEVICE_INTERFACE_NAME, MONITORINFOF_PRIMARY};

#[derive(Clone, Debug, PartialEq)]
pub struct Monitor {
    pub key: MonitorKey,
    pub bounds: Rect,
    /// 작업 표시줄을 뺀 부분
    pub work: Rect,
    /// 화면 배율. 150%면 1.5
    pub scale: f32,
    pub primary: bool,
}

impl Monitor {
    pub fn px(&self, value: i32) -> i32 {
        (value as f32 * self.scale).round() as i32
    }
}

/// 연결된 모니터. 왼쪽에 있는 것부터 차례로.
pub fn all() -> Vec<Monitor> {
    unsafe extern "system" fn each(handle: HMONITOR, _: HDC, _: *mut RECT, out: LPARAM) -> BOOL {
        if let Some(m) = describe(handle) {
            (*(out as *mut Vec<Monitor>)).push(m);
        }
        1
    }
    let mut out: Vec<Monitor> = Vec::new();
    // SAFETY: 콜백은 이 호출이 끝나기 전에만 불린다.
    unsafe { EnumDisplayMonitors(null_mut(), null(), Some(each), &mut out as *mut _ as LPARAM) };
    out.sort_by_key(|m| (m.bounds.left, m.bounds.top));
    out
}

fn describe(handle: HMONITOR) -> Option<Monitor> {
    let mut info = MONITORINFOEXW::default();
    info.monitorInfo.cbSize = size_of::<MONITORINFOEXW>() as u32;
    let mut device = DISPLAY_DEVICEW { cb: size_of::<DISPLAY_DEVICEW>() as u32, ..Default::default() };
    let (mut dpi, mut dpi_y) = (96u32, 96u32);
    // SAFETY: 구조체마다 크기를 채워 넘긴다.
    unsafe {
        if GetMonitorInfoW(handle, &mut info as *mut _ as *mut MONITORINFO) == 0 {
            return None;
        }
        EnumDisplayDevicesW(info.szDevice.as_ptr(), 0, &mut device, EDD_GET_DEVICE_INTERFACE_NAME);
        GetDpiForMonitor(handle, MDT_EFFECTIVE_DPI, &mut dpi, &mut dpi_y);
    }
    let bounds = to_rect(info.monitorInfo.rcMonitor);
    let mut id = from_wide(&device.DeviceID);
    if id.is_empty() {
        id = from_wide(&info.szDevice);
    }
    Some(Monitor {
        key: MonitorKey { id, width: bounds.width(), height: bounds.height() },
        bounds,
        work: to_rect(info.monitorInfo.rcWork),
        scale: dpi as f32 / 96.0,
        primary: info.monitorInfo.dwFlags & MONITORINFOF_PRIMARY != 0,
    })
}

pub fn keys(monitors: &[Monitor]) -> Vec<MonitorKey> {
    monitors.iter().map(|m| m.key.clone()).collect()
}
