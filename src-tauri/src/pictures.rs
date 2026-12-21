//! Pictures and files of the history list: small thumbnails, and "Copy" (the file itself on the
//! clipboard, plus the image for pictures so it also pastes into editors and documents).

use crate::engine::Core;
use image::{DynamicImage, ImageDecoder, ImageReader};
use std::path::{Path, PathBuf};
use std::sync::Arc;
use tauri::{AppHandle, Manager};

/// Shown at 40 px (24 px in "Last push"); twice that stays sharp on scaled screens.
const THUMB_PX: u32 = 96;
/// Bigger pictures would take too much memory just for a thumbnail / clipboard copy.
const MAX_PIXELS: u64 = 60_000_000;

pub fn is_picture(p: &Path) -> bool {
    let ext = p.extension().map(|e| e.to_string_lossy().to_lowercase()).unwrap_or_default();
    matches!(ext.as_str(), "jpg" | "jpeg" | "jfif" | "png" | "webp" | "gif" | "bmp")
}

/// Decodes a picture, turned the right way up (phone photos store their rotation separately).
fn load(p: &Path) -> Option<DynamicImage> {
    let mut dec = ImageReader::open(p).ok()?.with_guessed_format().ok()?.into_decoder().ok()?;
    let (w, h) = dec.dimensions();
    if w as u64 * h as u64 > MAX_PIXELS {
        return None;
    }
    let turn = dec.orientation().ok();
    let mut img = DynamicImage::from_decoder(dec).ok()?;
    if let Some(t) = turn {
        img.apply_orientation(t);
    }
    Some(img)
}

/// Transparent parts become white (neither JPG nor the clipboard bitmap has transparency).
fn on_white(img: DynamicImage) -> image::RgbImage {
    if !img.color().has_alpha() {
        return img.into_rgb8();
    }
    let rgba = img.into_rgba8();
    image::RgbImage::from_fn(rgba.width(), rgba.height(), |x, y| {
        let p = rgba.get_pixel(x, y).0;
        let a = p[3] as u32;
        let mix = |c: u8| ((c as u32 * a + 255 * (255 - a)) / 255) as u8;
        image::Rgb([mix(p[0]), mix(p[1]), mix(p[2])])
    })
}

fn thumbs_dir(app: &AppHandle) -> PathBuf {
    app.path().app_cache_dir().unwrap_or_else(|_| std::env::temp_dir().join("RandomPush")).join("thumbs")
}

/// JPG bytes of the thumbnail; made once per item, then read from the cache folder.
pub fn thumbnail(app: &AppHandle, id: &str, p: &Path) -> Option<Vec<u8>> {
    if !is_picture(p) || !p.is_file() {
        return None;
    }
    let dir = thumbs_dir(app);
    let cached = dir.join(format!("{id}.jpg"));
    if let Ok(b) = std::fs::read(&cached) {
        return Some(b);
    }
    let small = load(p)?.resize_to_fill(THUMB_PX, THUMB_PX, image::imageops::FilterType::Triangle);
    let mut out = Vec::new();
    image::codecs::jpeg::JpegEncoder::new_with_quality(&mut out, 82).encode_image(&on_white(small)).ok()?;
    let _ = std::fs::create_dir_all(&dir);
    let _ = std::fs::write(&cached, &out);
    Some(out)
}

/// At start-up: drop thumbnails of items that are no longer in the history.
pub fn prune(core: Arc<Core>) {
    std::thread::spawn(move || {
        let Ok(rd) = std::fs::read_dir(thumbs_dir(&core.app)) else { return };
        let ids: std::collections::HashSet<String> = core.history.lock().unwrap().iter().map(|i| i.id.clone()).collect();
        for e in rd.flatten() {
            let keep = e.path().file_stem().map_or(false, |s| ids.contains(s.to_string_lossy().as_ref()));
            if !keep {
                let _ = std::fs::remove_file(e.path());
            }
        }
    });
}

/// Puts the file on the clipboard; a picture also as an image.
#[cfg(windows)]
pub fn copy_file(app: &AppHandle, p: &Path) -> Result<(), String> {
    use std::os::windows::ffi::OsStrExt;
    if !p.exists() {
        return Err("The file is no longer there (moved or deleted)".into());
    }
    // DROPFILES header (offset to the list, point, fNC, fWide) + path + 2 zeros, UTF-16
    let mut files: Vec<u8> = Vec::new();
    for v in [20u32, 0, 0, 0, 1] {
        files.extend_from_slice(&v.to_le_bytes());
    }
    for u in p.as_os_str().encode_wide().map(|u| if u == b'/' as u16 { b'\\' as u16 } else { u }).chain([0, 0]) {
        files.extend_from_slice(&u.to_le_bytes());
    }
    let bitmap = if is_picture(p) { load(p).map(|i| dib(&on_white(i))) } else { None };

    let owner = app.get_webview_window("main").and_then(|w| w.hwnd().ok()).map(|h| h.0 as isize).unwrap_or(0);
    let mut items: Vec<(u32, &[u8])> = vec![(win::CF_HDROP, &files)];
    if let Some(b) = &bitmap {
        items.push((win::CF_DIB, b));
    }
    win::set(owner, &items)
}

#[cfg(not(windows))]
pub fn copy_file(_app: &AppHandle, p: &Path) -> Result<(), String> {
    arboard::Clipboard::new().and_then(|mut c| c.set().file_list(&[p])).map_err(|e| e.to_string())
}

/// Clipboard bitmap: BITMAPINFOHEADER + 24-bit BGR rows, bottom row first, rows padded to 4 bytes.
#[cfg(windows)]
fn dib(img: &image::RgbImage) -> Vec<u8> {
    let (w, h) = img.dimensions();
    let row = (w as usize * 3 + 3) / 4 * 4;
    let mut out = Vec::with_capacity(40 + row * h as usize);
    out.extend_from_slice(&40u32.to_le_bytes());
    out.extend_from_slice(&(w as i32).to_le_bytes());
    out.extend_from_slice(&(h as i32).to_le_bytes());
    out.extend_from_slice(&1u16.to_le_bytes()); // planes
    out.extend_from_slice(&24u16.to_le_bytes()); // bits per pixel
    out.extend_from_slice(&0u32.to_le_bytes()); // uncompressed
    out.extend_from_slice(&((row * h as usize) as u32).to_le_bytes());
    out.extend_from_slice(&[0u8; 16]); // resolution, palette: not used
    for line in img.as_raw().chunks_exact(w as usize * 3).rev() {
        let start = out.len();
        for px in line.chunks_exact(3) {
            out.extend_from_slice(&[px[2], px[1], px[0]]);
        }
        out.resize(start + row, 0);
    }
    out
}

#[cfg(windows)]
mod win {
    pub const CF_DIB: u32 = 8;
    pub const CF_HDROP: u32 = 15;
    const GMEM_MOVEABLE: u32 = 2;

    #[link(name = "user32")]
    extern "system" {
        fn OpenClipboard(hwnd: isize) -> i32;
        fn CloseClipboard() -> i32;
        fn EmptyClipboard() -> i32;
        fn SetClipboardData(format: u32, mem: isize) -> isize;
    }
    #[link(name = "kernel32")]
    extern "system" {
        fn GlobalAlloc(flags: u32, bytes: usize) -> isize;
        fn GlobalLock(mem: isize) -> *mut u8;
        fn GlobalUnlock(mem: isize) -> i32;
        fn GlobalFree(mem: isize) -> isize;
    }

    /// Replaces the clipboard with `items`; the first one must succeed, the rest are extras.
    pub fn set(owner: isize, items: &[(u32, &[u8])]) -> Result<(), String> {
        unsafe {
            // another program may hold the clipboard for a moment
            let mut tries = 0;
            while OpenClipboard(owner) == 0 {
                tries += 1;
                if tries > 20 {
                    return Err("The clipboard is in use by another program, try again".into());
                }
                std::thread::sleep(std::time::Duration::from_millis(25));
            }
            EmptyClipboard();
            let mut first = false;
            for (i, (format, data)) in items.iter().enumerate() {
                let ok = put(*format, data);
                if i == 0 {
                    first = ok;
                }
            }
            CloseClipboard();
            if first { Ok(()) } else { Err("Cannot copy the file".into()) }
        }
    }

    unsafe fn put(format: u32, data: &[u8]) -> bool {
        let mem = GlobalAlloc(GMEM_MOVEABLE, data.len());
        if mem == 0 {
            return false;
        }
        let ptr = GlobalLock(mem);
        if ptr.is_null() {
            GlobalFree(mem);
            return false;
        }
        std::ptr::copy_nonoverlapping(data.as_ptr(), ptr, data.len());
        GlobalUnlock(mem);
        // on success Windows owns the memory
        if SetClipboardData(format, mem) == 0 {
            GlobalFree(mem);
            return false;
        }
        true
    }
}
