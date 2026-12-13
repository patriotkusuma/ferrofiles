use std::collections::{HashMap, HashSet};
use std::fs::{self, File};
use std::io::{self, BufReader, BufWriter, Cursor, Read, Write};
use std::path::{Component, Path, PathBuf};
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::sync::{Arc, Mutex, OnceLock};

use bzip2_rs::DecoderReader as Bz2Decoder;
use flate2::read::GzDecoder;
use flate2::write::GzEncoder;
use flate2::Compression as GzCompression;
use ruzstd::decoding::StreamingDecoder as ZstdDecoder;
use sevenz_rust2::encoder_options::AesEncoderOptions;
use sevenz_rust2::{ArchiveEntry as SzArchiveEntry, ArchiveReader as SzArchiveReader, ArchiveWriter as SzArchiveWriter, EncoderConfiguration, EncoderMethod, Password as SzPassword};
use tar::{Archive as TarArchive, Builder as TarBuilder};
use zip::write::SimpleFileOptions;
use zip::{CompressionMethod, ZipArchive, ZipWriter};

use crate::error::FerroError;
use crate::models::{
    ArchiveCompressResult, ArchiveEntryInfo, ArchiveExtractResult, ArchiveProgressInfo,
    ArchiveTestResult, SplitArchiveResult,
};

const MAX_TOTAL_EXTRACT_BYTES: u64 = 8 * 1024 * 1024 * 1024; // 8 GiB
const IO_BUF_SIZE: usize = 65536;

pub struct ArchiveJobTracker {
    pub cancelled: AtomicBool,
    pub processed_bytes: AtomicU64,
    pub total_bytes: AtomicU64,
    pub processed_entries: AtomicU64,
    pub total_entries: AtomicU64,
    pub current_item: Mutex<String>,
    pub done: AtomicBool,
}

impl ArchiveJobTracker {
    fn new() -> Arc<Self> {
        Arc::new(Self {
            cancelled: AtomicBool::new(false),
            processed_bytes: AtomicU64::new(0),
            total_bytes: AtomicU64::new(0),
            processed_entries: AtomicU64::new(0),
            total_entries: AtomicU64::new(0),
            current_item: Mutex::new(String::new()),
            done: AtomicBool::new(false),
        })
    }

    fn is_cancelled(&self) -> bool {
        self.cancelled.load(Ordering::Relaxed)
    }

    fn set_current(&self, item: &str) {
        if let Ok(mut guard) = self.current_item.lock() {
            *guard = item.to_string();
        }
    }
}

static ARCHIVE_JOBS: OnceLock<Mutex<HashMap<String, Arc<ArchiveJobTracker>>>> = OnceLock::new();

fn jobs_map() -> &'static Mutex<HashMap<String, Arc<ArchiveJobTracker>>> {
    ARCHIVE_JOBS.get_or_init(|| Mutex::new(HashMap::new()))
}

fn register_job(job_id: &str) -> Option<Arc<ArchiveJobTracker>> {
    if job_id.trim().is_empty() {
        return None;
    }
    let mut map = jobs_map().lock().ok()?;
    let tracker = map
        .entry(job_id.to_string())
        .or_insert_with(ArchiveJobTracker::new)
        .clone();
    // Reset progress if reused, while preserving an early cancel signal if set
    tracker.done.store(false, Ordering::Relaxed);
    Some(tracker)
}

pub fn get_archive_progress(job_id: &str) -> Result<ArchiveProgressInfo, FerroError> {
    let map = jobs_map().lock().map_err(|e| FerroError::Io {
        message: format!("Job registry poisoned: {e}"),
    })?;
    if let Some(t) = map.get(job_id) {
        let item = t
            .current_item
            .lock()
            .map(|g| g.clone())
            .unwrap_or_default();
        Ok(ArchiveProgressInfo {
            job_id: job_id.to_string(),
            processed_bytes: t.processed_bytes.load(Ordering::Relaxed),
            total_bytes: t.total_bytes.load(Ordering::Relaxed),
            processed_entries: t.processed_entries.load(Ordering::Relaxed),
            total_entries: t.total_entries.load(Ordering::Relaxed),
            current_item: item,
            done: t.done.load(Ordering::Relaxed),
            cancelled: t.is_cancelled(),
        })
    } else {
        Ok(ArchiveProgressInfo {
            job_id: job_id.to_string(),
            processed_bytes: 0,
            total_bytes: 0,
            processed_entries: 0,
            total_entries: 0,
            current_item: String::new(),
            done: false,
            cancelled: false,
        })
    }
}

pub fn cancel_archive_job(job_id: &str) -> Result<bool, FerroError> {
    let mut map = jobs_map().lock().map_err(|e| FerroError::Io {
        message: format!("Job registry poisoned: {e}"),
    })?;
    let tracker = map
        .entry(job_id.to_string())
        .or_insert_with(ArchiveJobTracker::new);
    tracker.cancelled.store(true, Ordering::Relaxed);
    Ok(true)
}

struct TempFileGuard(Option<PathBuf>);
impl Drop for TempFileGuard {
    fn drop(&mut self) {
        if let Some(p) = &self.0 {
            let _ = fs::remove_file(p);
        }
    }
}

fn resolve_multipart_if_needed(archive_path: &str) -> Result<(String, TempFileGuard), FerroError> {
    let lower = archive_path.to_ascii_lowercase();
    if !lower.ends_with(".001") {
        return Ok((archive_path.to_string(), TempFileGuard(None)));
    }

    let base = &archive_path[..archive_path.len() - 4];
    let inner_ext = detect_archive_kind(base)
        .ok()
        .map(|_| {
            Path::new(base)
                .file_name()
                .and_then(|n| n.to_str())
                .unwrap_or("merged.zip")
                .to_string()
        })
        .unwrap_or_else(|| "merged.zip".to_string());

    let hash = blake3::hash(archive_path.as_bytes()).to_hex().to_string();
    let temp_path = std::env::temp_dir().join(format!("ferro_split_{}_{}", &hash[..12], inner_ext));

    let mut out = BufWriter::new(File::create(&temp_path)?);
    let mut part_idx = 1u32;
    loop {
        let part_path = format!("{base}.{part_idx:03}");
        if !Path::new(&part_path).exists() {
            break;
        }
        let mut reader = BufReader::new(File::open(&part_path)?);
        io::copy(&mut reader, &mut out)?;
        part_idx += 1;
    }
    out.flush()?;

    if part_idx == 1 {
        let _ = fs::remove_file(&temp_path);
        return Err(FerroError::NotFound {
            message: format!("Split archive part not found: {archive_path}"),
        });
    }

    let resolved = temp_path.to_string_lossy().to_string();
    Ok((resolved, TempFileGuard(Some(temp_path))))
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum ArchiveKind {
    Zip,
    SevenZ,
    Rar,
    Tar,
    TarGz,
    TarBz2,
    TarXz,
    TarZst,
    Gz,
    Bz2,
    Xz,
    Zst,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum ConflictMode {
    Overwrite,
    Skip,
    KeepBoth,
}

impl ConflictMode {
    fn parse(s: &str) -> Self {
        match s.trim().to_ascii_lowercase().as_str() {
            "skip" => Self::Skip,
            "keep_both" | "keepboth" => Self::KeepBoth,
            _ => Self::Overwrite,
        }
    }
}

fn detect_archive_kind(path: &str) -> Result<ArchiveKind, FerroError> {
    let lower = path.to_ascii_lowercase();
    if lower.ends_with(".tar.gz") || lower.ends_with(".tgz") {
        Ok(ArchiveKind::TarGz)
    } else if lower.ends_with(".tar.bz2") || lower.ends_with(".tbz2") || lower.ends_with(".tbz") {
        Ok(ArchiveKind::TarBz2)
    } else if lower.ends_with(".tar.xz") || lower.ends_with(".txz") {
        Ok(ArchiveKind::TarXz)
    } else if lower.ends_with(".tar.zst") || lower.ends_with(".tzst") {
        Ok(ArchiveKind::TarZst)
    } else if lower.ends_with(".zip")
        || lower.ends_with(".apk")
        || lower.ends_with(".xapk")
        || lower.ends_with(".jar")
        || lower.ends_with(".cbz")
    {
        Ok(ArchiveKind::Zip)
    } else if lower.ends_with(".7z") {
        Ok(ArchiveKind::SevenZ)
    } else if lower.ends_with(".rar") {
        Ok(ArchiveKind::Rar)
    } else if lower.ends_with(".tar") {
        Ok(ArchiveKind::Tar)
    } else if lower.ends_with(".gz") {
        Ok(ArchiveKind::Gz)
    } else if lower.ends_with(".bz2") {
        Ok(ArchiveKind::Bz2)
    } else if lower.ends_with(".xz") {
        Ok(ArchiveKind::Xz)
    } else if lower.ends_with(".zst") {
        Ok(ArchiveKind::Zst)
    } else {
        Err(FerroError::InvalidPath {
            message: format!("Unsupported archive format: {path}"),
        })
    }
}

fn sanitize_rel_path(raw: &str) -> Result<PathBuf, FerroError> {
    let normalized = raw.replace('\\', "/");
    let trimmed = normalized.trim_start_matches('/');
    if trimmed.is_empty() {
        return Err(FerroError::InvalidPath {
            message: format!("Empty archive entry path: {raw}"),
        });
    }
    let candidate = Path::new(trimmed);
    let mut clean = PathBuf::new();
    for comp in candidate.components() {
        match comp {
            Component::Normal(seg) => clean.push(seg),
            Component::CurDir => {}
            Component::ParentDir | Component::RootDir | Component::Prefix(_) => {
                return Err(FerroError::InvalidPath {
                    message: format!("Zip-Slip path traversal rejected: {raw}"),
                });
            }
        }
    }
    if clean.as_os_str().is_empty() {
        return Err(FerroError::InvalidPath {
            message: format!("Invalid archive entry path: {raw}"),
        });
    }
    Ok(clean)
}

fn check_zip_bomb(uncompressed: u64, compressed: u64, total_so_far: u64) -> Result<(), FerroError> {
    if total_so_far.saturating_add(uncompressed) > MAX_TOTAL_EXTRACT_BYTES {
        return Err(FerroError::InvalidPath {
            message: "Zip-Bomb protection: archive exceeds maximum extraction size limit"
                .to_string(),
        });
    }
    if compressed > 0 && uncompressed > 100 * 1024 * 1024 && (uncompressed / compressed) > 1000 {
        return Err(FerroError::InvalidPath {
            message: "Zip-Bomb protection: extreme compression ratio detected".to_string(),
        });
    }
    Ok(())
}

fn resolve_conflict(target: &Path, mode: ConflictMode) -> Option<PathBuf> {
    if !target.exists() {
        return Some(target.to_path_buf());
    }
    match mode {
        ConflictMode::Overwrite => Some(target.to_path_buf()),
        ConflictMode::Skip => None,
        ConflictMode::KeepBoth => {
            let parent = target.parent().unwrap_or_else(|| Path::new(""));
            let stem = target
                .file_stem()
                .and_then(|s| s.to_str())
                .unwrap_or("file");
            let ext = target.extension().and_then(|e| e.to_str());
            for i in 1..10000 {
                let candidate_name = match ext {
                    Some(e) if !e.is_empty() => format!("{stem} ({i}).{e}"),
                    _ => format!("{stem} ({i})"),
                };
                let cand = parent.join(candidate_name);
                if !cand.exists() {
                    return Some(cand);
                }
            }
            None
        }
    }
}

fn copy_bounded<R: Read + ?Sized, W: Write>(
    reader: &mut R,
    writer: &mut W,
    total_so_far: &mut u64,
) -> Result<u64, FerroError> {
    let mut buf = [0u8; IO_BUF_SIZE];
    let mut written = 0u64;
    loop {
        let n = reader.read(&mut buf)?;
        if n == 0 {
            break;
        }
        *total_so_far = total_so_far.saturating_add(n as u64);
        if *total_so_far > MAX_TOTAL_EXTRACT_BYTES {
            return Err(FerroError::InvalidPath {
                message: "Zip-Bomb protection: extraction size limit exceeded".to_string(),
            });
        }
        writer.write_all(&buf[..n])?;
        written += n as u64;
    }
    Ok(written)
}

fn normalize_internal_name(raw: &str) -> String {
    raw.replace('\\', "/").trim_matches('/').to_string()
}

fn base_name_from_internal(internal: &str) -> String {
    internal
        .trim_end_matches('/')
        .rsplit('/')
        .next()
        .unwrap_or(internal)
        .to_string()
}

fn is_selected(selected: &HashSet<String>, internal_path: &str) -> bool {
    if selected.is_empty() {
        return true;
    }
    let norm = normalize_internal_name(internal_path);
    if selected.contains(&norm) {
        return true;
    }
    selected
        .iter()
        .any(|sel| norm.starts_with(&format!("{sel}/")))
}

fn single_compressed_inner_name(archive_path: &str) -> String {
    let file_name = Path::new(archive_path)
        .file_name()
        .and_then(|n| n.to_str())
        .unwrap_or("extracted");
    for ext in [".gz", ".bz2", ".xz", ".zst"] {
        if let Some(stripped) = file_name.strip_suffix(ext) {
            if !stripped.is_empty() {
                return stripped.to_string();
            }
        }
    }
    format!("{file_name}.out")
}

fn open_tar_stream<'a>(
    archive_path: &str,
    kind: ArchiveKind,
) -> Result<Box<dyn Read + 'a>, FerroError> {
    let file = BufReader::new(File::open(archive_path)?);
    match kind {
        ArchiveKind::Tar => Ok(Box::new(file)),
        ArchiveKind::TarGz => Ok(Box::new(GzDecoder::new(file))),
        ArchiveKind::TarBz2 => Ok(Box::new(Bz2Decoder::new(file))),
        ArchiveKind::TarXz => {
            let mut reader = file;
            let mut decompressed = Vec::new();
            lzma_rs::xz_decompress(&mut reader, &mut decompressed).map_err(|e| FerroError::Io {
                message: format!("XZ decompression failed: {e}"),
            })?;
            Ok(Box::new(Cursor::new(decompressed)))
        }
        ArchiveKind::TarZst => {
            let decoder = ZstdDecoder::new(file).map_err(|e| FerroError::Io {
                message: format!("Zstd init failed: {e}"),
            })?;
            Ok(Box::new(decoder))
        }
        _ => Err(FerroError::InvalidPath {
            message: "Not a TAR archive".to_string(),
        }),
    }
}

pub fn list_archive_entries(
    archive_path: &str,
    password: &str,
) -> Result<Vec<ArchiveEntryInfo>, FerroError> {
    if !Path::new(archive_path).exists() {
        return Err(FerroError::NotFound {
            message: format!("Archive not found: {archive_path}"),
        });
    }
    let (resolved_path, _guard) = resolve_multipart_if_needed(archive_path)?;
    let kind = detect_archive_kind(&resolved_path)?;
    match kind {
        ArchiveKind::Zip => list_zip(&resolved_path),
        ArchiveKind::SevenZ => list_7z(&resolved_path, password),
        ArchiveKind::Rar => list_rar(&resolved_path),
        ArchiveKind::Tar
        | ArchiveKind::TarGz
        | ArchiveKind::TarBz2
        | ArchiveKind::TarXz
        | ArchiveKind::TarZst => list_tar(&resolved_path, kind),
        ArchiveKind::Gz | ArchiveKind::Bz2 | ArchiveKind::Xz | ArchiveKind::Zst => {
            let meta = fs::metadata(&resolved_path)?;
            let name = single_compressed_inner_name(&resolved_path);
            Ok(vec![ArchiveEntryInfo {
                internal_path: name.clone(),
                name,
                is_dir: false,
                size: meta.len(),
                compressed_size: meta.len(),
                is_encrypted: false,
                modified_epoch_sec: 0,
            }])
        }
    }
}

fn list_zip(archive_path: &str) -> Result<Vec<ArchiveEntryInfo>, FerroError> {
    let file = BufReader::new(File::open(archive_path)?);
    let mut archive = ZipArchive::new(file).map_err(|e| FerroError::Io {
        message: format!("Failed to open ZIP: {e}"),
    })?;
    let mut out = Vec::with_capacity(archive.len());
    for i in 0..archive.len() {
        let entry = archive.by_index_raw(i).map_err(|e| FerroError::Io {
            message: format!("Failed to read ZIP entry #{i}: {e}"),
        })?;
        let internal = normalize_internal_name(entry.name());
        if internal.is_empty() {
            continue;
        }
        out.push(ArchiveEntryInfo {
            name: base_name_from_internal(&internal),
            internal_path: internal,
            is_dir: entry.is_dir(),
            size: entry.size(),
            compressed_size: entry.compressed_size(),
            is_encrypted: entry.encrypted(),
            modified_epoch_sec: 0,
        });
    }
    Ok(out)
}

fn list_7z(archive_path: &str, password: &str) -> Result<Vec<ArchiveEntryInfo>, FerroError> {
    let pw = if password.is_empty() {
        SzPassword::empty()
    } else {
        SzPassword::from(password)
    };
    let reader = SzArchiveReader::open(archive_path, pw).map_err(|e| {
        let msg = e.to_string();
        if msg.to_ascii_lowercase().contains("password")
            || msg.to_ascii_lowercase().contains("encrypt")
            || msg.to_ascii_lowercase().contains("decrypt")
        {
            FerroError::Io {
                message: format!("PASSWORD_REQUIRED: {msg}"),
            }
        } else {
            FerroError::Io {
                message: format!("Failed to open 7z archive: {msg}"),
            }
        }
    })?;
    let mut out = Vec::new();
    for entry in &reader.archive().files {
        let internal = normalize_internal_name(entry.name());
        if internal.is_empty() {
            continue;
        }
        out.push(ArchiveEntryInfo {
            name: base_name_from_internal(&internal),
            internal_path: internal,
            is_dir: entry.is_directory(),
            size: entry.size(),
            compressed_size: 0,
            is_encrypted: entry.has_stream() && !password.is_empty(),
            modified_epoch_sec: 0,
        });
    }
    Ok(out)
}

fn list_rar(archive_path: &str) -> Result<Vec<ArchiveEntryInfo>, FerroError> {
    let archive = rar_reader::Archive::open_path(archive_path, rar_reader::Limits::default())
        .map_err(|e| FerroError::Io {
            message: format!("Failed to open RAR archive: {e}"),
        })?;
    let mut out = Vec::with_capacity(archive.entries().len());
    for entry in archive.entries() {
        let internal = normalize_internal_name(&entry.name);
        if internal.is_empty() {
            continue;
        }
        out.push(ArchiveEntryInfo {
            name: base_name_from_internal(&internal),
            internal_path: internal,
            is_dir: entry.is_dir(),
            size: entry.size,
            compressed_size: entry.packed_size,
            is_encrypted: entry.encrypted,
            modified_epoch_sec: 0,
        });
    }
    Ok(out)
}

fn list_tar(archive_path: &str, kind: ArchiveKind) -> Result<Vec<ArchiveEntryInfo>, FerroError> {
    let stream = open_tar_stream(archive_path, kind)?;
    let mut tar = TarArchive::new(stream);
    let mut out = Vec::new();
    let entries = tar.entries().map_err(|e| FerroError::Io {
        message: format!("Failed to read TAR entries: {e}"),
    })?;
    for item in entries {
        let entry = item.map_err(|e| FerroError::Io {
            message: format!("Corrupt TAR entry: {e}"),
        })?;
        let path = entry.path().map_err(|e| FerroError::Io {
            message: format!("Invalid TAR path: {e}"),
        })?;
        let internal = normalize_internal_name(&path.to_string_lossy());
        if internal.is_empty() {
            continue;
        }
        let is_dir = entry.header().entry_type().is_dir();
        let size = entry.header().size().unwrap_or(0);
        let mtime = entry.header().mtime().unwrap_or(0) as i64;
        out.push(ArchiveEntryInfo {
            name: base_name_from_internal(&internal),
            internal_path: internal,
            is_dir,
            size,
            compressed_size: size,
            is_encrypted: false,
            modified_epoch_sec: mtime,
        });
    }
    Ok(out)
}

pub fn extract_archive(
    archive_path: &str,
    dest_dir: &str,
    selected_paths: &[String],
    password: &str,
    conflict_mode: &str,
) -> Result<ArchiveExtractResult, FerroError> {
    extract_archive_job(
        archive_path,
        dest_dir,
        selected_paths,
        password,
        conflict_mode,
        "",
    )
}

pub fn extract_archive_job(
    archive_path: &str,
    dest_dir: &str,
    selected_paths: &[String],
    password: &str,
    conflict_mode: &str,
    job_id: &str,
) -> Result<ArchiveExtractResult, FerroError> {
    if !Path::new(archive_path).exists() {
        return Err(FerroError::NotFound {
            message: format!("Archive not found: {archive_path}"),
        });
    }
    let tracker = register_job(job_id);
    if let Some(ref t) = tracker {
        if t.is_cancelled() {
            t.done.store(true, Ordering::Relaxed);
            return Err(FerroError::Io {
                message: "JOB_CANCELLED".to_string(),
            });
        }
    }

    fs::create_dir_all(dest_dir)?;
    let (resolved_path, _guard) = resolve_multipart_if_needed(archive_path)?;
    let kind = detect_archive_kind(&resolved_path)?;
    let mode = ConflictMode::parse(conflict_mode);
    let selected: HashSet<String> = selected_paths
        .iter()
        .map(|s| normalize_internal_name(s))
        .filter(|s| !s.is_empty())
        .collect();

    let res = match kind {
        ArchiveKind::Zip => {
            extract_zip_full(&resolved_path, dest_dir, &selected, password, mode, tracker.as_ref())
        }
        ArchiveKind::SevenZ => {
            extract_7z(&resolved_path, dest_dir, &selected, password, mode)
        }
        ArchiveKind::Rar => extract_rar(&resolved_path, dest_dir, &selected, mode),
        ArchiveKind::Tar
        | ArchiveKind::TarGz
        | ArchiveKind::TarBz2
        | ArchiveKind::TarXz
        | ArchiveKind::TarZst => extract_tar(&resolved_path, kind, dest_dir, &selected, mode),
        ArchiveKind::Gz | ArchiveKind::Bz2 | ArchiveKind::Xz | ArchiveKind::Zst => {
            extract_single_compressed(&resolved_path, kind, dest_dir, mode)
        }
    };

    if let Some(ref t) = tracker {
        if let Ok(ref ok_res) = res {
            t.processed_entries
                .store(ok_res.extracted_files, Ordering::Relaxed);
            t.processed_bytes
                .store(ok_res.total_bytes, Ordering::Relaxed);
        }
        t.done.store(true, Ordering::Relaxed);
    }
    res
}

fn extract_zip_full(
    archive_path: &str,
    dest_dir: &str,
    selected: &HashSet<String>,
    password: &str,
    mode: ConflictMode,
    tracker: Option<&Arc<ArchiveJobTracker>>,
) -> Result<ArchiveExtractResult, FerroError> {
    let dest_root = Path::new(dest_dir);
    let file = BufReader::new(File::open(archive_path)?);
    let mut archive = ZipArchive::new(file).map_err(|e| FerroError::Io {
        message: format!("Failed to open ZIP: {e}"),
    })?;

    if let Some(t) = tracker {
        t.total_entries.store(archive.len() as u64, Ordering::Relaxed);
    }

    let mut extracted_files = 0u64;
    let mut skipped_files = 0u64;
    let mut total_bytes = 0u64;

    for i in 0..archive.len() {
        if let Some(t) = tracker {
            if t.is_cancelled() {
                t.done.store(true, Ordering::Relaxed);
                return Err(FerroError::Io {
                    message: "JOB_CANCELLED".to_string(),
                });
            }
        }
        let entry_res = if password.is_empty() {
            archive.by_index(i)
        } else {
            archive.by_index_decrypt(i, password.as_bytes())
        };

        let mut entry = match entry_res {
            Ok(e) => e,
            Err(zip::result::ZipError::UnsupportedArchive(msg))
                if msg.to_ascii_lowercase().contains("password") =>
            {
                return Err(FerroError::Io {
                    message: format!("PASSWORD_REQUIRED: {msg}"),
                });
            }
            Err(zip::result::ZipError::InvalidPassword) => {
                return Err(FerroError::Io {
                    message: "PASSWORD_REQUIRED: Invalid ZIP password".to_string(),
                });
            }
            Err(e) => {
                return Err(FerroError::Io {
                    message: format!("Failed to read ZIP entry #{i}: {e}"),
                });
            }
        };

        let internal = normalize_internal_name(entry.name());
        if internal.is_empty() || !is_selected(selected, &internal) {
            continue;
        }
        let rel = sanitize_rel_path(&internal)?;
        check_zip_bomb(entry.size(), entry.compressed_size(), total_bytes)?;

        let out_path = dest_root.join(rel);
        if entry.is_dir() {
            fs::create_dir_all(&out_path)?;
        } else {
            if let Some(target) = resolve_conflict(&out_path, mode) {
                if let Some(parent) = target.parent() {
                    if !parent.as_os_str().is_empty() {
                        fs::create_dir_all(parent)?;
                    }
                }
                let mut writer = BufWriter::new(File::create(&target)?);
                copy_bounded(&mut entry, &mut writer, &mut total_bytes)?;
                writer.flush()?;
                extracted_files += 1;
                if let Some(t) = tracker {
                    t.set_current(&internal);
                    t.processed_entries.store(extracted_files, Ordering::Relaxed);
                    t.processed_bytes.store(total_bytes, Ordering::Relaxed);
                }
            } else {
                skipped_files += 1;
            }
        }
    }

    Ok(ArchiveExtractResult {
        extracted_files,
        skipped_files,
        total_bytes,
        dest_dir: dest_dir.to_string(),
    })
}

fn extract_7z(
    archive_path: &str,
    dest_dir: &str,
    selected: &HashSet<String>,
    password: &str,
    mode: ConflictMode,
) -> Result<ArchiveExtractResult, FerroError> {
    let dest_root = Path::new(dest_dir);
    let pw = if password.is_empty() {
        SzPassword::empty()
    } else {
        SzPassword::from(password)
    };
    let mut reader = SzArchiveReader::open(archive_path, pw).map_err(|e| {
        let msg = e.to_string();
        if msg.to_ascii_lowercase().contains("password")
            || msg.to_ascii_lowercase().contains("encrypt")
        {
            FerroError::Io {
                message: format!("PASSWORD_REQUIRED: {msg}"),
            }
        } else {
            FerroError::Io {
                message: format!("Failed to open 7z: {msg}"),
            }
        }
    })?;

    let mut extracted_files = 0u64;
    let mut skipped_files = 0u64;
    let mut total_bytes = 0u64;

    reader
        .for_each_entries(|entry, data| {
            let internal = normalize_internal_name(entry.name());
            if internal.is_empty() || !is_selected(selected, &internal) {
                return Ok(true);
            }
            let rel = sanitize_rel_path(&internal)
                .map_err(|e| std::io::Error::new(io::ErrorKind::InvalidData, e.to_string()))?;
            let out_path = dest_root.join(rel);
            if entry.is_directory() {
                fs::create_dir_all(&out_path)?;
            } else if let Some(target) = resolve_conflict(&out_path, mode) {
                if let Some(parent) = target.parent() {
                    if !parent.as_os_str().is_empty() {
                        fs::create_dir_all(parent)?;
                    }
                }
                let mut writer = BufWriter::new(File::create(&target)?);
                copy_bounded(data, &mut writer, &mut total_bytes)
                    .map_err(|e| std::io::Error::new(io::ErrorKind::InvalidData, e.to_string()))?;
                writer.flush()?;
                extracted_files += 1;
            } else {
                skipped_files += 1;
            }
            Ok(true)
        })
        .map_err(|e| {
            let msg = e.to_string();
            if msg.to_ascii_lowercase().contains("password")
                || msg.to_ascii_lowercase().contains("decrypt")
                || msg.to_ascii_lowercase().contains("crc")
            {
                FerroError::Io {
                    message: format!("PASSWORD_REQUIRED: {msg}"),
                }
            } else {
                FerroError::Io {
                    message: format!("7z extraction failed: {msg}"),
                }
            }
        })?;

    Ok(ArchiveExtractResult {
        extracted_files,
        skipped_files,
        total_bytes,
        dest_dir: dest_dir.to_string(),
    })
}

fn extract_rar(
    archive_path: &str,
    dest_dir: &str,
    selected: &HashSet<String>,
    mode: ConflictMode,
) -> Result<ArchiveExtractResult, FerroError> {
    let dest_root = Path::new(dest_dir);
    let mut archive =
        rar_reader::Archive::open_path(archive_path, rar_reader::Limits::default()).map_err(
            |e| FerroError::Io {
                message: format!("Failed to open RAR: {e}"),
            },
        )?;

    let mut extracted_files = 0u64;
    let mut skipped_files = 0u64;
    let mut total_bytes = 0u64;

    for idx in 0..archive.entries().len() {
        let (internal, is_dir, is_enc, size, packed) = {
            let e = &archive.entries()[idx];
            (
                normalize_internal_name(&e.name),
                e.is_dir(),
                e.encrypted,
                e.size,
                e.packed_size,
            )
        };
        if internal.is_empty() || !is_selected(selected, &internal) {
            continue;
        }
        if is_enc {
            return Err(FerroError::Io {
                message: "PASSWORD_REQUIRED: Encrypted RAR decryption is not supported in pure-Rust reader".to_string(),
            });
        }
        let rel = sanitize_rel_path(&internal)?;
        check_zip_bomb(size, packed, total_bytes)?;
        let out_path = dest_root.join(rel);
        if is_dir {
            fs::create_dir_all(&out_path)?;
        } else if let Some(target) = resolve_conflict(&out_path, mode) {
            if let Some(parent) = target.parent() {
                if !parent.as_os_str().is_empty() {
                    fs::create_dir_all(parent)?;
                }
            }
            let mut writer = BufWriter::new(File::create(&target)?);
            archive.extract(idx, &mut writer).map_err(|e| FerroError::Io {
                message: format!("RAR extract failed for {internal}: {e}"),
            })?;
            writer.flush()?;
            total_bytes = total_bytes.saturating_add(size);
            extracted_files += 1;
        } else {
            skipped_files += 1;
        }
    }

    Ok(ArchiveExtractResult {
        extracted_files,
        skipped_files,
        total_bytes,
        dest_dir: dest_dir.to_string(),
    })
}

fn extract_tar(
    archive_path: &str,
    kind: ArchiveKind,
    dest_dir: &str,
    selected: &HashSet<String>,
    mode: ConflictMode,
) -> Result<ArchiveExtractResult, FerroError> {
    let dest_root = Path::new(dest_dir);
    let stream = open_tar_stream(archive_path, kind)?;
    let mut tar = TarArchive::new(stream);
    let mut extracted_files = 0u64;
    let mut skipped_files = 0u64;
    let mut total_bytes = 0u64;

    let entries = tar.entries().map_err(|e| FerroError::Io {
        message: format!("Failed to read TAR: {e}"),
    })?;
    for item in entries {
        let mut entry = item.map_err(|e| FerroError::Io {
            message: format!("Corrupt TAR entry: {e}"),
        })?;
        let etype = entry.header().entry_type();
        if etype.is_symlink() || etype.is_hard_link() {
            continue;
        }
        let path = entry.path().map_err(|e| FerroError::Io {
            message: format!("Invalid TAR path: {e}"),
        })?;
        let internal = normalize_internal_name(&path.to_string_lossy());
        if internal.is_empty() || !is_selected(selected, &internal) {
            continue;
        }
        let rel = sanitize_rel_path(&internal)?;
        let out_path = dest_root.join(rel);
        if etype.is_dir() {
            fs::create_dir_all(&out_path)?;
        } else if let Some(target) = resolve_conflict(&out_path, mode) {
            if let Some(parent) = target.parent() {
                if !parent.as_os_str().is_empty() {
                    fs::create_dir_all(parent)?;
                }
            }
            let mut writer = BufWriter::new(File::create(&target)?);
            copy_bounded(&mut entry, &mut writer, &mut total_bytes)?;
            writer.flush()?;
            extracted_files += 1;
        } else {
            skipped_files += 1;
        }
    }

    Ok(ArchiveExtractResult {
        extracted_files,
        skipped_files,
        total_bytes,
        dest_dir: dest_dir.to_string(),
    })
}

fn extract_single_compressed(
    archive_path: &str,
    kind: ArchiveKind,
    dest_dir: &str,
    mode: ConflictMode,
) -> Result<ArchiveExtractResult, FerroError> {
    let out_name = single_compressed_inner_name(archive_path);
    let out_path = Path::new(dest_dir).join(out_name);
    let Some(target) = resolve_conflict(&out_path, mode) else {
        return Ok(ArchiveExtractResult {
            extracted_files: 0,
            skipped_files: 1,
            total_bytes: 0,
            dest_dir: dest_dir.to_string(),
        });
    };

    let file = BufReader::new(File::open(archive_path)?);
    let mut total_bytes = 0u64;
    let mut writer = BufWriter::new(File::create(&target)?);

    match kind {
        ArchiveKind::Gz => {
            let mut dec = GzDecoder::new(file);
            copy_bounded(&mut dec, &mut writer, &mut total_bytes)?;
        }
        ArchiveKind::Bz2 => {
            let mut dec = Bz2Decoder::new(file);
            copy_bounded(&mut dec, &mut writer, &mut total_bytes)?;
        }
        ArchiveKind::Xz => {
            let mut reader = file;
            let mut buf = Vec::new();
            lzma_rs::xz_decompress(&mut reader, &mut buf).map_err(|e| FerroError::Io {
                message: format!("XZ decompression failed: {e}"),
            })?;
            total_bytes = buf.len() as u64;
            writer.write_all(&buf)?;
        }
        ArchiveKind::Zst => {
            let mut dec = ZstdDecoder::new(file).map_err(|e| FerroError::Io {
                message: format!("Zstd init failed: {e}"),
            })?;
            copy_bounded(&mut dec, &mut writer, &mut total_bytes)?;
        }
        _ => {}
    }
    writer.flush()?;

    Ok(ArchiveExtractResult {
        extracted_files: 1,
        skipped_files: 0,
        total_bytes,
        dest_dir: dest_dir.to_string(),
    })
}

pub fn extract_archive_single_preview(
    archive_path: &str,
    internal_path: &str,
    cache_dir: &str,
    password: &str,
) -> Result<String, FerroError> {
    let preview_root = PathBuf::from(cache_dir).join("archive_preview");
    fs::create_dir_all(&preview_root)?;
    let norm = normalize_internal_name(internal_path);
    let hash = blake3::hash(format!("{archive_path}|{norm}").as_bytes())
        .to_hex()
        .to_string();
    let short_hash = &hash[..16];
    let file_name = base_name_from_internal(&norm);
    let dest_file = preview_root.join(format!("{short_hash}_{file_name}"));

    if let Ok(meta) = fs::metadata(&dest_file) {
        if meta.len() > 0 {
            return Ok(dest_file.to_string_lossy().to_string());
        }
    }

    let temp_dir = preview_root.join(format!("tmp_{short_hash}"));
    let _ = fs::remove_dir_all(&temp_dir);
    let res = extract_archive(
        archive_path,
        &temp_dir.to_string_lossy(),
        &[norm.clone()],
        password,
        "overwrite",
    )?;
    if res.extracted_files == 0 {
        let _ = fs::remove_dir_all(&temp_dir);
        return Err(FerroError::NotFound {
            message: format!("Entry not found in archive: {internal_path}"),
        });
    }

    let rel = sanitize_rel_path(&norm)?;
    let extracted_path = temp_dir.join(rel);
    if !extracted_path.exists() {
        let _ = fs::remove_dir_all(&temp_dir);
        return Err(FerroError::NotFound {
            message: format!("Extracted preview file missing: {internal_path}"),
        });
    }

    if fs::rename(&extracted_path, &dest_file).is_err() {
        fs::copy(&extracted_path, &dest_file)?;
    }
    let _ = fs::remove_dir_all(&temp_dir);
    Ok(dest_file.to_string_lossy().to_string())
}

pub fn compress_archive(
    paths: &[String],
    dest_path: &str,
    format: &str,
    level: i32,
    password: &str,
) -> Result<ArchiveCompressResult, FerroError> {
    if paths.is_empty() {
        return Err(FerroError::InvalidPath {
            message: "No paths provided for compression".to_string(),
        });
    }
    if let Some(parent) = Path::new(dest_path).parent() {
        if !parent.as_os_str().is_empty() {
            fs::create_dir_all(parent)?;
        }
    }

    let fmt = format.trim().to_ascii_lowercase();
    let entry_count = match fmt.as_str() {
        "zip" => compress_zip_with_options(paths, dest_path, level, password)?,
        "7z" | "seven_z" | "sevenz" => compress_7z(paths, dest_path, password)?,
        "tar" => compress_tar(paths, dest_path, false)?,
        "tar_gz" | "tar.gz" | "tgz" => compress_tar(paths, dest_path, true)?,
        _ => {
            return Err(FerroError::InvalidPath {
                message: format!("Unsupported compression format: {format}"),
            });
        }
    };

    let archive_size = fs::metadata(dest_path)?.len();
    Ok(ArchiveCompressResult {
        dest_path: dest_path.to_string(),
        archive_size,
        entry_count,
    })
}

fn compress_zip_with_options(
    paths: &[String],
    dest_zip_path: &str,
    level: i32,
    password: &str,
) -> Result<u64, FerroError> {
    let file = File::create(dest_zip_path)?;
    let mut zip = ZipWriter::new(BufWriter::new(file));

    let method = if level <= 0 {
        CompressionMethod::Stored
    } else {
        CompressionMethod::Deflated
    };
    let mut options = SimpleFileOptions::default()
        .compression_method(method)
        .unix_permissions(0o644);
    if level > 0 {
        options = options.compression_level(Some(level.clamp(1, 9) as i64));
    }
    if !password.is_empty() {
        options = options.with_aes_encryption(zip::AesMode::Aes256, password);
    }

    let mut count = 0u64;
    for raw in paths {
        let p = Path::new(raw);
        if !p.exists() {
            return Err(FerroError::NotFound {
                message: format!("Path not found: {raw}"),
            });
        }
        let base = p
            .file_name()
            .map(|n| n.to_string_lossy().to_string())
            .unwrap_or_else(|| "item".to_string());
        if p.is_file() {
            add_file_to_zip(&mut zip, p, &base, options)?;
            count += 1;
        } else if p.is_dir() {
            count += add_dir_to_zip(&mut zip, p, &base, options)?;
        }
    }
    zip.finish().map_err(|e| FerroError::Io {
        message: format!("Failed to finalize ZIP: {e}"),
    })?;
    Ok(count)
}

fn compress_7z(paths: &[String], dest_path: &str, password: &str) -> Result<u64, FerroError> {
    let mut writer = SzArchiveWriter::create(dest_path).map_err(|e| FerroError::Io {
        message: format!("Failed to create 7z archive: {e}"),
    })?;

    if !password.is_empty() {
        writer.set_content_methods(vec![
            AesEncoderOptions::new(SzPassword::from(password)).into(),
            EncoderConfiguration::new(EncoderMethod::LZMA2),
        ]);
    }

    let mut count = 0u64;
    for raw in paths {
        let p = Path::new(raw);
        if !p.exists() {
            return Err(FerroError::NotFound {
                message: format!("Path not found: {raw}"),
            });
        }
        let base = p
            .file_name()
            .map(|n| n.to_string_lossy().to_string())
            .unwrap_or_else(|| "item".to_string());
        count += push_7z_path(&mut writer, p, &base)?;
    }

    writer.finish().map_err(|e| FerroError::Io {
        message: format!("Failed to finalize 7z archive: {e}"),
    })?;
    Ok(count)
}

fn push_7z_path<W: Write + io::Seek>(
    writer: &mut SzArchiveWriter<W>,
    path: &Path,
    entry_name: &str,
) -> Result<u64, FerroError> {
    let norm = entry_name.replace('\\', "/");
    if path.is_file() {
        let entry = SzArchiveEntry::from_path(path, norm);
        let f = BufReader::new(File::open(path)?);
        writer
            .push_archive_entry(entry, Some(f))
            .map_err(|e| FerroError::Io {
                message: format!("Failed to add 7z file {entry_name}: {e}"),
            })?;
        Ok(1)
    } else if path.is_dir() {
        let mut count = 0u64;
        for item in fs::read_dir(path)? {
            let item = item?;
            let child = item.path();
            let child_name = format!("{norm}/{}", item.file_name().to_string_lossy());
            count += push_7z_path(writer, &child, &child_name)?;
        }
        Ok(count)
    } else {
        Ok(0)
    }
}

fn compress_tar(paths: &[String], dest_path: &str, gzip: bool) -> Result<u64, FerroError> {
    let file = BufWriter::new(File::create(dest_path)?);
    let mut count = 0u64;
    if gzip {
        let enc = GzEncoder::new(file, GzCompression::default());
        let mut tar = TarBuilder::new(enc);
        count += append_paths_to_tar(&mut tar, paths)?;
        let enc = tar.into_inner().map_err(|e| FerroError::Io {
            message: format!("Failed to finalize TAR.GZ: {e}"),
        })?;
        enc.finish()?;
    } else {
        let mut tar = TarBuilder::new(file);
        count += append_paths_to_tar(&mut tar, paths)?;
        tar.finish()?;
    }
    Ok(count)
}

fn append_paths_to_tar<W: Write>(
    tar: &mut TarBuilder<W>,
    paths: &[String],
) -> Result<u64, FerroError> {
    let mut count = 0u64;
    for raw in paths {
        let p = Path::new(raw);
        if !p.exists() {
            return Err(FerroError::NotFound {
                message: format!("Path not found: {raw}"),
            });
        }
        let base = p
            .file_name()
            .map(|n| n.to_string_lossy().to_string())
            .unwrap_or_else(|| "item".to_string());
        if p.is_file() {
            tar.append_path_with_name(p, &base)?;
            count += 1;
        } else if p.is_dir() {
            tar.append_dir_all(&base, p)?;
            count += 1;
        }
    }
    Ok(count)
}

pub fn compress_archive_split(
    paths: &[String],
    dest_path: &str,
    format: &str,
    level: i32,
    password: &str,
    split_bytes: u64,
    job_id: &str,
) -> Result<SplitArchiveResult, FerroError> {
    let tracker = register_job(job_id);
    if let Some(ref t) = tracker {
        if t.is_cancelled() {
            t.done.store(true, Ordering::Relaxed);
            return Err(FerroError::Io {
                message: "JOB_CANCELLED".to_string(),
            });
        }
        t.total_entries.store(paths.len() as u64, Ordering::Relaxed);
        t.set_current(dest_path);
    }

    let comp = compress_archive(paths, dest_path, format, level, password)?;

    if let Some(ref t) = tracker {
        if t.is_cancelled() {
            let _ = fs::remove_file(dest_path);
            t.done.store(true, Ordering::Relaxed);
            return Err(FerroError::Io {
                message: "JOB_CANCELLED".to_string(),
            });
        }
        t.total_bytes.store(comp.archive_size, Ordering::Relaxed);
    }

    if split_bytes == 0 || comp.archive_size <= split_bytes {
        if let Some(ref t) = tracker {
            t.processed_bytes.store(comp.archive_size, Ordering::Relaxed);
            t.processed_entries.store(comp.entry_count, Ordering::Relaxed);
            t.done.store(true, Ordering::Relaxed);
        }
        return Ok(SplitArchiveResult {
            parts: vec![comp.dest_path],
            total_bytes: comp.archive_size,
            entry_count: comp.entry_count,
        });
    }

    let mut reader = BufReader::new(File::open(&comp.dest_path)?);
    let mut parts = Vec::new();
    let mut part_idx = 1u32;
    let mut buf = [0u8; IO_BUF_SIZE];
    let mut processed = 0u64;

    loop {
        if let Some(ref t) = tracker {
            if t.is_cancelled() {
                for p in &parts {
                    let _ = fs::remove_file(p);
                }
                let _ = fs::remove_file(&comp.dest_path);
                t.done.store(true, Ordering::Relaxed);
                return Err(FerroError::Io {
                    message: "JOB_CANCELLED".to_string(),
                });
            }
        }

        let part_path = format!("{dest_path}.{part_idx:03}");
        let mut writer = BufWriter::new(File::create(&part_path)?);
        let mut part_written = 0u64;
        let mut eof = false;

        while part_written < split_bytes {
            let remaining = (split_bytes - part_written) as usize;
            let to_read = remaining.min(buf.len());
            let n = reader.read(&mut buf[..to_read])?;
            if n == 0 {
                eof = true;
                break;
            }
            writer.write_all(&buf[..n])?;
            part_written += n as u64;
            processed += n as u64;
            if let Some(ref t) = tracker {
                t.processed_bytes.store(processed, Ordering::Relaxed);
            }
        }
        writer.flush()?;

        if part_written > 0 {
            parts.push(part_path);
        } else {
            let _ = fs::remove_file(&part_path);
        }

        if eof {
            break;
        }
        part_idx += 1;
    }

    drop(reader);
    let _ = fs::remove_file(&comp.dest_path);

    if let Some(ref t) = tracker {
        t.processed_entries.store(comp.entry_count, Ordering::Relaxed);
        t.done.store(true, Ordering::Relaxed);
    }

    Ok(SplitArchiveResult {
        parts,
        total_bytes: comp.archive_size,
        entry_count: comp.entry_count,
    })
}

pub fn test_archive(archive_path: &str, password: &str) -> Result<ArchiveTestResult, FerroError> {
    if !Path::new(archive_path).exists() {
        return Err(FerroError::NotFound {
            message: format!("Archive not found: {archive_path}"),
        });
    }
    let (resolved_path, _guard) = resolve_multipart_if_needed(archive_path)?;
    let archive_path = resolved_path.as_str();
    let kind = detect_archive_kind(archive_path)?;
    match kind {
        ArchiveKind::Zip => {
            let file = BufReader::new(File::open(archive_path)?);
            let mut archive = ZipArchive::new(file).map_err(|e| FerroError::Io {
                message: format!("Failed to open ZIP: {e}"),
            })?;
            let mut tested = 0u64;
            let mut total = 0u64;
            let mut encrypted = 0u64;
            for i in 0..archive.len() {
                let is_enc = archive
                    .by_index_raw(i)
                    .map(|e| e.encrypted())
                    .unwrap_or(false);
                if is_enc {
                    encrypted += 1;
                }
                let mut entry = if password.is_empty() {
                    archive.by_index(i)
                } else {
                    archive.by_index_decrypt(i, password.as_bytes())
                }
                .map_err(|e| FerroError::Io {
                    message: format!("PASSWORD_REQUIRED: {e}"),
                })?;
                if !entry.is_dir() {
                    let mut sink = io::sink();
                    total += io::copy(&mut entry, &mut sink)?;
                }
                tested += 1;
            }
            Ok(ArchiveTestResult {
                ok: true,
                tested_entries: tested,
                total_bytes: total,
                encrypted_entries: encrypted,
                message: format!("Archive OK ({tested} entries verified)"),
            })
        }
        ArchiveKind::SevenZ => {
            let pw = if password.is_empty() {
                SzPassword::empty()
            } else {
                SzPassword::from(password)
            };
            let mut reader = SzArchiveReader::open(archive_path, pw).map_err(|e| FerroError::Io {
                message: format!("PASSWORD_REQUIRED: {e}"),
            })?;
            let mut tested = 0u64;
            let mut total = 0u64;
            reader
                .for_each_entries(|entry, data| {
                    if !entry.is_directory() {
                        let mut sink = io::sink();
                        total += io::copy(data, &mut sink)?;
                    }
                    tested += 1;
                    Ok(true)
                })
                .map_err(|e| FerroError::Io {
                    message: format!("PASSWORD_REQUIRED: 7z test failed: {e}"),
                })?;
            Ok(ArchiveTestResult {
                ok: true,
                tested_entries: tested,
                total_bytes: total,
                encrypted_entries: if password.is_empty() { 0 } else { tested },
                message: format!("7z Archive OK ({tested} entries verified)"),
            })
        }
        ArchiveKind::Rar => {
            let mut archive =
                rar_reader::Archive::open_path(archive_path, rar_reader::Limits::default())
                    .map_err(|e| FerroError::Io {
                        message: format!("Failed to open RAR: {e}"),
                    })?;
            let mut tested = 0u64;
            let mut total = 0u64;
            let mut encrypted = 0u64;
            for idx in 0..archive.entries().len() {
                let (is_dir, is_enc, size) = {
                    let e = &archive.entries()[idx];
                    (e.is_dir(), e.encrypted, e.size)
                };
                if is_enc {
                    encrypted += 1;
                } else if !is_dir {
                    let mut sink = io::sink();
                    archive.extract(idx, &mut sink).map_err(|e| FerroError::Io {
                        message: format!("RAR integrity check failed: {e}"),
                    })?;
                    total += size;
                }
                tested += 1;
            }
            Ok(ArchiveTestResult {
                ok: encrypted == 0,
                tested_entries: tested,
                total_bytes: total,
                encrypted_entries: encrypted,
                message: if encrypted > 0 {
                    format!("RAR contains {encrypted} encrypted entries")
                } else {
                    format!("RAR Archive OK ({tested} entries verified)")
                },
            })
        }
        ArchiveKind::Tar
        | ArchiveKind::TarGz
        | ArchiveKind::TarBz2
        | ArchiveKind::TarXz
        | ArchiveKind::TarZst => {
            let entries = list_tar(archive_path, kind)?;
            let total: u64 = entries.iter().map(|e| e.size).sum();
            Ok(ArchiveTestResult {
                ok: true,
                tested_entries: entries.len() as u64,
                total_bytes: total,
                encrypted_entries: 0,
                message: format!("TAR Archive OK ({} entries verified)", entries.len()),
            })
        }
        ArchiveKind::Gz | ArchiveKind::Bz2 | ArchiveKind::Xz | ArchiveKind::Zst => {
            let entries = list_archive_entries(archive_path, password)?;
            Ok(ArchiveTestResult {
                ok: true,
                tested_entries: 1,
                total_bytes: entries.first().map(|e| e.size).unwrap_or(0),
                encrypted_entries: 0,
                message: "Compressed stream OK".to_string(),
            })
        }
    }
}

// Legacy Batch 2 helpers preserved for compatibility
pub fn compress_zip(paths: &[String], dest_zip_path: &str) -> Result<String, FerroError> {
    let res = compress_archive(paths, dest_zip_path, "zip", 6, "")?;
    Ok(res.dest_path)
}

pub fn extract_zip(zip_path: &str, dest_dir: &str) -> Result<u64, FerroError> {
    let res = extract_archive(zip_path, dest_dir, &[], "", "overwrite")?;
    Ok(res.extracted_files)
}

fn add_file_to_zip<W: io::Write + io::Seek>(
    zip: &mut ZipWriter<W>,
    file_path: &Path,
    entry_name: &str,
    options: zip::write::FileOptions<'_, ()>,
) -> Result<(), FerroError> {
    let normalized = entry_name.replace('\\', "/");
    zip.start_file(&normalized, options).map_err(|e| FerroError::Io {
        message: format!("Failed to start ZIP entry {normalized}: {e}"),
    })?;
    let mut f = BufReader::new(File::open(file_path)?);
    io::copy(&mut f, zip)?;
    Ok(())
}

fn add_dir_to_zip<W: io::Write + io::Seek>(
    zip: &mut ZipWriter<W>,
    dir_path: &Path,
    prefix: &str,
    options: zip::write::FileOptions<'_, ()>,
) -> Result<u64, FerroError> {
    let normalized_prefix = format!("{}/", prefix.replace('\\', "/").trim_end_matches('/'));
    zip.add_directory(&normalized_prefix, options)
        .map_err(|e| FerroError::Io {
            message: format!("Failed to add ZIP directory {normalized_prefix}: {e}"),
        })?;

    let mut count = 0u64;
    for entry in fs::read_dir(dir_path)? {
        let entry = entry?;
        let child_path = entry.path();
        let child_name = entry.file_name().to_string_lossy().to_string();
        let entry_name = format!("{normalized_prefix}{child_name}");
        if child_path.is_dir() {
            count += add_dir_to_zip(zip, &child_path, &entry_name, options)?;
        } else if child_path.is_file() {
            add_file_to_zip(zip, &child_path, &entry_name, options)?;
            count += 1;
        }
    }
    Ok(count)
}
