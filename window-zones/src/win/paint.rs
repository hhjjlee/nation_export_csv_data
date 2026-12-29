//! 매끈한 도형을 그리기 위한 GDI+ 래퍼. 처음 그릴 때 한 번만 불러온다.
use super::util::from_wide;
use crate::core::geometry::Rect;
use std::ptr::null_mut;
use std::sync::{Mutex, Once, OnceLock};
use windows_sys::Win32::Foundation::LPARAM;
use windows_sys::Win32::Graphics::Gdi::{
    CreateFontIndirectW, DeleteObject, EnumFontFamiliesExW, GetDC, GetGlyphIndicesW, ReleaseDC, SelectObject,
    DEFAULT_CHARSET, FONT_CHARSET, GGI_MARK_NONEXISTING_GLYPHS, HANGUL_CHARSET, HDC, LOGFONTW, TEXTMETRICW,
};
use std::result::Result::Ok;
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

    /// 이어진 선. 끝은 둥글다.
    pub fn stroke(&self, points: &[(f32, f32)], width: f32, color: u32) {
        let points: Vec<PointF> = points.iter().map(|&(x, y)| PointF { X: x, Y: y }).collect();
        // SAFETY: 점의 개수를 함께 넘기고, 만든 펜은 바로 해제한다.
        unsafe {
            let mut pen = null_mut();
            GdipCreatePen1(color, width, UnitPixel, &mut pen);
            GdipSetPenLineCap197819(pen, LineCapRound, LineCapRound, DashCapFlat);
            GdipDrawLines(self.graphics, pen, points.as_ptr(), points.len() as i32);
            GdipDeletePen(pen);
        }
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

/// 고른 글꼴 이름과, 설치 여부를 확인해 실제로 쓸 이름
static FONT: Mutex<(String, Option<String>)> = Mutex::new((String::new(), None));

/// 창맞춤 화면의 글꼴을 정한다. 비어 있으면 기본 글꼴.
pub fn set_font(name: &str) {
    if let Ok(mut f) = FONT.lock() {
        if f.0 != name {
            *f = (name.into(), None);
        }
    }
}

/// 고른 글꼴. 지워졌거나 고르지 않았으면 기본 글꼴.
pub fn font_name() -> String {
    let Ok(mut f) = FONT.lock() else { return default_font().into() };
    if f.1.is_none() {
        let name = if !f.0.is_empty() && installed(&f.0) { f.0.clone() } else { default_font().into() };
        f.1 = Some(name);
    }
    f.1.clone().unwrap_or_default()
}

/// 설치되어 있으면 Pretendard, 아니면 윈도우 기본 한글 글꼴.
pub fn default_font() -> &'static str {
    static NAME: OnceLock<&'static str> = OnceLock::new();
    NAME.get_or_init(|| {
        ["Pretendard Variable", "Pretendard"].into_iter().find(|n| installed(n)).unwrap_or("Malgun Gothic")
    })
}

fn installed(name: &str) -> bool {
    !families(name, DEFAULT_CHARSET).is_empty()
}

/// 설치된 글꼴 가운데 한글을 지원하는 것
pub fn korean_fonts() -> Vec<String> {
    let mut names = families("", HANGUL_CHARSET);
    names.sort_by_key(|n| n.to_lowercase());
    names.dedup();
    // 한글을 지원한다고 알리지만 글자가 없는 글꼴이 있어 직접 확인한다.
    names.retain(|n| has_hangul(n));
    names
}

fn has_hangul(name: &str) -> bool {
    let sample: Vec<u16> = "가힣".encode_utf16().collect();
    let mut glyphs = [0xffffu16; 2];
    let mut f = LOGFONTW { lfCharSet: DEFAULT_CHARSET, lfHeight: -16, ..Default::default() };
    let last = f.lfFaceName.len() - 1;
    for (to, from) in f.lfFaceName[..last].iter_mut().zip(name.encode_utf16()) {
        *to = from;
    }
    // SAFETY: 글자 수에 맞는 버퍼를 넘기고, 만든 것은 되돌린 뒤 해제한다.
    unsafe {
        let dc = GetDC(null_mut());
        let font = CreateFontIndirectW(&f);
        let old = SelectObject(dc, font as _);
        GetGlyphIndicesW(dc, sample.as_ptr(), 2, glyphs.as_mut_ptr(), GGI_MARK_NONEXISTING_GLYPHS);
        SelectObject(dc, old);
        DeleteObject(font as _);
        ReleaseDC(null_mut(), dc);
    }
    !glyphs.contains(&0xffff)
}

fn families(name: &str, charset: FONT_CHARSET) -> Vec<String> {
    unsafe extern "system" fn found(f: *const LOGFONTW, _: *const TEXTMETRICW, _: u32, out: LPARAM) -> i32 {
        let name = from_wide(&(*f).lfFaceName);
        // @로 시작하는 것은 세로쓰기용이다.
        if !name.starts_with('@') {
            (*(out as *mut Vec<String>)).push(name);
        }
        1
    }
    let mut font = LOGFONTW { lfCharSet: charset, ..Default::default() };
    let last = font.lfFaceName.len() - 1;
    for (to, from) in font.lfFaceName[..last].iter_mut().zip(name.encode_utf16()) {
        *to = from;
    }
    let mut out: Vec<String> = Vec::new();
    // SAFETY: 콜백은 이 호출이 끝나기 전에만 불린다.
    unsafe {
        let dc = GetDC(null_mut());
        EnumFontFamiliesExW(dc, &font, Some(found), &mut out as *mut _ as LPARAM, 0);
        ReleaseDC(null_mut(), dc);
    }
    out
}
