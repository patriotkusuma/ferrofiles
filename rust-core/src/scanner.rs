use std::collections::{HashMap, HashSet};
use std::fs::Metadata;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Arc, Mutex};
use std::time::{Instant, UNIX_EPOCH};

use jwalk::{Parallelism, WalkDir};

use crate::db::Database;
use crate::error::FerroError;
use crate::models::{FileCategory, FileEntry, ScanStats};

#[derive(Debug, Clone)]
pub struct ScanConfig {
    pub incremental: bool,
    pub include_android_restricted: bool,
}

impl Default for ScanConfig {
    fn default() -> Self {
        Self {
            incremental: true,
            include_android_restricted: false,
        }
    }
}

pub fn scan_directory(
    db: &Database,
    root_path: &str,
    config: &ScanConfig,
) -> Result<ScanStats, FerroError> {
    let start = Instant::now();
    let root = Path::new(root_path);
    if !root.exists() || !root.is_dir() {
        return Err(FerroError::InvalidPath {
            message: format!("Root path does not exist or is not a directory: {root_path}"),
        });
    }

    let existing_dirs: Arc<HashMap<String, (i64, bool)>> = if config.incremental {
        Arc::new(db.get_dir_mtimes()?)
    } else {
        Arc::new(HashMap::new())
    };

    let visited_dev_ino: Arc<Mutex<HashSet<(u64, u64)>>> = Arc::new(Mutex::new(HashSet::new()));
    let visited_paths: Arc<Mutex<HashSet<PathBuf>>> = Arc::new(Mutex::new(HashSet::new()));

    let files_scanned = Arc::new(AtomicU64::new(0));
    let dirs_scanned = Arc::new(AtomicU64::new(0));
    let dirs_skipped = Arc::new(AtomicU64::new(0));
    let nomedia_dirs = Arc::new(AtomicU64::new(0));
    let errors = Arc::new(AtomicU64::new(0));

    let collected_files: Arc<Mutex<Vec<FileEntry>>> = Arc::new(Mutex::new(Vec::with_capacity(1024)));
    let collected_dirs: Arc<Mutex<Vec<(String, i64, bool)>>> =
        Arc::new(Mutex::new(Vec::with_capacity(256)));

    let include_restricted = config.include_android_restricted;
    let incremental = config.incremental;

    let existing_dirs_cb = Arc::clone(&existing_dirs);
    let visited_dev_ino_cb = Arc::clone(&visited_dev_ino);
    let visited_paths_cb = Arc::clone(&visited_paths);
    let files_scanned_cb = Arc::clone(&files_scanned);
    let dirs_scanned_cb = Arc::clone(&dirs_scanned);
    let dirs_skipped_cb = Arc::clone(&dirs_skipped);
    let nomedia_dirs_cb = Arc::clone(&nomedia_dirs);
    let errors_cb = Arc::clone(&errors);
    let collected_files_cb = Arc::clone(&collected_files);
    let collected_dirs_cb = Arc::clone(&collected_dirs);

    let walker = WalkDir::new(root)
        .follow_links(false)
        .skip_hidden(false)
        .parallelism(Parallelism::RayonDefaultPool {
            busy_timeout: std::time::Duration::from_secs(1),
        })
        .process_read_dir(move |_depth, dir_path, _read_dir_state, children| {
            let dir_str = dir_path.to_string_lossy().to_string();

            if should_ignore_dir(dir_path, include_restricted) {
                children.clear();
                return;
            }

            // Symlink / hardlink loop guard on directory
            match std::fs::symlink_metadata(dir_path) {
                Ok(meta) => {
                    if !register_visited_dir(
                        dir_path,
                        &meta,
                        &visited_dev_ino_cb,
                        &visited_paths_cb,
                    ) {
                        children.clear();
                        return;
                    }

                    let dir_mtime = metadata_mtime(&meta);
                    let mut has_nomedia = false;
                    for child in children.iter().flatten() {
                        if child.file_name == ".nomedia" {
                            has_nomedia = true;
                            break;
                        }
                    }

                    if has_nomedia {
                        nomedia_dirs_cb.fetch_add(1, Ordering::Relaxed);
                    }

                    // Filter out ignored subdirectories and symlinks before jwalk descends
                    children.retain(|res| match res {
                        Ok(entry) => {
                            if entry.file_type.is_symlink() {
                                return false;
                            }
                            let p = entry.path();
                            if entry.file_type.is_dir() && should_ignore_dir(&p, include_restricted)
                            {
                                return false;
                            }
                            true
                        }
                        Err(_) => {
                            errors_cb.fetch_add(1, Ordering::Relaxed);
                            false
                        }
                    });

                    // Incremental dir_mtime skip: skip re-indexing this directory's direct children
                    // if its mtime and .nomedia status match, while still allowing jwalk to descend
                    // into subdirectories (whose own mtimes may have changed).
                    if incremental {
                        if let Some(&(prev_mtime, prev_nomedia)) = existing_dirs_cb.get(&dir_str) {
                            if prev_mtime == dir_mtime && prev_nomedia == has_nomedia {
                                dirs_skipped_cb.fetch_add(1, Ordering::Relaxed);
                                return;
                            }
                        }
                    }

                    dirs_scanned_cb.fetch_add(1, Ordering::Relaxed);

                    let mut batch_files = Vec::with_capacity(children.len());
                    for entry in children.iter().flatten() {
                        let entry_path = entry.path();
                        let meta = match entry.metadata() {
                            Ok(m) => m,
                            Err(_) => {
                                errors_cb.fetch_add(1, Ordering::Relaxed);
                                continue;
                            }
                        };

                        let is_dir = meta.is_dir();
                        let name = entry.file_name.to_string_lossy().to_string();
                        let path_str = entry_path.to_string_lossy().to_string();
                        let ext = if is_dir {
                            String::new()
                        } else {
                            entry_path
                                .extension()
                                .map(|e| e.to_string_lossy().to_string())
                                .unwrap_or_default()
                        };
                        let category = FileCategory::from_extension(&ext, is_dir);
                        let is_hidden = name.starts_with('.');
                        let size = if is_dir { 0 } else { meta.len() };
                        let mtime = metadata_mtime(&meta);
                        let inode = metadata_inode(&meta);

                        if !is_dir {
                            files_scanned_cb.fetch_add(1, Ordering::Relaxed);
                        }

                        batch_files.push(FileEntry {
                            id: 0,
                            parent_path: dir_str.clone(),
                            name,
                            path: path_str,
                            is_dir,
                            size,
                            mtime,
                            inode,
                            category,
                            extension: ext,
                            is_hidden,
                            has_nomedia,
                        });
                    }

                    if !batch_files.is_empty() {
                        if let Ok(mut guard) = collected_files_cb.lock() {
                            guard.extend(batch_files);
                        }
                    }
                    if let Ok(mut guard) = collected_dirs_cb.lock() {
                        guard.push((dir_str, dir_mtime, has_nomedia));
                    }
                }
                Err(_) => {
                    errors_cb.fetch_add(1, Ordering::Relaxed);
                    children.clear();
                }
            }
        });

    // Drive the parallel iterator to completion
    for res in walker {
        if res.is_err() {
            errors.fetch_add(1, Ordering::Relaxed);
        }
    }

    let files_to_insert = {
        let mut guard = collected_files
            .lock()
            .map_err(|e| FerroError::ScanFailed {
                message: format!("Failed to lock collected files: {e}"),
            })?;
        std::mem::take(&mut *guard)
    };

    let dirs_to_insert = {
        let mut guard = collected_dirs
            .lock()
            .map_err(|e| FerroError::ScanFailed {
                message: format!("Failed to lock collected dirs: {e}"),
            })?;
        std::mem::take(&mut *guard)
    };

    db.batch_upsert_files(&files_to_insert)?;
    db.batch_upsert_directories(&dirs_to_insert)?;

    Ok(ScanStats {
        files_scanned: files_scanned.load(Ordering::Relaxed),
        dirs_scanned: dirs_scanned.load(Ordering::Relaxed),
        dirs_skipped: dirs_skipped.load(Ordering::Relaxed),
        nomedia_dirs: nomedia_dirs.load(Ordering::Relaxed),
        errors: errors.load(Ordering::Relaxed),
        duration_ms: start.elapsed().as_millis() as u64,
    })
}

fn should_ignore_dir(path: &Path, include_android_restricted: bool) -> bool {
    if let Some(name) = path.file_name().and_then(|n| n.to_str()) {
        if name == ".ferrofiles_trash" {
            return true;
        }
    }

    let normalized = path.to_string_lossy().replace('\\', "/");
    if normalized == "/proc"
        || normalized.starts_with("/proc/")
        || normalized == "/sys"
        || normalized.starts_with("/sys/")
        || normalized == "/dev"
        || normalized.starts_with("/dev/")
    {
        return true;
    }

    if !include_android_restricted
        && (normalized.ends_with("/Android/data")
            || normalized.contains("/Android/data/")
            || normalized.ends_with("/Android/obb")
            || normalized.contains("/Android/obb/"))
    {
        return true;
    }

    false
}

fn register_visited_dir(
    path: &Path,
    meta: &Metadata,
    visited_dev_ino: &Arc<Mutex<HashSet<(u64, u64)>>>,
    visited_paths: &Arc<Mutex<HashSet<PathBuf>>>,
) -> bool {
    #[cfg(unix)]
    {
        use std::os::unix::fs::MetadataExt;
        let _ = (path, visited_paths);
        let key = (meta.dev(), meta.ino());
        if let Ok(mut guard) = visited_dev_ino.lock() {
            return guard.insert(key);
        }
        true
    }

    #[cfg(not(unix))]
    {
        let _ = (meta, visited_dev_ino);
        let canonical = path.canonicalize().unwrap_or_else(|_| path.to_path_buf());
        if let Ok(mut guard) = visited_paths.lock() {
            return guard.insert(canonical);
        }
        true
    }
}

fn metadata_mtime(meta: &Metadata) -> i64 {
    meta.modified()
        .ok()
        .and_then(|t| t.duration_since(UNIX_EPOCH).ok())
        .map(|d| d.as_secs() as i64)
        .unwrap_or(0)
}

fn metadata_inode(meta: &Metadata) -> u64 {
    #[cfg(unix)]
    {
        use std::os::unix::fs::MetadataExt;
        meta.ino()
    }
    #[cfg(not(unix))]
    {
        let _ = meta;
        0
    }
}
