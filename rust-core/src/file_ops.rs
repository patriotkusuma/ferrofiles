use std::fs::{self, File};
use std::io::{BufReader, BufWriter, Read, Write};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicU64, Ordering};
use std::time::{SystemTime, UNIX_EPOCH};

use sha2::{Digest, Sha256};

use crate::db::Database;
use crate::error::FerroError;
use crate::models::{BatchRenameResult, FileHashes, TrashEntry};

const IO_BUFFER_SIZE: usize = 65536;
static TRASH_COUNTER: AtomicU64 = AtomicU64::new(0);

pub fn move_file(db: &Database, src: &str, dst: &str) -> Result<(), FerroError> {
    let src_path = Path::new(src);
    let dst_path = Path::new(dst);
    if !src_path.exists() {
        return Err(FerroError::NotFound {
            message: format!("Source path not found: {src}"),
        });
    }
    if let Some(parent) = dst_path.parent() {
        if !parent.as_os_str().is_empty() {
            fs::create_dir_all(parent)?;
        }
    }

    match fs::rename(src_path, dst_path) {
        Ok(()) => {}
        Err(_) => {
            // Fallback for cross-volume moves
            if src_path.is_dir() {
                return Err(FerroError::Io {
                    message: "Cross-volume directory move is not supported atomically".to_string(),
                });
            }
            copy_file_buffered(src_path, dst_path, true)?;
            fs::remove_file(src_path)?;
        }
    }

    let new_parent = dst_path
        .parent()
        .map(|p| p.to_string_lossy().to_string())
        .unwrap_or_default();
    let new_name = dst_path
        .file_name()
        .map(|n| n.to_string_lossy().to_string())
        .unwrap_or_default();

    db.update_file_path(src, dst, &new_parent, &new_name)?;
    Ok(())
}

pub fn copy_file(src: &str, dst: &str, overwrite: bool) -> Result<(), FerroError> {
    let src_path = Path::new(src);
    let dst_path = Path::new(dst);
    if !src_path.exists() || src_path.is_dir() {
        return Err(FerroError::NotFound {
            message: format!("Source file not found or is a directory: {src}"),
        });
    }
    copy_file_buffered(src_path, dst_path, overwrite)
}

fn copy_file_buffered(src: &Path, dst: &Path, overwrite: bool) -> Result<(), FerroError> {
    if dst.exists() && !overwrite {
        return Err(FerroError::Io {
            message: format!("Destination already exists: {}", dst.display()),
        });
    }
    if let Some(parent) = dst.parent() {
        if !parent.as_os_str().is_empty() {
            fs::create_dir_all(parent)?;
        }
    }

    let mut reader = BufReader::with_capacity(IO_BUFFER_SIZE, File::open(src)?);
    let mut writer = BufWriter::with_capacity(IO_BUFFER_SIZE, File::create(dst)?);
    let mut buf = [0u8; IO_BUFFER_SIZE];

    loop {
        let n = reader.read(&mut buf)?;
        if n == 0 {
            break;
        }
        writer.write_all(&buf[..n])?;
    }
    writer.flush()?;
    Ok(())
}

pub fn rename_file(db: &Database, path: &str, new_name: &str) -> Result<String, FerroError> {
    if new_name.is_empty() || new_name.contains('/') || new_name.contains('\\') {
        return Err(FerroError::InvalidPath {
            message: format!("Invalid new file name: {new_name}"),
        });
    }
    let src_path = Path::new(path);
    if !src_path.exists() {
        return Err(FerroError::NotFound {
            message: format!("Path not found: {path}"),
        });
    }
    let parent = src_path.parent().ok_or_else(|| FerroError::InvalidPath {
        message: format!("Cannot determine parent directory for: {path}"),
    })?;
    let dst_path = parent.join(new_name);
    if dst_path.exists() {
        return Err(FerroError::Io {
            message: format!("Target already exists: {}", dst_path.display()),
        });
    }

    fs::rename(src_path, &dst_path)?;
    let dst_str = dst_path.to_string_lossy().to_string();
    let parent_str = parent.to_string_lossy().to_string();
    db.update_file_path(path, &dst_str, &parent_str, new_name)?;
    Ok(dst_str)
}

pub fn delete_permanent(db: &Database, path: &str) -> Result<(), FerroError> {
    let target = Path::new(path);
    if !target.exists() {
        return Err(FerroError::NotFound {
            message: format!("Path not found: {path}"),
        });
    }
    if target.is_dir() {
        fs::remove_dir_all(target)?;
    } else {
        fs::remove_file(target)?;
    }
    db.delete_file_record(path)?;
    Ok(())
}

pub fn move_to_trash(
    db: &Database,
    volume_root: &str,
    file_path: &str,
) -> Result<TrashEntry, FerroError> {
    let src = Path::new(file_path);
    if !src.exists() {
        return Err(FerroError::NotFound {
            message: format!("File not found for trash: {file_path}"),
        });
    }

    let trash_dir = PathBuf::from(volume_root).join(".ferrofiles_trash");
    fs::create_dir_all(&trash_dir)?;

    let now = current_unix_secs();
    let seq = TRASH_COUNTER.fetch_add(1, Ordering::Relaxed);
    let file_name = src
        .file_name()
        .map(|n| n.to_string_lossy().to_string())
        .unwrap_or_else(|| "item".to_string());
    let trash_name = format!("{now}_{seq}_{file_name}");
    let trash_path = trash_dir.join(trash_name);

    let size = fs::metadata(src)?.len();
    fs::rename(src, &trash_path).map_err(|e| FerroError::TrashFailed {
        message: format!("Atomic rename to trash failed (ensure same volume): {e}"),
    })?;

    let trash_path_str = trash_path.to_string_lossy().to_string();
    db.delete_file_record(file_path)?;
    db.insert_trash_entry(file_path, &trash_path_str, size, now)
}

pub fn restore_from_trash(db: &Database, trash_path: &str) -> Result<String, FerroError> {
    let entry = db
        .take_trash_entry(trash_path)?
        .ok_or_else(|| FerroError::TrashFailed {
            message: format!("Trash entry not found in database: {trash_path}"),
        })?;
    restore_trash_entry(entry)
}

pub fn restore_from_trash_by_id(db: &Database, trash_id: i64) -> Result<String, FerroError> {
    let entry = db
        .take_trash_entry_by_id(trash_id)?
        .ok_or_else(|| FerroError::TrashFailed {
            message: format!("Trash entry id {trash_id} not found in database"),
        })?;
    restore_trash_entry(entry)
}

fn restore_trash_entry(entry: TrashEntry) -> Result<String, FerroError> {
    let src = Path::new(&entry.trash_path);
    if !src.exists() {
        return Err(FerroError::NotFound {
            message: format!("Trash file missing on disk: {}", entry.trash_path),
        });
    }

    let dst = Path::new(&entry.original_path);
    if let Some(parent) = dst.parent() {
        if !parent.as_os_str().is_empty() {
            fs::create_dir_all(parent)?;
        }
    }

    fs::rename(src, dst).map_err(|e| FerroError::TrashFailed {
        message: format!("Failed to restore file from trash: {e}"),
    })?;

    Ok(entry.original_path)
}

pub fn empty_trash(db: &Database) -> Result<u64, FerroError> {
    let entries = db.list_trash_entries()?;
    let mut removed: u64 = 0;
    for entry in entries {
        let p = Path::new(&entry.trash_path);
        if p.exists() {
            if p.is_dir() {
                fs::remove_dir_all(p)?;
            } else {
                fs::remove_file(p)?;
            }
        }
        removed += 1;
    }
    db.clear_trash_entries()?;
    Ok(removed)
}

pub fn batch_rename(
    db: &Database,
    paths: &[String],
    prefix: &str,
    suffix: &str,
    find_text: &str,
    replace_text: &str,
    start_number: i32,
) -> Vec<BatchRenameResult> {
    paths
        .iter()
        .enumerate()
        .map(|(idx, old_path)| {
            let p = Path::new(old_path);
            let is_dir = p.is_dir();
            let file_name = match p.file_name().and_then(|n| n.to_str()) {
                Some(n) => n.to_string(),
                None => {
                    return BatchRenameResult {
                        old_path: old_path.clone(),
                        new_path: String::new(),
                        success: false,
                        error: Some("Invalid file name".to_string()),
                    };
                }
            };

            let (stem, ext_with_dot) = if is_dir {
                (file_name, String::new())
            } else {
                match p.extension().and_then(|e| e.to_str()) {
                    Some(ext) if !ext.is_empty() => {
                        let s = p
                            .file_stem()
                            .and_then(|st| st.to_str())
                            .unwrap_or(&file_name)
                            .to_string();
                        (s, format!(".{ext}"))
                    }
                    _ => (file_name, String::new()),
                }
            };

            let replaced = if find_text.is_empty() {
                stem
            } else {
                stem.replace(find_text, replace_text)
            };

            let num_part = if start_number > 0 {
                format!("_{}", start_number + idx as i32)
            } else {
                String::new()
            };

            let new_name = format!("{prefix}{replaced}{suffix}{num_part}{ext_with_dot}");
            match rename_file(db, old_path, &new_name) {
                Ok(new_path) => BatchRenameResult {
                    old_path: old_path.clone(),
                    new_path,
                    success: true,
                    error: None,
                },
                Err(e) => BatchRenameResult {
                    old_path: old_path.clone(),
                    new_path: String::new(),
                    success: false,
                    error: Some(e.to_string()),
                },
            }
        })
        .collect()
}

pub fn compute_hashes(path: &str) -> Result<FileHashes, FerroError> {
    let target = Path::new(path);
    if !target.exists() || target.is_dir() {
        return Err(FerroError::NotFound {
            message: format!("File not found for hashing: {path}"),
        });
    }

    let mut file = File::open(target)?;
    let mut sha256_hasher = Sha256::new();
    let mut blake3_hasher = blake3::Hasher::new();
    let mut buf = [0u8; IO_BUFFER_SIZE];

    loop {
        let n = file.read(&mut buf)?;
        if n == 0 {
            break;
        }
        sha256_hasher.update(&buf[..n]);
        blake3_hasher.update(&buf[..n]);
    }

    let sha256 = hex::encode(sha256_hasher.finalize());
    let blake3 = hex::encode(blake3_hasher.finalize().as_bytes());
    Ok(FileHashes { sha256, blake3 })
}

fn current_unix_secs() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_secs() as i64)
        .unwrap_or(0)
}
