use std::collections::HashMap;
use std::fs::File;
use std::io::{Read, Seek, SeekFrom};

use rayon::prelude::*;

use crate::db::Database;
use crate::error::FerroError;
use crate::models::{DuplicateFile, DuplicateGroup, FileEntry};

const PARTIAL_CHUNK_SIZE: usize = 4096;
const FULL_BUFFER_SIZE: usize = 65536;

pub fn find_duplicates(db: &Database, min_size_bytes: u64) -> Result<Vec<DuplicateGroup>, FerroError> {
    let candidates = db.get_files_for_dedup(min_size_bytes)?;

    // Stage 1: Group by file size (skip files no longer on disk)
    let mut size_groups: HashMap<u64, Vec<FileEntry>> = HashMap::new();
    for entry in candidates {
        if std::path::Path::new(&entry.path).exists() {
            size_groups.entry(entry.size).or_default().push(entry);
        }
    }

    let stage1_candidates: Vec<FileEntry> = size_groups
        .into_values()
        .filter(|group| group.len() >= 2)
        .flatten()
        .collect();

    if stage1_candidates.is_empty() {
        return Ok(Vec::new());
    }

    // Stage 2a: Partial BLAKE3 hash (first 4KB + last 4KB) in parallel
    let partial_results: Vec<Option<((u64, [u8; 32]), FileEntry)>> = stage1_candidates
        .into_par_iter()
        .map(|entry| {
            partial_blake3(&entry.path, entry.size)
                .ok()
                .map(|hash| ((entry.size, hash), entry))
        })
        .collect();

    let mut partial_groups: HashMap<(u64, [u8; 32]), Vec<FileEntry>> = HashMap::new();
    for item in partial_results.into_iter().flatten() {
        partial_groups.entry(item.0).or_default().push(item.1);
    }

    let stage2_candidates: Vec<FileEntry> = partial_groups
        .into_values()
        .filter(|group| group.len() >= 2)
        .flatten()
        .collect();

    if stage2_candidates.is_empty() {
        return Ok(Vec::new());
    }

    // Stage 2b: Full BLAKE3 hash in parallel
    let full_results: Vec<Option<((u64, [u8; 32]), FileEntry)>> = stage2_candidates
        .into_par_iter()
        .map(|entry| {
            full_blake3(&entry.path)
                .ok()
                .map(|hash| ((entry.size, hash), entry))
        })
        .collect();

    let mut full_groups: HashMap<(u64, [u8; 32]), Vec<FileEntry>> = HashMap::new();
    for item in full_results.into_iter().flatten() {
        full_groups.entry(item.0).or_default().push(item.1);
    }

    let mut groups: Vec<DuplicateGroup> = full_groups
        .into_iter()
        .filter(|(_, files)| files.len() >= 2)
        .map(|((size, hash), mut files)| {
            files.sort_by(|a, b| a.path.cmp(&b.path));
            let count = files.len() as u64;
            let reclaimable_bytes = size * (count - 1);
            let dup_files = files
                .into_iter()
                .map(|f| DuplicateFile {
                    path: f.path,
                    size: f.size,
                    mtime: f.mtime,
                })
                .collect();

            DuplicateGroup {
                hash: hex::encode(hash),
                file_size: size,
                reclaimable_bytes,
                files: dup_files,
            }
        })
        .collect();

    groups.sort_by(|a, b| b.reclaimable_bytes.cmp(&a.reclaimable_bytes));
    Ok(groups)
}

fn partial_blake3(path: &str, size: u64) -> std::io::Result<[u8; 32]> {
    let mut file = File::open(path)?;
    let mut hasher = blake3::Hasher::new();

    if size <= (PARTIAL_CHUNK_SIZE * 2) as u64 {
        let mut buf = Vec::with_capacity(size as usize);
        file.read_to_end(&mut buf)?;
        hasher.update(&buf);
    } else {
        let mut head = [0u8; PARTIAL_CHUNK_SIZE];
        file.read_exact(&mut head)?;
        hasher.update(&head);

        file.seek(SeekFrom::End(-(PARTIAL_CHUNK_SIZE as i64)))?;
        let mut tail = [0u8; PARTIAL_CHUNK_SIZE];
        file.read_exact(&mut tail)?;
        hasher.update(&tail);
    }

    Ok(*hasher.finalize().as_bytes())
}

fn full_blake3(path: &str) -> std::io::Result<[u8; 32]> {
    let mut file = File::open(path)?;
    let mut hasher = blake3::Hasher::new();
    let mut buf = [0u8; FULL_BUFFER_SIZE];

    loop {
        let n = file.read(&mut buf)?;
        if n == 0 {
            break;
        }
        hasher.update(&buf[..n]);
    }

    Ok(*hasher.finalize().as_bytes())
}
