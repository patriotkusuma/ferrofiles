use serde::{Deserialize, Serialize};

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize, uniffi::Enum)]
pub enum FileCategory {
    Image,
    Video,
    Audio,
    Document,
    Apk,
    Archive,
    Directory,
    Other,
}

impl FileCategory {
    pub fn as_str(&self) -> &'static str {
        match self {
            Self::Image => "image",
            Self::Video => "video",
            Self::Audio => "audio",
            Self::Document => "document",
            Self::Apk => "apk",
            Self::Archive => "archive",
            Self::Directory => "directory",
            Self::Other => "other",
        }
    }

    pub fn from_db_str(s: &str) -> Self {
        match s {
            "image" => Self::Image,
            "video" => Self::Video,
            "audio" => Self::Audio,
            "document" => Self::Document,
            "apk" => Self::Apk,
            "archive" => Self::Archive,
            "directory" => Self::Directory,
            _ => Self::Other,
        }
    }

    pub fn from_extension(ext: &str, is_dir: bool) -> Self {
        if is_dir {
            return Self::Directory;
        }
        match ext.to_ascii_lowercase().as_str() {
            "jpg" | "jpeg" | "png" | "webp" | "gif" | "bmp" | "heic" | "heif" | "dng" | "raw"
            | "cr2" | "nef" | "arw" | "avif" => Self::Image,
            "mp4" | "mkv" | "mov" | "avi" | "webm" | "3gp" | "m4v" | "flv" | "ts" => Self::Video,
            "mp3" | "flac" | "aac" | "ogg" | "opus" | "wav" | "m4a" | "wma" => Self::Audio,
            "pdf" | "doc" | "docx" | "xls" | "xlsx" | "ppt" | "pptx" | "txt" | "md" | "csv"
            | "json" | "xml" | "log" | "rtf" | "odt" => Self::Document,
            "apk" | "apks" | "xapk" => Self::Apk,
            "zip" | "rar" | "7z" | "tar" | "gz" | "bz2" | "xz" | "zst" => Self::Archive,
            _ => Self::Other,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum SortBy {
    Name,
    Size,
    Mtime,
    Type,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum SortOrder {
    Asc,
    Desc,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum SmartAlbum {
    Camera,
    WhatsAppImages,
    WhatsAppVideo,
    Screenshots,
    Downloads,
    Telegram,
    Favorites,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, uniffi::Record)]
pub struct FileEntry {
    pub id: i64,
    pub parent_path: String,
    pub name: String,
    pub path: String,
    pub is_dir: bool,
    pub size: u64,
    pub mtime: i64,
    pub inode: u64,
    pub category: FileCategory,
    pub extension: String,
    pub is_hidden: bool,
    pub has_nomedia: bool,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, uniffi::Record)]
pub struct ScanStats {
    pub files_scanned: u64,
    pub dirs_scanned: u64,
    pub dirs_skipped: u64,
    pub nomedia_dirs: u64,
    pub errors: u64,
    pub duration_ms: u64,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, uniffi::Record)]
pub struct DuplicateFile {
    pub path: String,
    pub size: u64,
    pub mtime: i64,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, uniffi::Record)]
pub struct DuplicateGroup {
    pub hash: String,
    pub file_size: u64,
    pub reclaimable_bytes: u64,
    pub files: Vec<DuplicateFile>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, uniffi::Record)]
pub struct FileHashes {
    pub sha256: String,
    pub blake3: String,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, uniffi::Record)]
pub struct TrashEntry {
    pub id: i64,
    pub original_path: String,
    pub trash_path: String,
    pub size: u64,
    pub deleted_at: i64,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, uniffi::Record)]
pub struct BatchRenameResult {
    pub old_path: String,
    pub new_path: String,
    pub success: bool,
    pub error: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, uniffi::Record)]
pub struct EngineStats {
    pub total_files: u64,
    pub total_dirs: u64,
    pub total_bytes: u64,
    pub duration_ms: u64,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, uniffi::Record)]
pub struct JunkItem {
    pub path: String,
    pub name: String,
    pub size: u64,
    pub is_dir: bool,
    pub reason: String,
}

#[derive(Debug, Clone, PartialEq, Eq, Default, Serialize, Deserialize, uniffi::Record)]
pub struct CategoryBreakdown {
    pub image_bytes: u64,
    pub image_count: u64,
    pub video_bytes: u64,
    pub video_count: u64,
    pub audio_bytes: u64,
    pub audio_count: u64,
    pub document_bytes: u64,
    pub document_count: u64,
    pub archive_apk_bytes: u64,
    pub archive_apk_count: u64,
    pub other_bytes: u64,
    pub other_count: u64,
    pub total_bytes: u64,
    pub total_files: u64,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, uniffi::Record)]
pub struct VaultEntry {
    pub id: String,
    pub orig_name: String,
    pub orig_path: String,
    pub orig_size: u64,
    pub locked_at: i64,
    pub vault_path: String,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, uniffi::Record)]
pub struct ArchiveEntryInfo {
    pub internal_path: String,
    pub name: String,
    pub is_dir: bool,
    pub size: u64,
    pub compressed_size: u64,
    pub is_encrypted: bool,
    pub modified_epoch_sec: i64,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, uniffi::Record)]
pub struct ArchiveExtractResult {
    pub extracted_files: u64,
    pub skipped_files: u64,
    pub total_bytes: u64,
    pub dest_dir: String,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, uniffi::Record)]
pub struct ArchiveCompressResult {
    pub dest_path: String,
    pub archive_size: u64,
    pub entry_count: u64,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, uniffi::Record)]
pub struct ArchiveTestResult {
    pub ok: bool,
    pub tested_entries: u64,
    pub total_bytes: u64,
    pub encrypted_entries: u64,
    pub message: String,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, uniffi::Record)]
pub struct SplitArchiveResult {
    pub parts: Vec<String>,
    pub total_bytes: u64,
    pub entry_count: u64,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, uniffi::Record)]
pub struct ArchiveProgressInfo {
    pub job_id: String,
    pub processed_bytes: u64,
    pub total_bytes: u64,
    pub processed_entries: u64,
    pub total_entries: u64,
    pub current_item: String,
    pub done: bool,
    pub cancelled: bool,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, uniffi::Record)]
pub struct SmartAlbumSummary {
    pub id: String,
    pub title: String,
    pub folder_hint: String,
    pub item_count: u64,
    pub cover_path: Option<String>,
}
