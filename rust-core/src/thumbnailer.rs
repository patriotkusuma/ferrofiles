use std::fs::{self, File};
use std::io::BufReader;
use std::path::{Path, PathBuf};
use std::time::{SystemTime, UNIX_EPOCH};

use image::imageops::FilterType;
use image::{DynamicImage, ImageFormat};

use crate::error::FerroError;

pub const DEFAULT_MAX_CACHE_BYTES: u64 = 512 * 1024 * 1024; // 512 MB

pub fn get_or_create_thumbnail(
    file_path: &str,
    cache_dir: &str,
    max_size_px: u32,
) -> Result<String, FerroError> {
    let src = Path::new(file_path);
    let meta = fs::metadata(src).map_err(|e| FerroError::NotFound {
        message: format!("Cannot access image file {file_path}: {e}"),
    })?;

    let size = meta.len();
    if size == 0 {
        return Err(FerroError::InvalidPath {
            message: format!("Cannot generate thumbnail for 0-byte file: {file_path}"),
        });
    }

    let mtime = meta
        .modified()
        .ok()
        .and_then(|t| t.duration_since(UNIX_EPOCH).ok())
        .map(|d| d.as_secs())
        .unwrap_or(0);

    let clamped_px = max_size_px.clamp(32, 1024);
    let key_input = format!("{file_path}|{mtime}|{size}|{clamped_px}");
    let key_hash = blake3::hash(key_input.as_bytes()).to_hex().to_string();

    let thumbs_dir = PathBuf::from(cache_dir).join("thumbs");
    let thumb_path = thumbs_dir.join(format!("{key_hash}.webp"));

    if let Ok(tmeta) = fs::metadata(&thumb_path) {
        if tmeta.len() > 0 {
            return Ok(thumb_path.to_string_lossy().to_string());
        }
    }

    fs::create_dir_all(&thumbs_dir)?;

    let img = image::open(src).map_err(|e| FerroError::Io {
        message: format!("Failed to decode image {file_path}: {e}"),
    })?;

    let orientation = read_exif_orientation(src);
    let oriented = apply_exif_orientation(img, orientation);

    let (w, h) = (oriented.width(), oriented.height());
    let resized = if w > clamped_px || h > clamped_px {
        oriented.resize(clamped_px, clamped_px, FilterType::Triangle)
    } else {
        oriented
    };

    resized
        .save_with_format(&thumb_path, ImageFormat::WebP)
        .map_err(|e| FerroError::Io {
            message: format!("Failed to encode WebP thumbnail: {e}"),
        })?;

    let _ = prune_thumbnail_cache_if_needed(&thumbs_dir, DEFAULT_MAX_CACHE_BYTES);

    Ok(thumb_path.to_string_lossy().to_string())
}

pub fn prune_thumbnail_cache_if_needed(
    thumbs_dir: &Path,
    max_bytes: u64,
) -> Result<u64, FerroError> {
    if !thumbs_dir.exists() {
        return Ok(0);
    }
    let mut entries: Vec<(PathBuf, u64, SystemTime)> = Vec::new();
    let mut total_bytes: u64 = 0;

    for item in fs::read_dir(thumbs_dir)? {
        let item = item?;
        let path = item.path();
        if path.extension().and_then(|e| e.to_str()) != Some("webp") {
            continue;
        }
        if let Ok(meta) = item.metadata() {
            let len = meta.len();
            let modified = meta.modified().unwrap_or(UNIX_EPOCH);
            total_bytes = total_bytes.saturating_add(len);
            entries.push((path, len, modified));
        }
    }

    if total_bytes <= max_bytes {
        return Ok(0);
    }

    // Evict oldest thumbnails down to 85% of max_bytes
    entries.sort_by_key(|(_, _, modified)| *modified);
    let target_bytes = max_bytes.saturating_mul(85) / 100;
    let mut evicted = 0u64;

    for (path, len, _) in entries {
        if total_bytes <= target_bytes {
            break;
        }
        if fs::remove_file(&path).is_ok() {
            total_bytes = total_bytes.saturating_sub(len);
            evicted += 1;
        }
    }
    Ok(evicted)
}

fn read_exif_orientation(path: &Path) -> u32 {
    let Ok(file) = File::open(path) else {
        return 1;
    };
    let mut bufreader = BufReader::new(file);
    let Ok(exif_reader) = exif::Reader::new().read_from_container(&mut bufreader) else {
        return 1;
    };
    exif_reader
        .get_field(exif::Tag::Orientation, exif::In::PRIMARY)
        .and_then(|f| f.value.get_uint(0))
        .unwrap_or(1)
}

fn apply_exif_orientation(img: DynamicImage, orientation: u32) -> DynamicImage {
    match orientation {
        2 => img.fliph(),
        3 => img.rotate180(),
        4 => img.flipv(),
        5 => img.rotate90().fliph(),
        6 => img.rotate90(),
        7 => img.rotate270().fliph(),
        8 => img.rotate270(),
        _ => img,
    }
}
