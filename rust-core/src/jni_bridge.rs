#![allow(non_snake_case)]

use std::sync::{Mutex, OnceLock};

use jni::objects::{JClass, JString};
use jni::sys::{jboolean, jint, jlong, jstring, JNI_TRUE};
use jni::JNIEnv;
use serde::Serialize;

use crate::error::FerroError;
use crate::models::{FileCategory, SmartAlbum, SortBy, SortOrder};
use crate::FerroEngine;

static ENGINE: OnceLock<Mutex<Option<FerroEngine>>> = OnceLock::new();

fn engine_cell() -> &'static Mutex<Option<FerroEngine>> {
    ENGINE.get_or_init(|| Mutex::new(None))
}

#[derive(Serialize)]
struct JsonOk<T: Serialize> {
    ok: bool,
    data: T,
}

#[derive(Serialize)]
struct JsonErr {
    ok: bool,
    error: String,
}

fn to_json_ok<T: Serialize>(data: T) -> String {
    serde_json::to_string(&JsonOk { ok: true, data }).unwrap_or_else(|e| {
        format!(
            r#"{{"ok":false,"error":"Serialization failed: {}"}}"#,
            e.to_string().replace('"', "\\\"")
        )
    })
}

fn to_json_err(err: impl std::fmt::Display) -> String {
    serde_json::to_string(&JsonErr {
        ok: false,
        error: err.to_string(),
    })
    .unwrap_or_else(|_| r#"{"ok":false,"error":"Unknown error"}"#.to_string())
}

fn new_jstring(env: &mut JNIEnv<'_>, text: &str) -> jstring {
    match env.new_string(text) {
        Ok(s) => s.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

fn get_rust_string(env: &mut JNIEnv<'_>, input: JString<'_>) -> Result<String, FerroError> {
    let jstr = env.get_string(&input).map_err(|e| FerroError::InvalidPath {
        message: format!("Failed to read JNI string: {e}"),
    })?;
    Ok(jstr.into())
}

fn with_engine<F, T>(f: F) -> Result<T, FerroError>
where
    F: FnOnce(&FerroEngine) -> Result<T, FerroError>,
{
    let guard = engine_cell().lock().map_err(|e| FerroError::Database {
        message: format!("Engine mutex poisoned: {e}"),
    })?;
    let engine = guard.as_ref().ok_or_else(|| FerroError::Database {
        message: "FerroEngine is not initialized; call initEngine(dbPath) first".to_string(),
    })?;
    f(engine)
}

pub fn jni_init_engine(db_path: String) -> String {
    match FerroEngine::new(db_path) {
        Ok(engine) => match engine_cell().lock() {
            Ok(mut guard) => {
                *guard = Some(engine);
                to_json_ok(true)
            }
            Err(e) => to_json_err(format!("Engine mutex poisoned: {e}")),
        },
        Err(e) => to_json_err(e),
    }
}

pub fn jni_scan_directory(root_path: String) -> String {
    match with_engine(|engine| engine.scan_directory(root_path, true)) {
        Ok(stats) => to_json_ok(stats),
        Err(e) => to_json_err(e),
    }
}

pub fn jni_search_fts(query: String, limit: u32) -> String {
    match with_engine(|engine| engine.search_files(query, None, limit, 0)) {
        Ok(results) => to_json_ok(results),
        Err(e) => to_json_err(e),
    }
}

pub fn jni_find_duplicates(min_size: u64) -> String {
    match with_engine(|engine| engine.find_duplicates(min_size)) {
        Ok(groups) => to_json_ok(groups),
        Err(e) => to_json_err(e),
    }
}

pub fn jni_find_large_files(min_size: u64, limit: u32) -> String {
    match with_engine(|engine| engine.get_large_files(min_size, limit, 0)) {
        Ok(files) => to_json_ok(files),
        Err(e) => to_json_err(e),
    }
}

pub fn jni_compute_hashes(path: String) -> String {
    match crate::file_ops::compute_hashes(&path) {
        Ok(hashes) => to_json_ok(hashes),
        Err(e) => to_json_err(e),
    }
}

fn parse_sort_by(s: &str) -> SortBy {
    match s.trim().to_ascii_lowercase().as_str() {
        "size" => SortBy::Size,
        "mtime" | "date" => SortBy::Mtime,
        "type" | "category" => SortBy::Type,
        _ => SortBy::Name,
    }
}

fn parse_sort_order(s: &str) -> SortOrder {
    match s.trim().to_ascii_lowercase().as_str() {
        "desc" | "descending" => SortOrder::Desc,
        _ => SortOrder::Asc,
    }
}

fn parse_category(s: &str) -> Option<FileCategory> {
    match s.trim().to_ascii_lowercase().as_str() {
        "" | "all" => None,
        "image" | "images" => Some(FileCategory::Image),
        "video" | "videos" => Some(FileCategory::Video),
        "audio" => Some(FileCategory::Audio),
        "document" | "documents" | "doc" | "docs" => Some(FileCategory::Document),
        "apk" => Some(FileCategory::Apk),
        "archive" | "archives" | "zip" => Some(FileCategory::Archive),
        "directory" | "dir" | "folder" => Some(FileCategory::Directory),
        "other" => Some(FileCategory::Other),
        _ => None,
    }
}

fn parse_smart_album(s: &str) -> SmartAlbum {
    match s.trim().to_ascii_lowercase().replace(['-', ' '], "_").as_str() {
        "whatsapp_images" | "whatsappimages" => SmartAlbum::WhatsAppImages,
        "whatsapp_video" | "whatsapp_videos" | "whatsappvideo" => SmartAlbum::WhatsAppVideo,
        "screenshots" | "screenshot" => SmartAlbum::Screenshots,
        "downloads" | "download" => SmartAlbum::Downloads,
        "telegram" => SmartAlbum::Telegram,
        "favorites" | "favorite" => SmartAlbum::Favorites,
        _ => SmartAlbum::Camera,
    }
}

pub fn jni_list_directory(
    parent_path: String,
    show_hidden: bool,
    sort_by: String,
    sort_order: String,
    category: String,
    limit: u32,
    offset: u32,
) -> String {
    let sb = parse_sort_by(&sort_by);
    let so = parse_sort_order(&sort_order);
    let cat = parse_category(&category);
    match with_engine(|engine| {
        engine.list_directory_filtered(parent_path, sb, so, show_hidden, cat, limit, offset)
    }) {
        Ok(entries) => to_json_ok(entries),
        Err(e) => to_json_err(e),
    }
}

pub fn jni_get_timeline_media(limit: u32, offset: u32) -> String {
    match with_engine(|engine| engine.get_timeline_media(false, limit, offset)) {
        Ok(entries) => to_json_ok(entries),
        Err(e) => to_json_err(e),
    }
}

pub fn jni_get_smart_album_media(album: String, limit: u32, offset: u32) -> String {
    let parsed = parse_smart_album(&album);
    match with_engine(|engine| engine.get_smart_album_media(parsed, false, limit, offset)) {
        Ok(entries) => to_json_ok(entries),
        Err(e) => to_json_err(e),
    }
}

pub fn jni_get_smart_albums() -> String {
    match with_engine(|engine| engine.get_smart_albums(false)) {
        Ok(albums) => to_json_ok(albums),
        Err(e) => to_json_err(e),
    }
}

pub fn jni_get_or_create_thumbnail(
    file_path: String,
    cache_dir: String,
    max_size_px: u32,
) -> String {
    match crate::thumbnailer::get_or_create_thumbnail(&file_path, &cache_dir, max_size_px) {
        Ok(path) => to_json_ok(path),
        Err(e) => to_json_err(e),
    }
}

pub fn jni_get_scan_stats() -> String {
    match with_engine(|engine| engine.get_scan_stats()) {
        Ok(stats) => to_json_ok(stats),
        Err(e) => to_json_err(e),
    }
}

pub fn jni_compress_zip(paths_json: String, dest_zip_path: String) -> String {
    let paths: Vec<String> = match serde_json::from_str(&paths_json) {
        Ok(p) => p,
        Err(e) => return to_json_err(format!("Invalid pathsJson: {e}")),
    };
    match crate::archive::compress_zip(&paths, &dest_zip_path) {
        Ok(out) => to_json_ok(out),
        Err(e) => to_json_err(e),
    }
}

pub fn jni_extract_zip(zip_path: String, dest_dir: String) -> String {
    match crate::archive::extract_zip(&zip_path, &dest_dir) {
        Ok(count) => to_json_ok(count),
        Err(e) => to_json_err(e),
    }
}

pub fn jni_list_trash(limit: u32) -> String {
    match with_engine(|engine| engine.list_trash_limited(limit)) {
        Ok(entries) => to_json_ok(entries),
        Err(e) => to_json_err(e),
    }
}

pub fn jni_restore_trash(trash_id: i64) -> String {
    match with_engine(|engine| engine.restore_trash_by_id(trash_id)) {
        Ok(restored_path) => to_json_ok(restored_path),
        Err(e) => to_json_err(e),
    }
}

pub fn jni_find_junk_files(limit: u32) -> String {
    match with_engine(|engine| engine.find_junk_files(limit)) {
        Ok(items) => to_json_ok(items),
        Err(e) => to_json_err(e),
    }
}

pub fn jni_batch_rename(
    paths_json: String,
    prefix: String,
    suffix: String,
    find_text: String,
    replace_text: String,
    start_number: i32,
) -> String {
    let paths: Vec<String> = match serde_json::from_str(&paths_json) {
        Ok(p) => p,
        Err(e) => return to_json_err(format!("Invalid pathsJson: {e}")),
    };
    match with_engine(|engine| {
        Ok(engine.batch_rename(paths, prefix, suffix, find_text, replace_text, start_number))
    }) {
        Ok(results) => to_json_ok(results),
        Err(e) => to_json_err(e),
    }
}

pub fn jni_get_category_breakdown() -> String {
    match with_engine(|engine| engine.get_category_breakdown()) {
        Ok(breakdown) => to_json_ok(breakdown),
        Err(e) => to_json_err(e),
    }
}

pub fn jni_vault_encrypt_file(
    src_path: String,
    vault_dir: String,
    key_hex: String,
    delete_source: bool,
) -> String {
    match with_engine(|engine| {
        engine.vault_encrypt_file(src_path.clone(), vault_dir.clone(), key_hex.clone(), delete_source)
    }) {
        Ok(entry) => to_json_ok(entry),
        Err(FerroError::Database { .. }) => {
            // Allow vault ops even if DB engine is not initialized yet
            match crate::vault::vault_encrypt_file(&src_path, &vault_dir, &key_hex, delete_source) {
                Ok(entry) => to_json_ok(entry),
                Err(e) => to_json_err(e),
            }
        }
        Err(e) => to_json_err(e),
    }
}

pub fn jni_vault_decrypt_file(
    vault_path: String,
    dest_dir: String,
    key_hex: String,
    delete_vault_file: bool,
) -> String {
    match crate::vault::vault_decrypt_file(&vault_path, &dest_dir, &key_hex, delete_vault_file) {
        Ok(restored) => to_json_ok(restored),
        Err(e) => to_json_err(e),
    }
}

pub fn jni_vault_list_entries(vault_dir: String, key_hex: String) -> String {
    match crate::vault::vault_list_entries(&vault_dir, &key_hex) {
        Ok(entries) => to_json_ok(entries),
        Err(e) => to_json_err(e),
    }
}

pub fn jni_list_archive_entries(archive_path: String, password: String) -> String {
    match crate::archive::list_archive_entries(&archive_path, &password) {
        Ok(entries) => to_json_ok(entries),
        Err(e) => to_json_err(e),
    }
}

pub fn jni_extract_archive(
    archive_path: String,
    dest_dir: String,
    selected_paths_json: String,
    password: String,
    conflict_mode: String,
) -> String {
    let selected: Vec<String> = if selected_paths_json.trim().is_empty() {
        Vec::new()
    } else {
        match serde_json::from_str(&selected_paths_json) {
            Ok(p) => p,
            Err(e) => return to_json_err(format!("Invalid selectedPathsJson: {e}")),
        }
    };
    match crate::archive::extract_archive(
        &archive_path,
        &dest_dir,
        &selected,
        &password,
        &conflict_mode,
    ) {
        Ok(res) => to_json_ok(res),
        Err(e) => to_json_err(e),
    }
}

pub fn jni_extract_archive_single_preview(
    archive_path: String,
    internal_path: String,
    cache_dir: String,
    password: String,
) -> String {
    match crate::archive::extract_archive_single_preview(
        &archive_path,
        &internal_path,
        &cache_dir,
        &password,
    ) {
        Ok(path) => to_json_ok(path),
        Err(e) => to_json_err(e),
    }
}

pub fn jni_compress_archive(
    paths_json: String,
    dest_path: String,
    format: String,
    level: i32,
    password: String,
) -> String {
    let paths: Vec<String> = match serde_json::from_str(&paths_json) {
        Ok(p) => p,
        Err(e) => return to_json_err(format!("Invalid pathsJson: {e}")),
    };
    match crate::archive::compress_archive(&paths, &dest_path, &format, level, &password) {
        Ok(res) => to_json_ok(res),
        Err(e) => to_json_err(e),
    }
}

pub fn jni_test_archive(archive_path: String, password: String) -> String {
    match crate::archive::test_archive(&archive_path, &password) {
        Ok(res) => to_json_ok(res),
        Err(e) => to_json_err(e),
    }
}

pub fn jni_compress_archive_split(
    paths_json: String,
    dest_path: String,
    format: String,
    level: i32,
    password: String,
    split_bytes: u64,
    job_id: String,
) -> String {
    let paths: Vec<String> = match serde_json::from_str(&paths_json) {
        Ok(p) => p,
        Err(e) => return to_json_err(format!("Invalid pathsJson: {e}")),
    };
    match crate::archive::compress_archive_split(
        &paths,
        &dest_path,
        &format,
        level,
        &password,
        split_bytes,
        &job_id,
    ) {
        Ok(res) => to_json_ok(res),
        Err(e) => to_json_err(e),
    }
}

pub fn jni_extract_archive_job(
    archive_path: String,
    dest_dir: String,
    selected_paths_json: String,
    password: String,
    conflict_mode: String,
    job_id: String,
) -> String {
    let selected: Vec<String> = if selected_paths_json.trim().is_empty() {
        Vec::new()
    } else {
        match serde_json::from_str(&selected_paths_json) {
            Ok(p) => p,
            Err(e) => return to_json_err(format!("Invalid selectedPathsJson: {e}")),
        }
    };
    match crate::archive::extract_archive_job(
        &archive_path,
        &dest_dir,
        &selected,
        &password,
        &conflict_mode,
        &job_id,
    ) {
        Ok(res) => to_json_ok(res),
        Err(e) => to_json_err(e),
    }
}

pub fn jni_get_archive_progress(job_id: String) -> String {
    match crate::archive::get_archive_progress(&job_id) {
        Ok(info) => to_json_ok(info),
        Err(e) => to_json_err(e),
    }
}

pub fn jni_cancel_archive_job(job_id: String) -> String {
    match crate::archive::cancel_archive_job(&job_id) {
        Ok(cancelled) => to_json_ok(cancelled),
        Err(e) => to_json_err(e),
    }
}

pub fn jni_remove_paths_from_index(paths_json: String) -> String {
    let paths: Vec<String> = match serde_json::from_str(&paths_json) {
        Ok(p) => p,
        Err(e) => return to_json_err(format!("Invalid pathsJson: {e}")),
    };
    match with_engine(|engine| engine.remove_paths_from_index(paths)) {
        Ok(removed) => to_json_ok(removed),
        Err(e) => to_json_err(e),
    }
}

#[no_mangle]
pub extern "system" fn Java_com_ferrofiles_app_core_FerroNative_initEngine(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    db_path: JString<'_>,
) -> jstring {
    let json = match get_rust_string(&mut env, db_path) {
        Ok(path) => jni_init_engine(path),
        Err(e) => to_json_err(e),
    };
    new_jstring(&mut env, &json)
}

#[no_mangle]
pub extern "system" fn Java_com_ferrofiles_app_core_FerroNative_scanDirectory(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    root_path: JString<'_>,
) -> jstring {
    let json = match get_rust_string(&mut env, root_path) {
        Ok(path) => jni_scan_directory(path),
        Err(e) => to_json_err(e),
    };
    new_jstring(&mut env, &json)
}

#[no_mangle]
pub extern "system" fn Java_com_ferrofiles_app_core_FerroNative_searchFts(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    query: JString<'_>,
    limit: jint,
) -> jstring {
    let json = match get_rust_string(&mut env, query) {
        Ok(q) => jni_search_fts(q, limit.max(1) as u32),
        Err(e) => to_json_err(e),
    };
    new_jstring(&mut env, &json)
}

#[no_mangle]
pub extern "system" fn Java_com_ferrofiles_app_core_FerroNative_findDuplicates(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    min_size: jlong,
) -> jstring {
    let json = jni_find_duplicates(min_size.max(0) as u64);
    new_jstring(&mut env, &json)
}

#[no_mangle]
pub extern "system" fn Java_com_ferrofiles_app_core_FerroNative_findLargeFiles(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    min_size: jlong,
    limit: jint,
) -> jstring {
    let json = jni_find_large_files(min_size.max(0) as u64, limit.max(1) as u32);
    new_jstring(&mut env, &json)
}

#[no_mangle]
pub extern "system" fn Java_com_ferrofiles_app_core_FerroNative_computeHashes(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    path: JString<'_>,
) -> jstring {
    let json = match get_rust_string(&mut env, path) {
        Ok(p) => jni_compute_hashes(p),
        Err(e) => to_json_err(e),
    };
    new_jstring(&mut env, &json)
}

#[no_mangle]
pub extern "system" fn Java_com_ferrofiles_app_core_FerroNative_listDirectory(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    parent_path: JString<'_>,
    show_hidden: jboolean,
    sort_by: JString<'_>,
    sort_order: JString<'_>,
    category: JString<'_>,
    limit: jint,
    offset: jint,
) -> jstring {
    let json = match (
        get_rust_string(&mut env, parent_path),
        get_rust_string(&mut env, sort_by),
        get_rust_string(&mut env, sort_order),
        get_rust_string(&mut env, category),
    ) {
        (Ok(pp), Ok(sb), Ok(so), Ok(cat)) => jni_list_directory(
            pp,
            show_hidden == JNI_TRUE,
            sb,
            so,
            cat,
            limit.max(1) as u32,
            offset.max(0) as u32,
        ),
        (Err(e), _, _, _) | (_, Err(e), _, _) | (_, _, Err(e), _) | (_, _, _, Err(e)) => {
            to_json_err(e)
        }
    };
    new_jstring(&mut env, &json)
}

#[no_mangle]
pub extern "system" fn Java_com_ferrofiles_app_core_FerroNative_getTimelineMedia(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    limit: jint,
    offset: jint,
) -> jstring {
    let json = jni_get_timeline_media(limit.max(1) as u32, offset.max(0) as u32);
    new_jstring(&mut env, &json)
}

#[no_mangle]
pub extern "system" fn Java_com_ferrofiles_app_core_FerroNative_getSmartAlbumMedia(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    album: JString<'_>,
    limit: jint,
    offset: jint,
) -> jstring {
    let json = match get_rust_string(&mut env, album) {
        Ok(a) => jni_get_smart_album_media(a, limit.max(1) as u32, offset.max(0) as u32),
        Err(e) => to_json_err(e),
    };
    new_jstring(&mut env, &json)
}

#[no_mangle]
pub extern "system" fn Java_com_ferrofiles_app_core_FerroNative_getSmartAlbums(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
) -> jstring {
    let json = jni_get_smart_albums();
    new_jstring(&mut env, &json)
}

#[no_mangle]
pub extern "system" fn Java_com_ferrofiles_app_core_FerroNative_getOrCreateThumbnail(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    file_path: JString<'_>,
    cache_dir: JString<'_>,
    max_size_px: jint,
) -> jstring {
    let json = match (
        get_rust_string(&mut env, file_path),
        get_rust_string(&mut env, cache_dir),
    ) {
        (Ok(fp), Ok(cd)) => jni_get_or_create_thumbnail(fp, cd, max_size_px.max(32) as u32),
        (Err(e), _) | (_, Err(e)) => to_json_err(e),
    };
    new_jstring(&mut env, &json)
}

#[no_mangle]
pub extern "system" fn Java_com_ferrofiles_app_core_FerroNative_getScanStats(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
) -> jstring {
    let json = jni_get_scan_stats();
    new_jstring(&mut env, &json)
}

#[no_mangle]
pub extern "system" fn Java_com_ferrofiles_app_core_FerroNative_compressZip(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    paths_json: JString<'_>,
    dest_zip_path: JString<'_>,
) -> jstring {
    let json = match (
        get_rust_string(&mut env, paths_json),
        get_rust_string(&mut env, dest_zip_path),
    ) {
        (Ok(pj), Ok(dz)) => jni_compress_zip(pj, dz),
        (Err(e), _) | (_, Err(e)) => to_json_err(e),
    };
    new_jstring(&mut env, &json)
}

#[no_mangle]
pub extern "system" fn Java_com_ferrofiles_app_core_FerroNative_extractZip(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    zip_path: JString<'_>,
    dest_dir: JString<'_>,
) -> jstring {
    let json = match (
        get_rust_string(&mut env, zip_path),
        get_rust_string(&mut env, dest_dir),
    ) {
        (Ok(zp), Ok(dd)) => jni_extract_zip(zp, dd),
        (Err(e), _) | (_, Err(e)) => to_json_err(e),
    };
    new_jstring(&mut env, &json)
}

#[no_mangle]
pub extern "system" fn Java_com_ferrofiles_app_core_FerroNative_listTrash(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    limit: jint,
) -> jstring {
    let json = jni_list_trash(limit.max(1) as u32);
    new_jstring(&mut env, &json)
}

#[no_mangle]
pub extern "system" fn Java_com_ferrofiles_app_core_FerroNative_restoreTrash(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    trash_id: jlong,
) -> jstring {
    let json = jni_restore_trash(trash_id);
    new_jstring(&mut env, &json)
}

#[no_mangle]
pub extern "system" fn Java_com_ferrofiles_app_core_FerroNative_findJunkFiles(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    limit: jint,
) -> jstring {
    let json = jni_find_junk_files(limit.max(1) as u32);
    new_jstring(&mut env, &json)
}

#[no_mangle]
pub extern "system" fn Java_com_ferrofiles_app_core_FerroNative_batchRename(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    paths_json: JString<'_>,
    prefix: JString<'_>,
    suffix: JString<'_>,
    find_text: JString<'_>,
    replace_text: JString<'_>,
    start_number: jint,
) -> jstring {
    let json = match (
        get_rust_string(&mut env, paths_json),
        get_rust_string(&mut env, prefix),
        get_rust_string(&mut env, suffix),
        get_rust_string(&mut env, find_text),
        get_rust_string(&mut env, replace_text),
    ) {
        (Ok(pj), Ok(pr), Ok(su), Ok(ft), Ok(rt)) => {
            jni_batch_rename(pj, pr, su, ft, rt, start_number)
        }
        (Err(e), _, _, _, _)
        | (_, Err(e), _, _, _)
        | (_, _, Err(e), _, _)
        | (_, _, _, Err(e), _)
        | (_, _, _, _, Err(e)) => to_json_err(e),
    };
    new_jstring(&mut env, &json)
}

#[no_mangle]
pub extern "system" fn Java_com_ferrofiles_app_core_FerroNative_getCategoryBreakdown(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
) -> jstring {
    let json = jni_get_category_breakdown();
    new_jstring(&mut env, &json)
}

#[no_mangle]
pub extern "system" fn Java_com_ferrofiles_app_core_FerroNative_vaultEncryptFile(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    src_path: JString<'_>,
    vault_dir: JString<'_>,
    key_hex: JString<'_>,
    delete_source: jboolean,
) -> jstring {
    let json = match (
        get_rust_string(&mut env, src_path),
        get_rust_string(&mut env, vault_dir),
        get_rust_string(&mut env, key_hex),
    ) {
        (Ok(sp), Ok(vd), Ok(kh)) => jni_vault_encrypt_file(sp, vd, kh, delete_source == JNI_TRUE),
        (Err(e), _, _) | (_, Err(e), _) | (_, _, Err(e)) => to_json_err(e),
    };
    new_jstring(&mut env, &json)
}

#[no_mangle]
pub extern "system" fn Java_com_ferrofiles_app_core_FerroNative_vaultDecryptFile(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    vault_path: JString<'_>,
    dest_dir: JString<'_>,
    key_hex: JString<'_>,
    delete_vault_file: jboolean,
) -> jstring {
    let json = match (
        get_rust_string(&mut env, vault_path),
        get_rust_string(&mut env, dest_dir),
        get_rust_string(&mut env, key_hex),
    ) {
        (Ok(vp), Ok(dd), Ok(kh)) => {
            jni_vault_decrypt_file(vp, dd, kh, delete_vault_file == JNI_TRUE)
        }
        (Err(e), _, _) | (_, Err(e), _) | (_, _, Err(e)) => to_json_err(e),
    };
    new_jstring(&mut env, &json)
}

#[no_mangle]
pub extern "system" fn Java_com_ferrofiles_app_core_FerroNative_vaultListEntries(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    vault_dir: JString<'_>,
    key_hex: JString<'_>,
) -> jstring {
    let json = match (
        get_rust_string(&mut env, vault_dir),
        get_rust_string(&mut env, key_hex),
    ) {
        (Ok(vd), Ok(kh)) => jni_vault_list_entries(vd, kh),
        (Err(e), _) | (_, Err(e)) => to_json_err(e),
    };
    new_jstring(&mut env, &json)
}

#[no_mangle]
pub extern "system" fn Java_com_ferrofiles_app_core_FerroNative_listArchiveEntries(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    archive_path: JString<'_>,
    password: JString<'_>,
) -> jstring {
    let json = match (
        get_rust_string(&mut env, archive_path),
        get_rust_string(&mut env, password),
    ) {
        (Ok(ap), Ok(pw)) => jni_list_archive_entries(ap, pw),
        (Err(e), _) | (_, Err(e)) => to_json_err(e),
    };
    new_jstring(&mut env, &json)
}

#[no_mangle]
pub extern "system" fn Java_com_ferrofiles_app_core_FerroNative_extractArchive(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    archive_path: JString<'_>,
    dest_dir: JString<'_>,
    selected_paths_json: JString<'_>,
    password: JString<'_>,
    conflict_mode: JString<'_>,
) -> jstring {
    let json = match (
        get_rust_string(&mut env, archive_path),
        get_rust_string(&mut env, dest_dir),
        get_rust_string(&mut env, selected_paths_json),
        get_rust_string(&mut env, password),
        get_rust_string(&mut env, conflict_mode),
    ) {
        (Ok(ap), Ok(dd), Ok(sp), Ok(pw), Ok(cm)) => jni_extract_archive(ap, dd, sp, pw, cm),
        (Err(e), _, _, _, _)
        | (_, Err(e), _, _, _)
        | (_, _, Err(e), _, _)
        | (_, _, _, Err(e), _)
        | (_, _, _, _, Err(e)) => to_json_err(e),
    };
    new_jstring(&mut env, &json)
}

#[no_mangle]
pub extern "system" fn Java_com_ferrofiles_app_core_FerroNative_extractArchiveSinglePreview(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    archive_path: JString<'_>,
    internal_path: JString<'_>,
    cache_dir: JString<'_>,
    password: JString<'_>,
) -> jstring {
    let json = match (
        get_rust_string(&mut env, archive_path),
        get_rust_string(&mut env, internal_path),
        get_rust_string(&mut env, cache_dir),
        get_rust_string(&mut env, password),
    ) {
        (Ok(ap), Ok(ip), Ok(cd), Ok(pw)) => jni_extract_archive_single_preview(ap, ip, cd, pw),
        (Err(e), _, _, _)
        | (_, Err(e), _, _)
        | (_, _, Err(e), _)
        | (_, _, _, Err(e)) => to_json_err(e),
    };
    new_jstring(&mut env, &json)
}

#[no_mangle]
pub extern "system" fn Java_com_ferrofiles_app_core_FerroNative_compressArchive(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    paths_json: JString<'_>,
    dest_path: JString<'_>,
    format: JString<'_>,
    level: jint,
    password: JString<'_>,
) -> jstring {
    let json = match (
        get_rust_string(&mut env, paths_json),
        get_rust_string(&mut env, dest_path),
        get_rust_string(&mut env, format),
        get_rust_string(&mut env, password),
    ) {
        (Ok(pj), Ok(dp), Ok(fmt), Ok(pw)) => jni_compress_archive(pj, dp, fmt, level, pw),
        (Err(e), _, _, _)
        | (_, Err(e), _, _)
        | (_, _, Err(e), _)
        | (_, _, _, Err(e)) => to_json_err(e),
    };
    new_jstring(&mut env, &json)
}

#[no_mangle]
pub extern "system" fn Java_com_ferrofiles_app_core_FerroNative_testArchive(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    archive_path: JString<'_>,
    password: JString<'_>,
) -> jstring {
    let json = match (
        get_rust_string(&mut env, archive_path),
        get_rust_string(&mut env, password),
    ) {
        (Ok(ap), Ok(pw)) => jni_test_archive(ap, pw),
        (Err(e), _) | (_, Err(e)) => to_json_err(e),
    };
    new_jstring(&mut env, &json)
}

#[no_mangle]
pub extern "system" fn Java_com_ferrofiles_app_core_FerroNative_compressArchiveSplit(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    paths_json: JString<'_>,
    dest_path: JString<'_>,
    format: JString<'_>,
    level: jint,
    password: JString<'_>,
    split_bytes: jlong,
    job_id: JString<'_>,
) -> jstring {
    let json = match (
        get_rust_string(&mut env, paths_json),
        get_rust_string(&mut env, dest_path),
        get_rust_string(&mut env, format),
        get_rust_string(&mut env, password),
        get_rust_string(&mut env, job_id),
    ) {
        (Ok(pj), Ok(dp), Ok(fmt), Ok(pw), Ok(jid)) => {
            jni_compress_archive_split(pj, dp, fmt, level, pw, split_bytes.max(0) as u64, jid)
        }
        (Err(e), _, _, _, _)
        | (_, Err(e), _, _, _)
        | (_, _, Err(e), _, _)
        | (_, _, _, Err(e), _)
        | (_, _, _, _, Err(e)) => to_json_err(e),
    };
    new_jstring(&mut env, &json)
}

#[no_mangle]
pub extern "system" fn Java_com_ferrofiles_app_core_FerroNative_extractArchiveJob(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    archive_path: JString<'_>,
    dest_dir: JString<'_>,
    selected_paths_json: JString<'_>,
    password: JString<'_>,
    conflict_mode: JString<'_>,
    job_id: JString<'_>,
) -> jstring {
    let json = match (
        get_rust_string(&mut env, archive_path),
        get_rust_string(&mut env, dest_dir),
        get_rust_string(&mut env, selected_paths_json),
        get_rust_string(&mut env, password),
        get_rust_string(&mut env, conflict_mode),
        get_rust_string(&mut env, job_id),
    ) {
        (Ok(ap), Ok(dd), Ok(sp), Ok(pw), Ok(cm), Ok(jid)) => {
            jni_extract_archive_job(ap, dd, sp, pw, cm, jid)
        }
        (Err(e), _, _, _, _, _)
        | (_, Err(e), _, _, _, _)
        | (_, _, Err(e), _, _, _)
        | (_, _, _, Err(e), _, _)
        | (_, _, _, _, Err(e), _)
        | (_, _, _, _, _, Err(e)) => to_json_err(e),
    };
    new_jstring(&mut env, &json)
}

#[no_mangle]
pub extern "system" fn Java_com_ferrofiles_app_core_FerroNative_getArchiveProgress(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    job_id: JString<'_>,
) -> jstring {
    let json = match get_rust_string(&mut env, job_id) {
        Ok(jid) => jni_get_archive_progress(jid),
        Err(e) => to_json_err(e),
    };
    new_jstring(&mut env, &json)
}

#[no_mangle]
pub extern "system" fn Java_com_ferrofiles_app_core_FerroNative_cancelArchiveJob(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    job_id: JString<'_>,
) -> jstring {
    let json = match get_rust_string(&mut env, job_id) {
        Ok(jid) => jni_cancel_archive_job(jid),
        Err(e) => to_json_err(e),
    };
    new_jstring(&mut env, &json)
}

#[no_mangle]
pub extern "system" fn Java_com_ferrofiles_app_core_FerroNative_removePathsFromIndex(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    paths_json: JString<'_>,
) -> jstring {
    let json = match get_rust_string(&mut env, paths_json) {
        Ok(pj) => jni_remove_paths_from_index(pj),
        Err(e) => to_json_err(e),
    };
    new_jstring(&mut env, &json)
}
