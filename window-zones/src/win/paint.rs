//! 매끈한 도형을 그리기 위한 GDI+ 래퍼. 처음 그릴 때 한 번만 불러온다.
use crate::core::geometry::Rect;
use std::ptr::null_mut;
use std::sync::Once;
use windows_sys::Win32::Graphics::Gdi::HDC;
use windows_sys::Win32::Graphics::GdiPlus::*;

/// 미리 곱한 알파를 쓰는 32비트 형식. 반투명 창에 필요하다.
const FORMAT_PARGB: i32 = 0x000E_200B;

fn start() {
    static ONCE: Once = Once::new();
    ONCE.call_once(|| {
        let input = GdiplusStartupInput { GdiplusVersion: 1, ..Default::default() };
        let mut token = 0usize;
        // SAFETY: 배경 스레드를 끄지 않으므로 출력 구조체는 없어도 된다. 프로그램이 끝날 때까지 쓴다.
        unsafe { GdiplusStartup(&mut token, &input, null_mut()) };
    });
}

pub fn argb(alpha: u32, rgb: u32) -> u32 {
    alpha << 24 | rgb & 0xff_ffff
}

pub struct Canvas {
    graphics: *mut GpGraphics,
    bitmap: *mut GpBitmap,
}

impl Canvas {
    pub fn on_dc(dc: HDC) -> Self {
        start();
        let mut graphics = null_mut();
        // SAFETY: 실패하면 graphics가 null로 남고, 이후 호출은 오류만 돌려준다.
        unsafe { GdipCreateFromHDC(dc, &mut graphics) };
        Self::ready(graphics, null_mut())
    }

    /// `bits`는 `width * height * 4`바이트이며 Canvas보다 오래 살아야 한다.
    pub unsafe fn on_bits(bits: *mut u8, width: i32, height: i32) -> Self {
        start();
        let (mut bitmap, mut graphics) = (null_mut(), null_mut());
        GdipCreateBitmapFromScan0(width, height, width * 4, FORMAT_PARGB, bits, &mut bitmap);
        GdipGetImageGraphicsContext(bitmap as *mut GpImage, &mut graphics);
        Self::ready(graphics, bitmap)
    }

    fn ready(graphics: *mut GpGraphics, bitmap: *mut GpBitmap) -> Self {
        // SAFETY: null이면 오류를 돌려줄 뿐이다.
        unsafe { GdipSetSmoothingMode(graphics, SmoothingModeAntiAlias) };
        Self { graphics, bitmap }
    }

    pub fn clear(&self, color: u32) {
        // SAFETY: graphics는 이 구조체가 소유한다.
        unsafe { GdipGraphicsClear(self.graphics, color) };
    }

    /// 둥근 사각형. `line`이 있으면 (두께, 색)으로 안쪽에 테두리를 그린다.
    pub fn round(&self, r: Rect, radius: f32, fill: Option<u32>, line: Option<(f32, u32)>) {
        if r.width() <= 0 || r.height() <= 0 {
            return;
        }
        if let Some(color) = fill {
            let path = Path::round(r, 0.0, radius);
            // SAFETY: 만든 붓은 바로 해제한다.
            unsafe {
                let mut brush = null_mut();
                GdipCreateSolidFill(color, &mut brush);
                GdipFillPath(self.graphics, brush as *mut GpBrush, path.0);
                GdipDeleteBrush(brush as *mut GpBrush);
            }
        }
        if let Some((width, color)) = line {
            let path = Path::round(r, width / 2.0, radius);
            // SAFETY: 만든 펜은 바로 해제한다.
            unsafe {
                let mut pen = null_mut();
                GdipCreatePen1(color, width, UnitPixel, &mut pen);
                GdipDrawPath(self.graphics, pen, path.0);
                GdipDeletePen(pen);
            }
        }
    }
}

impl Drop for Canvas {
    fn drop(&mut self) {
        // SAFETY: 두 값 모두 이 구조체만 갖고 있다.
        unsafe {
            GdipDeleteGraphics(self.graphics);
            if !self.bitmap.is_null() {
                GdipDisposeImage(self.bitmap as *mut GpImage);
            }
        }
    }
}

struct Path(*mut GpPath);

impl Path {
    fn round(r: Rect, inset: f32, radius: f32) -> Self {
        // GDI+는 픽셀 가운데를 기준으로 하므로 반 픽셀 당긴다.
        let (x, y) = (r.left as f32 + inset - 0.5, r.top as f32 + inset - 0.5);
        let (w, h) = (r.width() as f32 - inset * 2.0, r.height() as f32 - inset * 2.0);
        let d = ((radius - inset) * 2.0).min(w).min(h).max(0.1);
        let mut path = null_mut();
        // SAFETY: 새로 만든 경로에만 쓴다.
        unsafe {
            GdipCreatePath(FillModeAlternate, &mut path);
            GdipAddPathArc(path, x, y, d, d, 180.0, 90.0);
            GdipAddPathArc(path, x + w - d, y, d, d, 270.0, 90.0);
            GdipAddPathArc(path, x + w - d, y + h - d, d, d, 0.0, 90.0);
            GdipAddPathArc(path, x, y + h - d, d, d, 90.0, 90.0);
            GdipClosePathFigure(path);
        }
        Path(path)
    }
}

impl Drop for Path {
    fn drop(&mut self) {
        // SAFETY: 이 구조체만 갖고 있다.
        unsafe { GdipDeletePath(self.0) };
    }
}

/// 화면 크기의 반투명 그림을 담는 메모리.
pub struct Surface {
    pub dc: HDC,
    bitmap: windows_sys::Win32::Graphics::Gdi::HBITMAP,
    old: windows_sys::Win32::Graphics::Gdi::HGDIOBJ,
    bits: *mut u8,
    pub width: i32,
    pub height: i32,
}

impl Surface {
    pub fn new(width: i32, height: i32) -> Option<Self> {
        use windows_sys::Win32::Graphics::Gdi::*;
        let info = BITMAPINFO {
            bmiHeader: BITMAPINFOHEADER {
                biSize: size_of::<BITMAPINFOHEADER>() as u32,
                biWidth: width,
                biHeight: -height,
                biPlanes: 1,
                biBitCount: 32,
                biCompression: BI_RGB,
                ..Default::default()
            },
            ..Default::default()
        };
        // SAFETY: 실패를 확인하고, 성공한 것은 Drop에서 해제한다.
        unsafe {
            let dc = CreateCompatibleDC(null_mut());
            let mut bits = null_mut();
            let bitmap = CreateDIBSection(null_mut(), &info, DIB_RGB_COLORS, &mut bits, null_mut(), 0);
            if bitmap.is_null() || bits.is_null() {
                DeleteDC(dc);
                return None;
            }
            let old = SelectObject(dc, bitmap as _);
            Some(Self { dc, bitmap, old, bits: bits as *mut u8, width, height })
        }
    }

    pub fn canvas(&self) -> Canvas {
        // SAFETY: bits는 width * height * 4바이트이고 Surface가 살아 있는 동안 유효하다.
        unsafe { Canvas::on_bits(self.bits, self.width, self.height) }
    }
}

impl Drop for Surface {
    fn drop(&mut self) {
        use windows_sys::Win32::Graphics::Gdi::*;
        // SAFETY: 이 구조체만 갖고 있다.
        unsafe {
            SelectObject(self.dc, self.old);
            DeleteObject(self.bitmap as _);
            DeleteDC(self.dc);
        }
    }
}

/// 설치되어 있으면 Pretendard, 아니면 윈도우 기본 한글 글꼴.
pub fn font_name() -> &'static str {
    use std::sync::OnceLock;
    static NAME: OnceLock<&'static str> = OnceLock::new();
    NAME.get_or_init(|| {
        ["Pretendard Variable", "Pretendard"].into_iter().find(|n| installed(n)).unwrap_or("Malgun Gothic")
    })
}

fn installed(name: &str) -> bool {
    use windows_sys::Win32::Foundation::LPARAM;
    use windows_sys::Win32::Graphics::Gdi::*;
    unsafe extern "system" fn found(_: *const LOGFONTW, _: *const TEXTMETRICW, _: u32, flag: LPARAM) -> i32 {
        *(flag as *mut bool) = true;
        0
    }
    let mut font = LOGFONTW { lfCharSet: DEFAULT_CHARSET, ..Default::default() };
    for (to, from) in font.lfFaceName.iter_mut().zip(name.encode_utf16()) {
        *to = from;
    }
    let mut flag = false;
    // SAFETY: 콜백은 이 호출이 끝나기 전에만 불린다.
    unsafe {
        let dc = GetDC(null_mut());
        EnumFontFamiliesExW(dc, &font, Some(found), &mut flag as *mut bool as LPARAM, 0);
        ReleaseDC(null_mut(), dc);
    }
    flag
}
