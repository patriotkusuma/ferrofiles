pub mod archive;
pub mod db;
pub mod dedup;
pub mod error;
pub mod file_ops;
pub mod jni_bridge;
pub mod models;
pub mod scanner;
pub mod thumbnailer;
pub mod vault;

use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::Arc;

use db::Database;
pub use error::FerroError;
pub use models::{
    ArchiveCompressResult, ArchiveEntryInfo, ArchiveExtractResult, ArchiveProgressInfo,
    ArchiveTestResult, BatchRenameResult, CategoryBreakdown, DuplicateFile, DuplicateGroup,
    EngineStats, FileCategory, FileEntry, FileHashes, JunkItem, ScanStats, SmartAlbum,
    SmartAlbumSummary, SortBy, SortOrder, SplitArchiveResult, TrashEntry, VaultEntry,
};
use scanner::ScanConfig;

uniffi::setup_scaffolding!();

#[derive(uniffi::Object)]
pub struct FerroEngine {
    db: Arc<Database>,
    last_scan_duration_ms: AtomicU64,
}

#[uniffi::export]
impl FerroEngine {
    #[uniffi::constructor]
    pub fn new(db_path: String) -> Result<Self, FerroError> {
        let db = Database::open(&db_path)?;
        Ok(Self {
            db: Arc::new(db),
            last_scan_duration_ms: AtomicU64::new(0),
        })
    }

    pub fn schema_version(&self) -> Result<i32, FerroError> {
        self.db.schema_version()
    }

    pub fn scan_directory(
        &self,
        root_path: String,
        incremental: bool,
    ) -> Result<ScanStats, FerroError> {
        let config = ScanConfig {
            incremental,
            include_android_restricted: false,
        };
        let stats = scanner::scan_directory(&self.db, &root_path, &config)?;
        self.last_scan_duration_ms
            .store(stats.duration_ms, Ordering::Relaxed);
        Ok(stats)
    }

    pub fn get_scan_stats(&self) -> Result<EngineStats, FerroError> {
        let duration = self.last_scan_duration_ms.load(Ordering::Relaxed);
        self.db.get_scan_stats(duration)
    }

    pub fn get_category_breakdown(&self) -> Result<CategoryBreakdown, FerroError> {
        self.db.get_category_breakdown()
    }

    pub fn vault_encrypt_file(
        &self,
        src_path: String,
        vault_dir: String,
        key_hex: String,
        delete_source: bool,
    ) -> Result<VaultEntry, FerroError> {
        let entry = vault::vault_encrypt_file(&src_path, &vault_dir, &key_hex, delete_source)?;
        if delete_source {
            let _ = self.db.delete_file_record(&src_path);
        }
        Ok(entry)
    }

    pub fn vault_decrypt_file(
        &self,
        vault_path: String,
        dest_dir: String,
        key_hex: String,
        delete_vault_file: bool,
    ) -> Result<String, FerroError> {
        vault::vault_decrypt_file(&vault_path, &dest_dir, &key_hex, delete_vault_file)
    }

    pub fn vault_list_entries(
        &self,
        vault_dir: String,
        key_hex: String,
    ) -> Result<Vec<VaultEntry>, FerroError> {
        vault::vault_list_entries(&vault_dir, &key_hex)
    }

    pub fn list_directory(
        &self,
        parent_path: String,
        sort_by: SortBy,
        sort_order: SortOrder,
        include_hidden: bool,
        limit: u32,
        offset: u32,
    ) -> Result<Vec<FileEntry>, FerroError> {
        self.db.list_directory(
            &parent_path,
            sort_by,
            sort_order,
            include_hidden,
            limit,
            offset,
        )
    }

    pub fn search_files(
        &self,
        query: String,
        category_filter: Option<FileCategory>,
        limit: u32,
        offset: u32,
    ) -> Result<Vec<FileEntry>, FerroError> {
        self.db.search_fts(&query, category_filter, limit, offset)
    }

    pub fn get_smart_album(
        &self,
        album: SmartAlbum,
        include_nomedia: bool,
        limit: u32,
        offset: u32,
    ) -> Result<Vec<FileEntry>, FerroError> {
        self.db
            .query_smart_album(album, include_nomedia, limit, offset)
    }

    pub fn get_large_files(
        &self,
        min_size_bytes: u64,
        limit: u32,
        offset: u32,
    ) -> Result<Vec<FileEntry>, FerroError> {
        self.db.query_large_files(min_size_bytes, limit, offset)
    }

    pub fn set_favorite(&self, path: String, is_favorite: bool) -> Result<(), FerroError> {
        self.db.set_favorite(&path, is_favorite)
    }

    pub fn find_duplicates(&self, min_size_bytes: u64) -> Result<Vec<DuplicateGroup>, FerroError> {
        dedup::find_duplicates(&self.db, min_size_bytes)
    }

    pub fn remove_paths_from_index(&self, paths: Vec<String>) -> Result<u64, FerroError> {
        self.db.remove_paths(&paths)
    }

    pub fn move_file(&self, src: String, dst: String) -> Result<(), FerroError> {
        file_ops::move_file(&self.db, &src, &dst)
    }

    pub fn copy_file(&self, src: String, dst: String, overwrite: bool) -> Result<(), FerroError> {
        file_ops::copy_file(&src, &dst, overwrite)
    }

    pub fn rename_file(&self, path: String, new_name: String) -> Result<String, FerroError> {
        file_ops::rename_file(&self.db, &path, &new_name)
    }

    pub fn delete_permanent(&self, path: String) -> Result<(), FerroError> {
        file_ops::delete_permanent(&self.db, &path)
    }

    pub fn move_to_trash(
        &self,
        volume_root: String,
        file_path: String,
    ) -> Result<TrashEntry, FerroError> {
        file_ops::move_to_trash(&self.db, &volume_root, &file_path)
    }

    pub fn restore_from_trash(&self, trash_path: String) -> Result<String, FerroError> {
        file_ops::restore_from_trash(&self.db, &trash_path)
    }

    pub fn list_trash(&self) -> Result<Vec<TrashEntry>, FerroError> {
        self.db.list_trash_entries()
    }

    pub fn list_trash_limited(&self, limit: u32) -> Result<Vec<TrashEntry>, FerroError> {
        self.db.list_trash_entries_limited(limit)
    }

    pub fn restore_trash_by_id(&self, trash_id: i64) -> Result<String, FerroError> {
        file_ops::restore_from_trash_by_id(&self.db, trash_id)
    }

    pub fn empty_trash(&self) -> Result<u64, FerroError> {
        file_ops::empty_trash(&self.db)
    }

    pub fn get_timeline_media(
        &self,
        include_nomedia: bool,
        limit: u32,
        offset: u32,
    ) -> Result<Vec<FileEntry>, FerroError> {
        self.db
            .query_timeline_media(include_nomedia, limit, offset)
    }

    pub fn get_smart_album_media(
        &self,
        album: SmartAlbum,
        include_nomedia: bool,
        limit: u32,
        offset: u32,
    ) -> Result<Vec<FileEntry>, FerroError> {
        self.db
            .query_smart_album(album, include_nomedia, limit, offset)
    }

    pub fn get_smart_albums(
        &self,
        include_nomedia: bool,
    ) -> Result<Vec<SmartAlbumSummary>, FerroError> {
        self.db.get_smart_albums(include_nomedia)
    }

    pub fn list_directory_filtered(
        &self,
        parent_path: String,
        sort_by: SortBy,
        sort_order: SortOrder,
        include_hidden: bool,
        category_filter: Option<FileCategory>,
        limit: u32,
        offset: u32,
    ) -> Result<Vec<FileEntry>, FerroError> {
        self.db.list_directory_filtered(
            &parent_path,
            sort_by,
            sort_order,
            include_hidden,
            category_filter,
            limit,
            offset,
        )
    }

    pub fn get_or_create_thumbnail(
        &self,
        file_path: String,
        cache_dir: String,
        max_size_px: u32,
    ) -> Result<String, FerroError> {
        thumbnailer::get_or_create_thumbnail(&file_path, &cache_dir, max_size_px)
    }

    pub fn compress_zip(
        &self,
        paths: Vec<String>,
        dest_zip_path: String,
    ) -> Result<String, FerroError> {
        archive::compress_zip(&paths, &dest_zip_path)
    }

    pub fn extract_zip(&self, zip_path: String, dest_dir: String) -> Result<u64, FerroError> {
        archive::extract_zip(&zip_path, &dest_dir)
    }

    pub fn list_archive_entries(
        &self,
        archive_path: String,
        password: String,
    ) -> Result<Vec<ArchiveEntryInfo>, FerroError> {
        archive::list_archive_entries(&archive_path, &password)
    }

    pub fn extract_archive(
        &self,
        archive_path: String,
        dest_dir: String,
        selected_paths: Vec<String>,
        password: String,
        conflict_mode: String,
    ) -> Result<ArchiveExtractResult, FerroError> {
        archive::extract_archive(
            &archive_path,
            &dest_dir,
            &selected_paths,
            &password,
            &conflict_mode,
        )
    }

    pub fn extract_archive_single_preview(
        &self,
        archive_path: String,
        internal_path: String,
        cache_dir: String,
        password: String,
    ) -> Result<String, FerroError> {
        archive::extract_archive_single_preview(&archive_path, &internal_path, &cache_dir, &password)
    }

    pub fn compress_archive(
        &self,
        paths: Vec<String>,
        dest_path: String,
        format: String,
        level: i32,
        password: String,
    ) -> Result<ArchiveCompressResult, FerroError> {
        archive::compress_archive(&paths, &dest_path, &format, level, &password)
    }

    pub fn test_archive(
        &self,
        archive_path: String,
        password: String,
    ) -> Result<ArchiveTestResult, FerroError> {
        archive::test_archive(&archive_path, &password)
    }

    pub fn find_junk_files(&self, limit: u32) -> Result<Vec<JunkItem>, FerroError> {
        self.db.find_junk_files(limit)
    }

    pub fn batch_rename(
        &self,
        paths: Vec<String>,
        prefix: String,
        suffix: String,
        find_text: String,
        replace_text: String,
        start_number: i32,
    ) -> Vec<BatchRenameResult> {
        file_ops::batch_rename(
            &self.db,
            &paths,
            &prefix,
            &suffix,
            &find_text,
            &replace_text,
            start_number,
        )
    }

    pub fn compute_hashes(&self, path: String) -> Result<FileHashes, FerroError> {
        file_ops::compute_hashes(&path)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::fs::{self, File};
    use std::io::Write;
    use std::sync::Mutex;
    use tempfile::TempDir;

    static JNI_TEST_MUTEX: Mutex<()> = Mutex::new(());

    fn lock_jni_test() -> std::sync::MutexGuard<'static, ()> {
        JNI_TEST_MUTEX.lock().unwrap_or_else(|e| e.into_inner())
    }

    fn setup_engine() -> (TempDir, FerroEngine) {
        let dir = TempDir::new().expect("tempdir");
        let db_path = dir.path().join("ferrofiles_test.db");
        let engine = FerroEngine::new(db_path.to_string_lossy().to_string()).expect("engine init");
        (dir, engine)
    }

    fn write_bytes(path: &std::path::Path, data: &[u8]) {
        if let Some(parent) = path.parent() {
            fs::create_dir_all(parent).expect("create parent");
        }
        let mut f = File::create(path).expect("create file");
        f.write_all(data).expect("write bytes");
    }

    #[test]
    fn test_schema_migration_and_wal() {
        let (_dir, engine) = setup_engine();
        assert_eq!(engine.schema_version().expect("version"), 2);
    }

    #[test]
    fn test_scan_nomedia_zero_byte_and_incremental_rescan() {
        let (dir, engine) = setup_engine();
        let root = dir.path().join("storage");
        fs::create_dir_all(&root).unwrap();

        // Normal files + 0-byte file + hidden dotfile
        write_bytes(&root.join("DCIM/Camera/IMG_001.jpg"), b"jpegdata123");
        write_bytes(&root.join("DCIM/Camera/empty.jpg"), b"");
        write_bytes(&root.join(".secret_config"), b"hidden");

        // .nomedia directory
        write_bytes(&root.join("HiddenAlbum/.nomedia"), b"");
        write_bytes(&root.join("HiddenAlbum/private.png"), b"pngdata");

        let stats1 = engine
            .scan_directory(root.to_string_lossy().to_string(), true)
            .expect("first scan");

        assert!(stats1.files_scanned >= 5);
        assert!(stats1.dirs_scanned >= 3);
        assert_eq!(stats1.nomedia_dirs, 1);
        assert_eq!(stats1.errors, 0);

        // Incremental rescan immediately: unchanged directories should be skipped
        let stats2 = engine
            .scan_directory(root.to_string_lossy().to_string(), true)
            .expect("second scan");
        assert!(stats2.dirs_skipped >= 3);
        assert_eq!(stats2.files_scanned, 0);
    }

    #[test]
    fn test_paginated_listing_and_sorting() {
        let (dir, engine) = setup_engine();
        let root = dir.path().join("browse");
        fs::create_dir_all(root.join("subfolder")).unwrap();

        write_bytes(&root.join("alpha.txt"), b"12345");
        write_bytes(&root.join("beta.pdf"), b"1234567890");
        write_bytes(&root.join("gamma.jpg"), b"12");
        write_bytes(&root.join(".hidden"), b"secret");

        engine
            .scan_directory(root.to_string_lossy().to_string(), false)
            .unwrap();

        let root_str = root.to_string_lossy().to_string();

        // Excluding hidden: subfolder + 3 files = 4 items
        let page1 = engine
            .list_directory(root_str.clone(), SortBy::Name, SortOrder::Asc, false, 2, 0)
            .unwrap();
        assert_eq!(page1.len(), 2);
        assert!(page1[0].is_dir);
        assert_eq!(page1[0].name, "subfolder");
        assert_eq!(page1[1].name, "alpha.txt");

        let page2 = engine
            .list_directory(root_str.clone(), SortBy::Name, SortOrder::Asc, false, 2, 2)
            .unwrap();
        assert_eq!(page2.len(), 2);
        assert_eq!(page2[0].name, "beta.pdf");
        assert_eq!(page2[1].name, "gamma.jpg");

        // Sort by size descending (directory still first, then beta.pdf 10B, alpha.txt 5B, gamma.jpg 2B)
        let by_size = engine
            .list_directory(root_str.clone(), SortBy::Size, SortOrder::Desc, false, 10, 0)
            .unwrap();
        assert_eq!(by_size[1].name, "beta.pdf");
        assert_eq!(by_size[2].name, "alpha.txt");
        assert_eq!(by_size[3].name, "gamma.jpg");

        // Including hidden
        let with_hidden = engine
            .list_directory(root_str, SortBy::Name, SortOrder::Asc, true, 10, 0)
            .unwrap();
        assert_eq!(with_hidden.len(), 5);
    }

    #[test]
    fn test_fts5_instant_search_and_smart_albums() {
        let (dir, engine) = setup_engine();
        let root = dir.path().join("phone");

        write_bytes(&root.join("Download/invoice_2025_acme.pdf"), b"pdfcontent");
        write_bytes(&root.join("DCIM/Camera/vacation_photo.jpg"), b"jpg");
        write_bytes(
            &root.join("Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images/wa_pic.jpg"),
            b"wapic",
        );
        write_bytes(
            &root.join("Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images/Private/.nomedia"),
            b"",
        );
        write_bytes(
            &root.join("Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images/Private/secret.jpg"),
            b"secret",
        );
        write_bytes(&root.join("Pictures/Screenshots/screen_1.png"), b"png");

        engine
            .scan_directory(root.to_string_lossy().to_string(), false)
            .unwrap();

        // FTS5 search
        let res = engine
            .search_files("invoice 2025".to_string(), Some(FileCategory::Document), 20, 0)
            .unwrap();
        assert_eq!(res.len(), 1);
        assert_eq!(res[0].name, "invoice_2025_acme.pdf");

        // Smart Album: Camera
        let cam = engine
            .get_smart_album(SmartAlbum::Camera, false, 20, 0)
            .unwrap();
        assert_eq!(cam.len(), 1);
        assert_eq!(cam[0].name, "vacation_photo.jpg");

        // Smart Album: WhatsAppImages respects .nomedia
        let wa_no_hidden = engine
            .get_smart_album(SmartAlbum::WhatsAppImages, false, 20, 0)
            .unwrap();
        assert_eq!(wa_no_hidden.len(), 1);
        assert_eq!(wa_no_hidden[0].name, "wa_pic.jpg");

        let wa_with_hidden = engine
            .get_smart_album(SmartAlbum::WhatsAppImages, true, 20, 0)
            .unwrap();
        assert_eq!(wa_with_hidden.len(), 2);

        // Smart Album: Screenshots & Downloads
        let shots = engine
            .get_smart_album(SmartAlbum::Screenshots, false, 20, 0)
            .unwrap();
        assert_eq!(shots.len(), 1);

        let dls = engine
            .get_smart_album(SmartAlbum::Downloads, false, 20, 0)
            .unwrap();
        assert_eq!(dls.len(), 1);
    }

    #[test]
    fn test_large_files_and_two_stage_blake3_dedup() {
        let (dir, engine) = setup_engine();
        let root = dir.path().join("dedup_test");

        // Construct >8KB files to exercise both head+tail partial hash and full hash
        let content_a = vec![b'A'; 12_000];
        let mut content_b = content_a.clone();
        // Same head (4KB) and tail (4KB), different middle byte -> passes Stage 2a, caught by Stage 2b!
        content_b[6000] = b'Z';

        // Same size, different head -> caught by Stage 2a
        let content_c = vec![b'C'; 12_000];

        write_bytes(&root.join("a1.bin"), &content_a);
        write_bytes(&root.join("sub/a2.bin"), &content_a);
        write_bytes(&root.join("sub/a3.bin"), &content_a);
        write_bytes(&root.join("b_same_ends.bin"), &content_b);
        write_bytes(&root.join("c_diff.bin"), &content_c);
        write_bytes(&root.join("small.txt"), b"hi");

        engine
            .scan_directory(root.to_string_lossy().to_string(), false)
            .unwrap();

        // Large files >= 10_000 bytes (5 files)
        let large = engine.get_large_files(10_000, 10, 0).unwrap();
        assert_eq!(large.len(), 5);

        // Dedup: only a1.bin, a2.bin, a3.bin should form 1 duplicate group
        let groups = engine.find_duplicates(1).unwrap();
        assert_eq!(groups.len(), 1);
        assert_eq!(groups[0].files.len(), 3);
        assert_eq!(groups[0].file_size, 12_000);
        assert_eq!(groups[0].reclaimable_bytes, 24_000);
    }

    #[test]
    fn test_trash_restore_move_copy_rename_and_hashes() {
        let (dir, engine) = setup_engine();
        let volume_root = dir.path().join("vol");
        let orig_path = volume_root.join("Docs/report.txt");
        let payload = b"FerroFiles test payload";
        write_bytes(&orig_path, payload);

        // Hash verification
        let hashes = engine
            .compute_hashes(orig_path.to_string_lossy().to_string())
            .unwrap();
        assert_eq!(hashes.sha256.len(), 64);
        assert_eq!(hashes.blake3.len(), 64);
        let expected_blake3 = hex::encode(blake3::hash(payload).as_bytes());
        assert_eq!(hashes.blake3, expected_blake3);

        // Move to .ferrofiles_trash
        let trash_entry = engine
            .move_to_trash(
                volume_root.to_string_lossy().to_string(),
                orig_path.to_string_lossy().to_string(),
            )
            .unwrap();
        assert!(!orig_path.exists());
        assert!(std::path::Path::new(&trash_entry.trash_path).exists());
        assert!(trash_entry.trash_path.contains(".ferrofiles_trash"));
        assert_eq!(engine.list_trash().unwrap().len(), 1);

        // Restore from trash
        let restored = engine.restore_from_trash(trash_entry.trash_path).unwrap();
        assert_eq!(restored, orig_path.to_string_lossy().to_string());
        assert!(orig_path.exists());
        assert_eq!(engine.list_trash().unwrap().len(), 0);

        // Copy, Rename, Move, Delete
        let copied_path = volume_root.join("Docs/report_copy.txt");
        engine
            .copy_file(
                orig_path.to_string_lossy().to_string(),
                copied_path.to_string_lossy().to_string(),
                false,
            )
            .unwrap();
        assert!(copied_path.exists());

        let renamed_path = engine
            .rename_file(
                copied_path.to_string_lossy().to_string(),
                "report_renamed.txt".to_string(),
            )
            .unwrap();
        assert!(!copied_path.exists());
        assert!(std::path::Path::new(&renamed_path).exists());

        let moved_path = volume_root.join("Archive/report_moved.txt");
        engine
            .move_file(renamed_path.clone(), moved_path.to_string_lossy().to_string())
            .unwrap();
        assert!(!std::path::Path::new(&renamed_path).exists());
        assert!(moved_path.exists());

        engine
            .delete_permanent(moved_path.to_string_lossy().to_string())
            .unwrap();
        assert!(!moved_path.exists());
    }

    #[test]
    fn test_jni_json_bridge_flow() {
        let _jni_guard = lock_jni_test();
        let dir = TempDir::new().unwrap();
        let db_path = dir.path().join("jni_test.db");
        let root = dir.path().join("data");
        write_bytes(&root.join("notes_2026.md"), b"hello ferrofiles jni");
        write_bytes(&root.join("dup1.bin"), &vec![b'X'; 4096]);
        write_bytes(&root.join("dup2.bin"), &vec![b'X'; 4096]);

        let init_res = jni_bridge::jni_init_engine(db_path.to_string_lossy().to_string());
        assert!(init_res.contains("\"ok\":true"));

        let scan_res = jni_bridge::jni_scan_directory(root.to_string_lossy().to_string());
        assert!(scan_res.contains("\"ok\":true"));
        assert!(scan_res.contains("\"files_scanned\":3"));

        let search_res = jni_bridge::jni_search_fts("notes".to_string(), 10);
        assert!(search_res.contains("\"ok\":true"));
        assert!(search_res.contains("notes_2026.md"));

        let dup_res = jni_bridge::jni_find_duplicates(1024);
        assert!(dup_res.contains("\"ok\":true"));
        assert!(dup_res.contains("\"reclaimable_bytes\":4096"));

        let large_res = jni_bridge::jni_find_large_files(4096, 10);
        assert!(large_res.contains("\"ok\":true"));
        assert!(large_res.contains("dup1.bin"));

        let hash_res =
            jni_bridge::jni_compute_hashes(root.join("notes_2026.md").to_string_lossy().to_string());
        assert!(hash_res.contains("\"ok\":true"));
        assert!(hash_res.contains("\"sha256\""));
        assert!(hash_res.contains("\"blake3\""));
    }

    #[test]
    fn test_webp_thumbnailer_cache_and_corrupt_guard() {
        let dir = TempDir::new().unwrap();
        let img_path = dir.path().join("photo.png");
        let cache_dir = dir.path().join("cache");

        // Create a real 640x480 PNG image
        let img = image::DynamicImage::new_rgb8(640, 480);
        img.save_with_format(&img_path, image::ImageFormat::Png)
            .unwrap();

        let thumb1 = thumbnailer::get_or_create_thumbnail(
            &img_path.to_string_lossy(),
            &cache_dir.to_string_lossy(),
            320,
        )
        .expect("thumbnail created");
        assert!(thumb1.ends_with(".webp"));
        assert!(std::path::Path::new(&thumb1).exists());

        // Verify resized dimensions <= 320
        let decoded = image::open(&thumb1).expect("open webp");
        assert!(decoded.width() <= 320 && decoded.height() <= 320);

        // Cache hit returns identical path
        let thumb2 = thumbnailer::get_or_create_thumbnail(
            &img_path.to_string_lossy(),
            &cache_dir.to_string_lossy(),
            320,
        )
        .expect("cache hit");
        assert_eq!(thumb1, thumb2);

        // 0-byte & corrupt files fail gracefully without panic
        let empty_img = dir.path().join("empty.jpg");
        write_bytes(&empty_img, b"");
        assert!(thumbnailer::get_or_create_thumbnail(
            &empty_img.to_string_lossy(),
            &cache_dir.to_string_lossy(),
            320,
        )
        .is_err());

        let corrupt_img = dir.path().join("corrupt.jpg");
        write_bytes(&corrupt_img, b"not a real jpeg");
        assert!(thumbnailer::get_or_create_thumbnail(
            &corrupt_img.to_string_lossy(),
            &cache_dir.to_string_lossy(),
            320,
        )
        .is_err());
    }

    #[test]
    fn test_zip_compress_extract_and_zip_slip_guard() {
        let dir = TempDir::new().unwrap();
        let src_dir = dir.path().join("src");
        write_bytes(&src_dir.join("hello.txt"), b"hello zip");
        write_bytes(&src_dir.join("nested/doc.md"), b"# Title");

        let zip_path = dir.path().join("bundle.zip");
        archive::compress_zip(
            &[src_dir.to_string_lossy().to_string()],
            &zip_path.to_string_lossy(),
        )
        .expect("compress zip");
        assert!(zip_path.exists());

        let extract_dir = dir.path().join("out");
        let count = archive::extract_zip(
            &zip_path.to_string_lossy(),
            &extract_dir.to_string_lossy(),
        )
        .expect("extract zip");
        assert_eq!(count, 2);
        assert!(extract_dir.join("src/hello.txt").exists());
        assert!(extract_dir.join("src/nested/doc.md").exists());

        // Zip-Slip protection test
        let evil_zip = dir.path().join("evil.zip");
        {
            let f = File::create(&evil_zip).unwrap();
            let mut zw = zip::ZipWriter::new(f);
            let opts = zip::write::SimpleFileOptions::default();
            zw.start_file("../evil.txt", opts).unwrap();
            zw.write_all(b"pwned").unwrap();
            zw.finish().unwrap();
        }
        let evil_out = dir.path().join("evil_out");
        let res = archive::extract_zip(&evil_zip.to_string_lossy(), &evil_out.to_string_lossy());
        assert!(res.is_err());
    }

    #[test]
    fn test_batch_rename_junk_scan_and_batch2_jni_methods() {
        let _jni_guard = lock_jni_test();
        let dir = TempDir::new().unwrap();
        let db_path = dir.path().join("batch2.db");
        let root = dir.path().join("storage");
        let cache_dir = dir.path().join("cache");

        write_bytes(&root.join("DCIM/Camera/img1.png"), b"");
        let real_png = root.join("DCIM/Camera/real.png");
        fs::create_dir_all(real_png.parent().unwrap()).unwrap();
        image::DynamicImage::new_rgb8(200, 100)
            .save_with_format(&real_png, image::ImageFormat::Png)
            .unwrap();

        write_bytes(&root.join("temp.tmp"), b"123");
        write_bytes(&root.join("app.log"), b"logline");
        fs::create_dir_all(root.join("EmptyFolder")).unwrap();

        let p1 = root.join("file_a.txt");
        let p2 = root.join("file_b.txt");
        write_bytes(&p1, b"a");
        write_bytes(&p2, b"b");

        assert!(jni_bridge::jni_init_engine(db_path.to_string_lossy().to_string())
            .contains("\"ok\":true"));
        assert!(jni_bridge::jni_scan_directory(root.to_string_lossy().to_string())
            .contains("\"ok\":true"));

        // Scan stats
        let stats_json = jni_bridge::jni_get_scan_stats();
        assert!(stats_json.contains("\"ok\":true"));
        assert!(stats_json.contains("\"total_files\""));

        // List directory with category filter
        let list_json = jni_bridge::jni_list_directory(
            root.to_string_lossy().to_string(),
            false,
            "name".to_string(),
            "asc".to_string(),
            "all".to_string(),
            50,
            0,
        );
        assert!(list_json.contains("\"ok\":true"));
        assert!(list_json.contains("EmptyFolder"));

        // Timeline & Smart Album
        let timeline_json = jni_bridge::jni_get_timeline_media(20, 0);
        assert!(timeline_json.contains("\"ok\":true"));
        assert!(timeline_json.contains("real.png"));

        let album_json = jni_bridge::jni_get_smart_album_media("camera".to_string(), 20, 0);
        assert!(album_json.contains("\"ok\":true"));
        assert!(album_json.contains("real.png"));

        // Thumbnail via JNI
        let thumb_json = jni_bridge::jni_get_or_create_thumbnail(
            real_png.to_string_lossy().to_string(),
            cache_dir.to_string_lossy().to_string(),
            128,
        );
        assert!(thumb_json.contains("\"ok\":true"));
        assert!(thumb_json.contains(".webp"));

        // Junk files
        let junk_json = jni_bridge::jni_find_junk_files(50);
        assert!(junk_json.contains("\"ok\":true"));
        assert!(junk_json.contains("temp.tmp"));
        assert!(junk_json.contains("EmptyFolder"));

        // Batch rename via JNI
        let paths_json = serde_json::to_string(&vec![
            p1.to_string_lossy().to_string(),
            p2.to_string_lossy().to_string(),
        ])
        .unwrap();
        let rename_json = jni_bridge::jni_batch_rename(
            paths_json,
            "pre_".to_string(),
            "_suf".to_string(),
            "file_".to_string(),
            "doc_".to_string(),
            1,
        );
        assert!(rename_json.contains("\"ok\":true"));
        assert!(root.join("pre_doc_a_suf_1.txt").exists());
        assert!(root.join("pre_doc_b_suf_2.txt").exists());

        // Trash list + restoreTrash(id) via JNI
        let trash_target = root.join("temp.tmp");
        let engine = FerroEngine::new(db_path.to_string_lossy().to_string()).unwrap();
        let trashed = engine
            .move_to_trash(
                root.to_string_lossy().to_string(),
                trash_target.to_string_lossy().to_string(),
            )
            .unwrap();
        let list_trash_json = jni_bridge::jni_list_trash(20);
        assert!(list_trash_json.contains("\"ok\":true"));
        assert!(list_trash_json.contains("temp.tmp"));

        let restore_json = jni_bridge::jni_restore_trash(trashed.id);
        assert!(restore_json.contains("\"ok\":true"));
        assert!(trash_target.exists());
    }

    #[test]
    fn test_category_breakdown_and_xchacha20_vault() {
        let _jni_guard = lock_jni_test();
        let dir = TempDir::new().unwrap();
        let db_path = dir.path().join("batch3.db");
        let root = dir.path().join("files");
        let vault_dir = dir.path().join("vault");
        let restore_dir = dir.path().join("restored");

        write_bytes(&root.join("pic.jpg"), &[1u8; 100]);
        write_bytes(&root.join("clip.mp4"), &[2u8; 250]);
        write_bytes(&root.join("song.mp3"), &[3u8; 50]);
        write_bytes(&root.join("doc.pdf"), &[4u8; 80]);
        write_bytes(&root.join("app.apk"), &[5u8; 120]);
        write_bytes(&root.join("archive.zip"), &[6u8; 40]);
        write_bytes(&root.join("misc.xyz"), &[7u8; 10]);

        let engine = FerroEngine::new(db_path.to_string_lossy().to_string()).unwrap();
        engine
            .scan_directory(root.to_string_lossy().to_string(), false)
            .unwrap();

        let bd = engine.get_category_breakdown().unwrap();
        assert_eq!(bd.image_count, 1);
        assert_eq!(bd.image_bytes, 100);
        assert_eq!(bd.video_count, 1);
        assert_eq!(bd.video_bytes, 250);
        assert_eq!(bd.audio_count, 1);
        assert_eq!(bd.audio_bytes, 50);
        assert_eq!(bd.document_count, 1);
        assert_eq!(bd.document_bytes, 80);
        assert_eq!(bd.archive_apk_count, 2);
        assert_eq!(bd.archive_apk_bytes, 160);
        assert_eq!(bd.other_count, 1);
        assert_eq!(bd.other_bytes, 10);
        assert_eq!(bd.total_files, 7);
        assert_eq!(bd.total_bytes, 650);

        // Vault encrypt -> list -> wrong key fails -> decrypt restores exact bytes
        let secret_file = root.join("secret_note.txt");
        let secret_payload = b"Top Secret FerroFiles Vault Data 2026!";
        write_bytes(&secret_file, secret_payload);

        let key_hex = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef".to_string();
        let wrong_key_hex =
            "fedcba9876543210fedcba9876543210fedcba9876543210fedcba9876543210".to_string();

        let entry = engine
            .vault_encrypt_file(
                secret_file.to_string_lossy().to_string(),
                vault_dir.to_string_lossy().to_string(),
                key_hex.clone(),
                true,
            )
            .unwrap();
        assert!(!secret_file.exists());
        assert!(std::path::Path::new(&entry.vault_path).exists());
        assert_eq!(entry.orig_name, "secret_note.txt");
        assert_eq!(entry.orig_size, secret_payload.len() as u64);

        let listed = engine
            .vault_list_entries(vault_dir.to_string_lossy().to_string(), key_hex.clone())
            .unwrap();
        assert_eq!(listed.len(), 1);
        assert_eq!(listed[0].id, entry.id);

        // Wrong key must fail
        assert!(engine
            .vault_list_entries(vault_dir.to_string_lossy().to_string(), wrong_key_hex.clone())
            .is_err());
        assert!(engine
            .vault_decrypt_file(
                entry.vault_path.clone(),
                restore_dir.to_string_lossy().to_string(),
                wrong_key_hex,
                false,
            )
            .is_err());

        // Correct key restores exact bytes
        let restored_path = engine
            .vault_decrypt_file(
                entry.vault_path,
                restore_dir.to_string_lossy().to_string(),
                key_hex.clone(),
                true,
            )
            .unwrap();
        let restored_bytes = fs::read(&restored_path).unwrap();
        assert_eq!(restored_bytes.as_slice(), secret_payload);
        assert_eq!(
            engine
                .vault_list_entries(vault_dir.to_string_lossy().to_string(), key_hex)
                .unwrap()
                .len(),
            0
        );

        // Batch 3 JNI bridge smoke check
        assert!(jni_bridge::jni_init_engine(db_path.to_string_lossy().to_string())
            .contains("\"ok\":true"));
        let bd_json = jni_bridge::jni_get_category_breakdown();
        assert!(bd_json.contains("\"ok\":true"));
        assert!(bd_json.contains("\"image_bytes\":100"));
        let vlist_json =
            jni_bridge::jni_vault_list_entries(vault_dir.to_string_lossy().to_string(), "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef".to_string());
        assert!(vlist_json.contains("\"ok\":true"));
    }

    #[test]
    fn test_full_archive_zip_7z_tar_gz_and_conflicts() {
        let dir = TempDir::new().unwrap();
        let src = dir.path().join("src");
        let cache = dir.path().join("cache");
        write_bytes(&src.join("a.txt"), b"alpha content");
        write_bytes(&src.join("sub/b.md"), b"# beta markdown");

        let paths = vec![
            src.join("a.txt").to_string_lossy().to_string(),
            src.join("sub").to_string_lossy().to_string(),
        ];

        // 1. Encrypted ZIP (AES-256)
        let enc_zip = dir.path().join("secret.zip");
        let comp_zip = archive::compress_archive(
            &paths,
            &enc_zip.to_string_lossy(),
            "zip",
            9,
            "hunter2",
        )
        .unwrap();
        assert!(comp_zip.archive_size > 0);
        assert_eq!(comp_zip.entry_count, 2);

        let entries = archive::list_archive_entries(&enc_zip.to_string_lossy(), "").unwrap();
        assert!(entries.iter().any(|e| e.internal_path == "a.txt" && e.is_encrypted));

        // Missing password -> PASSWORD_REQUIRED
        let err_no_pw = archive::extract_archive(
            &enc_zip.to_string_lossy(),
            &dir.path().join("out_fail").to_string_lossy(),
            &[],
            "",
            "overwrite",
        )
        .unwrap_err();
        assert!(err_no_pw.to_string().contains("PASSWORD_REQUIRED"));

        // Test & extract with password + single preview
        let test_res = archive::test_archive(&enc_zip.to_string_lossy(), "hunter2").unwrap();
        assert!(test_res.ok);
        assert_eq!(test_res.encrypted_entries, 2);

        let preview = archive::extract_archive_single_preview(
            &enc_zip.to_string_lossy(),
            "sub/b.md",
            &cache.to_string_lossy(),
            "hunter2",
        )
        .unwrap();
        assert_eq!(fs::read_to_string(&preview).unwrap(), "# beta markdown");

        // Selective extract + conflict modes (skip & keep_both)
        let out_zip = dir.path().join("out_zip");
        let r1 = archive::extract_archive(
            &enc_zip.to_string_lossy(),
            &out_zip.to_string_lossy(),
            &["a.txt".to_string()],
            "hunter2",
            "overwrite",
        )
        .unwrap();
        assert_eq!(r1.extracted_files, 1);
        assert!(!out_zip.join("sub/b.md").exists());

        let r_skip = archive::extract_archive(
            &enc_zip.to_string_lossy(),
            &out_zip.to_string_lossy(),
            &["a.txt".to_string()],
            "hunter2",
            "skip",
        )
        .unwrap();
        assert_eq!(r_skip.skipped_files, 1);
        assert_eq!(r_skip.extracted_files, 0);

        let r_keep = archive::extract_archive(
            &enc_zip.to_string_lossy(),
            &out_zip.to_string_lossy(),
            &["a.txt".to_string()],
            "hunter2",
            "keep_both",
        )
        .unwrap();
        assert_eq!(r_keep.extracted_files, 1);
        assert!(out_zip.join("a (1).txt").exists());

        // 2. 7z with AES-256 password
        let enc_7z = dir.path().join("secret.7z");
        let comp_7z = archive::compress_archive(
            &paths,
            &enc_7z.to_string_lossy(),
            "7z",
            6,
            "my7zpass",
        )
        .unwrap();
        assert!(comp_7z.archive_size > 0);
        let list_7z = archive::list_archive_entries(&enc_7z.to_string_lossy(), "my7zpass").unwrap();
        assert_eq!(list_7z.len(), 2);
        let test_7z = archive::test_archive(&enc_7z.to_string_lossy(), "my7zpass").unwrap();
        assert!(test_7z.ok);
        let out_7z = dir.path().join("out_7z");
        let ext_7z = archive::extract_archive(
            &enc_7z.to_string_lossy(),
            &out_7z.to_string_lossy(),
            &[],
            "my7zpass",
            "overwrite",
        )
        .unwrap();
        assert_eq!(ext_7z.extracted_files, 2);
        assert_eq!(
            fs::read_to_string(out_7z.join("a.txt")).unwrap(),
            "alpha content"
        );

        // 3. TAR.GZ
        let tgz = dir.path().join("bundle.tar.gz");
        archive::compress_archive(&paths, &tgz.to_string_lossy(), "tar_gz", 6, "").unwrap();
        let list_tgz = archive::list_archive_entries(&tgz.to_string_lossy(), "").unwrap();
        assert!(list_tgz.iter().any(|e| e.internal_path == "a.txt"));
        let out_tgz = dir.path().join("out_tgz");
        let ext_tgz = archive::extract_archive(
            &tgz.to_string_lossy(),
            &out_tgz.to_string_lossy(),
            &[],
            "",
            "overwrite",
        )
        .unwrap();
        assert_eq!(ext_tgz.extracted_files, 2);

        // 4. Single .gz
        let gz_path = dir.path().join("single.txt.gz");
        {
            let f = File::create(&gz_path).unwrap();
            let mut enc = flate2::write::GzEncoder::new(f, flate2::Compression::default());
            enc.write_all(b"single gzip payload").unwrap();
            enc.finish().unwrap();
        }
        let out_gz = dir.path().join("out_gz");
        archive::extract_archive(&gz_path.to_string_lossy(), &out_gz.to_string_lossy(), &[], "", "overwrite").unwrap();
        assert_eq!(
            fs::read_to_string(out_gz.join("single.txt")).unwrap(),
            "single gzip payload"
        );

        // 5. Batch 4 JNI bridge smoke checks
        let paths_json = serde_json::to_string(&paths).unwrap();
        let jni_tar = dir.path().join("jni.tar");
        assert!(jni_bridge::jni_compress_archive(
            paths_json,
            jni_tar.to_string_lossy().to_string(),
            "tar".to_string(),
            0,
            String::new(),
        )
        .contains("\"ok\":true"));
        assert!(jni_bridge::jni_list_archive_entries(
            jni_tar.to_string_lossy().to_string(),
            String::new(),
        )
        .contains("\"ok\":true"));
        assert!(jni_bridge::jni_test_archive(
            jni_tar.to_string_lossy().to_string(),
            String::new(),
        )
        .contains("\"ok\":true"));
    }

    #[test]
    fn test_split_archive_and_progress_cancel() {
        let dir = TempDir::new().unwrap();
        let src = dir.path().join("src");
        // Write > 4KB incompressible-ish data so split_bytes = 1024 creates multiple parts
        let payload_a: Vec<u8> = (0..3000).map(|i| ((i * 73 + 19) % 251) as u8).collect();
        let payload_b: Vec<u8> = (0..2500).map(|i| ((i * 41 + 7) % 241) as u8).collect();
        write_bytes(&src.join("a.bin"), &payload_a);
        write_bytes(&src.join("b.bin"), &payload_b);

        let paths = vec![
            src.join("a.bin").to_string_lossy().to_string(),
            src.join("b.bin").to_string_lossy().to_string(),
        ];

        let split_base = dir.path().join("split_test.zip");
        let job_id = "job_split_1".to_string();
        let split_res = archive::compress_archive_split(
            &paths,
            &split_base.to_string_lossy(),
            "zip",
            0,
            "",
            1024,
            &job_id,
        )
        .unwrap();

        assert!(split_res.parts.len() >= 2);
        assert!(split_res.parts[0].ends_with(".001"));
        assert!(split_res.parts[1].ends_with(".002"));
        assert!(!split_base.exists());

        let prog = archive::get_archive_progress(&job_id).unwrap();
        assert!(prog.done);
        assert!(!prog.cancelled);
        assert_eq!(prog.processed_entries, 2);

        // List & extract transparently from .001
        let entries = archive::list_archive_entries(&split_res.parts[0], "").unwrap();
        assert_eq!(entries.len(), 2);

        let out_dir = dir.path().join("out_split");
        let ext = archive::extract_archive_job(
            &split_res.parts[0],
            &out_dir.to_string_lossy(),
            &[],
            "",
            "overwrite",
            "job_extract_1",
        )
        .unwrap();
        assert_eq!(ext.extracted_files, 2);
        assert_eq!(fs::read(out_dir.join("a.bin")).unwrap(), payload_a);
        assert_eq!(fs::read(out_dir.join("b.bin")).unwrap(), payload_b);

        // Pre-cancel a job and verify JOB_CANCELLED
        let cancel_job_id = "job_cancelled_1".to_string();
        assert!(archive::cancel_archive_job(&cancel_job_id).unwrap());
        let cancel_err = archive::extract_archive_job(
            &split_res.parts[0],
            &dir.path().join("out_cancel").to_string_lossy(),
            &[],
            "",
            "overwrite",
            &cancel_job_id,
        )
        .unwrap_err();
        assert!(cancel_err.to_string().contains("JOB_CANCELLED"));
    }

    #[test]
    fn test_v1_to_v2_migration_smart_albums_and_cache_prune() {
        let _jni_guard = lock_jni_test();
        let dir = TempDir::new().unwrap();
        let db_path = dir.path().join("v1_upgrade.db");

        // Simulate an existing v1 database before opening FerroEngine
        {
            let conn = rusqlite::Connection::open(&db_path).unwrap();
            conn.execute_batch(
                "CREATE TABLE files (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    parent_path TEXT NOT NULL,
                    name TEXT NOT NULL,
                    path TEXT NOT NULL UNIQUE,
                    is_dir INTEGER NOT NULL,
                    size INTEGER NOT NULL,
                    mtime INTEGER NOT NULL,
                    inode INTEGER NOT NULL,
                    category TEXT NOT NULL,
                    extension TEXT NOT NULL,
                    is_hidden INTEGER NOT NULL,
                    has_nomedia INTEGER NOT NULL,
                    is_favorite INTEGER NOT NULL DEFAULT 0
                );
                CREATE TABLE directories (path TEXT PRIMARY KEY, mtime INTEGER NOT NULL, has_nomedia INTEGER NOT NULL DEFAULT 0);
                CREATE TABLE trash (id INTEGER PRIMARY KEY AUTOINCREMENT, original_path TEXT NOT NULL, trash_path TEXT NOT NULL UNIQUE, size INTEGER NOT NULL, deleted_at INTEGER NOT NULL);
                PRAGMA user_version = 1;",
            )
            .unwrap();
        }

        let engine = FerroEngine::new(db_path.to_string_lossy().to_string()).unwrap();
        assert_eq!(engine.schema_version().unwrap(), 2);

        // Scan media folders and verify get_smart_albums + JNI getSmartAlbums()
        let root = dir.path().join("storage");
        write_bytes(&root.join("DCIM/Camera/cam1.jpg"), b"jpg1");
        write_bytes(&root.join("DCIM/Camera/cam2.mp4"), b"mp4");
        write_bytes(
            &root.join("WhatsApp/Media/WhatsApp Images/wa1.jpg"),
            b"wa1",
        );
        write_bytes(&root.join("Pictures/Screenshots/shot1.png"), b"png1");
        write_bytes(&root.join("Download/dl1.jpg"), b"dl1");

        engine
            .scan_directory(root.to_string_lossy().to_string(), false)
            .unwrap();

        let albums = engine.get_smart_albums(false).unwrap();
        assert_eq!(albums.len(), 4);
        let cam = albums.iter().find(|a| a.id == "camera").unwrap();
        assert_eq!(cam.item_count, 2);
        assert!(cam.cover_path.is_some());

        assert!(jni_bridge::jni_init_engine(db_path.to_string_lossy().to_string())
            .contains("\"ok\":true"));
        let jni_albums = jni_bridge::jni_get_smart_albums();
        assert!(jni_albums.contains("\"ok\":true"));
        assert!(jni_albums.contains("\"wa_images\""));
        assert!(jni_albums.contains("\"screenshots\""));
        assert!(jni_albums.contains("\"downloads\""));

        // Thumbnail cache LRU prune test
        let thumbs_dir = dir.path().join("thumbs_prune");
        fs::create_dir_all(&thumbs_dir).unwrap();
        write_bytes(&thumbs_dir.join("a.webp"), &[1u8; 600]);
        std::thread::sleep(std::time::Duration::from_millis(20));
        write_bytes(&thumbs_dir.join("b.webp"), &[2u8; 600]);
        let evicted = thumbnailer::prune_thumbnail_cache_if_needed(&thumbs_dir, 800).unwrap();
        assert!(evicted >= 1);
        assert!(!thumbs_dir.join("a.webp").exists());
    }

    #[test]
    fn test_dedup_sql_having_filter_and_remove_paths_from_index() {
        let _jni_guard = lock_jni_test();
        let dir = TempDir::new().unwrap();
        let db_path = dir.path().join("clean_opt.db");
        let root = dir.path().join("storage");

        // Unique size file (filtered out by HAVING COUNT(*) > 1)
        write_bytes(&root.join("unique.bin"), &[9u8; 500]);
        // Hidden & .thumbnails/ duplicates (excluded from dedup)
        write_bytes(&root.join(".hidden1.bin"), &[7u8; 400]);
        write_bytes(&root.join(".hidden2.bin"), &[7u8; 400]);
        write_bytes(&root.join(".thumbnails/t1.jpg"), &[8u8; 300]);
        write_bytes(&root.join(".thumbnails/t2.jpg"), &[8u8; 300]);
        // Real duplicates
        let d1 = root.join("doc_dup1.pdf");
        let d2 = root.join("doc_dup2.pdf");
        write_bytes(&d1, &[5u8; 1024]);
        write_bytes(&d2, &[5u8; 1024]);

        assert!(jni_bridge::jni_init_engine(db_path.to_string_lossy().to_string())
            .contains("\"ok\":true"));
        assert!(jni_bridge::jni_scan_directory(root.to_string_lossy().to_string())
            .contains("\"ok\":true"));

        let engine = FerroEngine::new(db_path.to_string_lossy().to_string()).unwrap();
        let candidates = engine.db.get_files_for_dedup(1).unwrap();
        // Only d1 and d2 should be returned by SQL HAVING COUNT(*) > 1
        assert_eq!(candidates.len(), 2);

        // Delete d2 from disk without rescanning -> dedup skips missing file, returns 0 groups
        fs::remove_file(&d2).unwrap();
        assert_eq!(engine.find_duplicates(1).unwrap().len(), 0);

        // removePathsFromIndex prunes d1 and unique.bin from files + files_fts
        let paths_json = serde_json::to_string(&vec![
            d1.to_string_lossy().to_string(),
            root.join("unique.bin").to_string_lossy().to_string(),
        ])
        .unwrap();
        let rm_res = jni_bridge::jni_remove_paths_from_index(paths_json);
        assert!(rm_res.contains("\"ok\":true"));
        assert!(rm_res.contains("\"data\":2"));

        let search_after = jni_bridge::jni_search_fts("doc_dup1".to_string(), 10);
        assert!(search_after.contains("\"data\":[]"));
    }
}
