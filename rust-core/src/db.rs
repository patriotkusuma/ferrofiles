use std::collections::HashMap;
use std::path::Path;
use std::sync::Mutex;

use rusqlite::{params, Connection, OptionalExtension};

use crate::error::FerroError;
use crate::models::{
    CategoryBreakdown, EngineStats, FileCategory, FileEntry, JunkItem, SmartAlbum,
    SmartAlbumSummary, SortBy, SortOrder, TrashEntry,
};

const CURRENT_SCHEMA_VERSION: i32 = 2;

pub struct Database {
    conn: Mutex<Connection>,
}

impl Database {
    pub fn open(db_path: &str) -> Result<Self, FerroError> {
        if let Some(parent) = Path::new(db_path).parent() {
            if !parent.as_os_str().is_empty() {
                std::fs::create_dir_all(parent)?;
            }
        }

        let mut conn = Connection::open(db_path)?;
        Self::configure_pragmas(&conn)?;
        Self::run_migrations(&mut conn)?;

        Ok(Self {
            conn: Mutex::new(conn),
        })
    }

    fn configure_pragmas(conn: &Connection) -> Result<(), FerroError> {
        conn.query_row("PRAGMA journal_mode = WAL", [], |_| Ok(()))?;
        conn.pragma_update(None, "synchronous", "NORMAL")?;
        conn.pragma_update(None, "foreign_keys", "ON")?;
        conn.pragma_update(None, "temp_store", "MEMORY")?;
        conn.pragma_update(None, "cache_size", -16000)?;
        Ok(())
    }

    fn run_migrations(conn: &mut Connection) -> Result<(), FerroError> {
        let version: i32 = conn.query_row("PRAGMA user_version", [], |row| row.get(0))?;
        if version >= CURRENT_SCHEMA_VERSION {
            return Ok(());
        }

        let tx = conn.transaction()?;
        if version < 1 {
            tx.execute_batch(
                "CREATE TABLE IF NOT EXISTS files (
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

                CREATE INDEX IF NOT EXISTS idx_files_parent ON files(parent_path);
                CREATE INDEX IF NOT EXISTS idx_files_size ON files(size);
                CREATE INDEX IF NOT EXISTS idx_files_category ON files(category);
                CREATE INDEX IF NOT EXISTS idx_files_mtime ON files(mtime);

                CREATE TABLE IF NOT EXISTS directories (
                    path TEXT PRIMARY KEY,
                    mtime INTEGER NOT NULL,
                    has_nomedia INTEGER NOT NULL DEFAULT 0
                );

                CREATE TABLE IF NOT EXISTS trash (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    original_path TEXT NOT NULL,
                    trash_path TEXT NOT NULL UNIQUE,
                    size INTEGER NOT NULL,
                    deleted_at INTEGER NOT NULL
                );

                CREATE VIRTUAL TABLE IF NOT EXISTS files_fts USING fts5(
                    name,
                    path,
                    content='files',
                    content_rowid='id',
                    tokenize='unicode61'
                );

                CREATE TRIGGER IF NOT EXISTS files_ai AFTER INSERT ON files BEGIN
                    INSERT INTO files_fts(rowid, name, path) VALUES (new.id, new.name, new.path);
                END;

                CREATE TRIGGER IF NOT EXISTS files_ad AFTER DELETE ON files BEGIN
                    INSERT INTO files_fts(files_fts, rowid, name, path) VALUES ('delete', old.id, old.name, old.path);
                END;

                CREATE TRIGGER IF NOT EXISTS files_au AFTER UPDATE ON files BEGIN
                    INSERT INTO files_fts(files_fts, rowid, name, path) VALUES ('delete', old.id, old.name, old.path);
                    INSERT INTO files_fts(rowid, name, path) VALUES (new.id, new.name, new.path);
                END;

                PRAGMA user_version = 1;",
            )?;
        }
        if version < 2 {
            tx.execute_batch(
                "CREATE INDEX IF NOT EXISTS idx_files_gallery
                 ON files(is_dir, has_nomedia, category, mtime DESC);

                 PRAGMA user_version = 2;",
            )?;
        }
        tx.commit()?;
        Ok(())
    }

    pub fn schema_version(&self) -> Result<i32, FerroError> {
        let conn = self.lock_conn()?;
        let version: i32 = conn.query_row("PRAGMA user_version", [], |row| row.get(0))?;
        Ok(version)
    }

    pub fn batch_upsert_files(&self, entries: &[FileEntry]) -> Result<(), FerroError> {
        if entries.is_empty() {
            return Ok(());
        }
        let mut conn = self.lock_conn()?;
        let tx = conn.transaction()?;
        {
            let mut stmt = tx.prepare_cached(
                "INSERT INTO files (
                    parent_path, name, path, is_dir, size, mtime, inode,
                    category, extension, is_hidden, has_nomedia
                ) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11)
                ON CONFLICT(path) DO UPDATE SET
                    parent_path = excluded.parent_path,
                    name = excluded.name,
                    is_dir = excluded.is_dir,
                    size = excluded.size,
                    mtime = excluded.mtime,
                    inode = excluded.inode,
                    category = excluded.category,
                    extension = excluded.extension,
                    is_hidden = excluded.is_hidden,
                    has_nomedia = excluded.has_nomedia",
            )?;

            for e in entries {
                stmt.execute(params![
                    e.parent_path,
                    e.name,
                    e.path,
                    e.is_dir as i32,
                    e.size as i64,
                    e.mtime,
                    e.inode as i64,
                    e.category.as_str(),
                    e.extension,
                    e.is_hidden as i32,
                    e.has_nomedia as i32,
                ])?;
            }
        }
        tx.commit()?;
        Ok(())
    }

    pub fn batch_upsert_directories(&self, dirs: &[(String, i64, bool)]) -> Result<(), FerroError> {
        if dirs.is_empty() {
            return Ok(());
        }
        let mut conn = self.lock_conn()?;
        let tx = conn.transaction()?;
        {
            let mut stmt = tx.prepare_cached(
                "INSERT INTO directories (path, mtime, has_nomedia)
                 VALUES (?1, ?2, ?3)
                 ON CONFLICT(path) DO UPDATE SET
                    mtime = excluded.mtime,
                    has_nomedia = excluded.has_nomedia",
            )?;
            for (path, mtime, has_nomedia) in dirs {
                stmt.execute(params![path, mtime, *has_nomedia as i32])?;
            }
        }
        tx.commit()?;
        Ok(())
    }

    pub fn get_dir_mtimes(&self) -> Result<HashMap<String, (i64, bool)>, FerroError> {
        let conn = self.lock_conn()?;
        let mut stmt = conn.prepare("SELECT path, mtime, has_nomedia FROM directories")?;
        let rows = stmt.query_map([], |row| {
            let path: String = row.get(0)?;
            let mtime: i64 = row.get(1)?;
            let has_nomedia: i32 = row.get(2)?;
            Ok((path, (mtime, has_nomedia != 0)))
        })?;

        let mut map = HashMap::new();
        for row in rows {
            let (path, val) = row?;
            map.insert(path, val);
        }
        Ok(map)
    }

    pub fn list_directory(
        &self,
        parent_path: &str,
        sort_by: SortBy,
        sort_order: SortOrder,
        include_hidden: bool,
        limit: u32,
        offset: u32,
    ) -> Result<Vec<FileEntry>, FerroError> {
        self.list_directory_filtered(
            parent_path,
            sort_by,
            sort_order,
            include_hidden,
            None,
            limit,
            offset,
        )
    }

    pub fn list_directory_filtered(
        &self,
        parent_path: &str,
        sort_by: SortBy,
        sort_order: SortOrder,
        include_hidden: bool,
        category_filter: Option<FileCategory>,
        limit: u32,
        offset: u32,
    ) -> Result<Vec<FileEntry>, FerroError> {
        let conn = self.lock_conn()?;
        let dir_dir = match sort_order {
            SortOrder::Asc => "ASC",
            SortOrder::Desc => "DESC",
        };
        let order_clause = match sort_by {
            SortBy::Name => format!("is_dir DESC, LOWER(name) {dir_dir}"),
            SortBy::Size => format!("is_dir DESC, size {dir_dir}, LOWER(name) ASC"),
            SortBy::Mtime => format!("is_dir DESC, mtime {dir_dir}, LOWER(name) ASC"),
            SortBy::Type => format!(
                "is_dir DESC, category {dir_dir}, LOWER(extension) {dir_dir}, LOWER(name) ASC"
            ),
        };

        let hidden_filter = if include_hidden {
            ""
        } else {
            "AND is_hidden = 0"
        };

        if let Some(cat) = category_filter {
            let sql = format!(
                "SELECT id, parent_path, name, path, is_dir, size, mtime, inode, category, extension, is_hidden, has_nomedia
                 FROM files
                 WHERE parent_path = ?1 {hidden_filter} AND (is_dir = 1 OR category = ?2)
                 ORDER BY {order_clause}
                 LIMIT ?3 OFFSET ?4"
            );
            let mut stmt = conn.prepare(&sql)?;
            let rows = stmt.query_map(
                params![parent_path, cat.as_str(), limit as i64, offset as i64],
                map_file_row,
            )?;
            collect_rows(rows)
        } else {
            let sql = format!(
                "SELECT id, parent_path, name, path, is_dir, size, mtime, inode, category, extension, is_hidden, has_nomedia
                 FROM files
                 WHERE parent_path = ?1 {hidden_filter}
                 ORDER BY {order_clause}
                 LIMIT ?2 OFFSET ?3"
            );
            let mut stmt = conn.prepare(&sql)?;
            let rows =
                stmt.query_map(params![parent_path, limit as i64, offset as i64], map_file_row)?;
            collect_rows(rows)
        }
    }

    pub fn query_timeline_media(
        &self,
        include_nomedia: bool,
        limit: u32,
        offset: u32,
    ) -> Result<Vec<FileEntry>, FerroError> {
        let conn = self.lock_conn()?;
        let nomedia_clause = if include_nomedia {
            ""
        } else {
            "AND has_nomedia = 0"
        };
        let sql = format!(
            "SELECT id, parent_path, name, path, is_dir, size, mtime, inode, category, extension, is_hidden, has_nomedia
             FROM files
             WHERE is_dir = 0 AND category IN ('image', 'video') {nomedia_clause}
             ORDER BY mtime DESC, id DESC
             LIMIT ?1 OFFSET ?2"
        );
        let mut stmt = conn.prepare(&sql)?;
        let rows = stmt.query_map(params![limit as i64, offset as i64], map_file_row)?;
        collect_rows(rows)
    }

    pub fn get_scan_stats(&self, duration_ms: u64) -> Result<EngineStats, FerroError> {
        let conn = self.lock_conn()?;
        let (total_files, total_dirs, total_bytes): (i64, i64, i64) = conn.query_row(
            "SELECT
                COALESCE(SUM(CASE WHEN is_dir = 0 THEN 1 ELSE 0 END), 0),
                COALESCE(SUM(CASE WHEN is_dir = 1 THEN 1 ELSE 0 END), 0),
                COALESCE(SUM(CASE WHEN is_dir = 0 THEN size ELSE 0 END), 0)
             FROM files",
            [],
            |row| Ok((row.get(0)?, row.get(1)?, row.get(2)?)),
        )?;
        Ok(EngineStats {
            total_files: total_files.max(0) as u64,
            total_dirs: total_dirs.max(0) as u64,
            total_bytes: total_bytes.max(0) as u64,
            duration_ms,
        })
    }

    pub fn get_category_breakdown(&self) -> Result<CategoryBreakdown, FerroError> {
        let conn = self.lock_conn()?;
        let mut stmt = conn.prepare(
            "SELECT category, COUNT(*), COALESCE(SUM(size), 0)
             FROM files
             WHERE is_dir = 0
             GROUP BY category",
        )?;
        let rows = stmt.query_map([], |row| {
            let cat: String = row.get(0)?;
            let count: i64 = row.get(1)?;
            let bytes: i64 = row.get(2)?;
            Ok((cat, count.max(0) as u64, bytes.max(0) as u64))
        })?;

        let mut breakdown = CategoryBreakdown::default();
        for row in rows {
            let (cat, count, bytes) = row?;
            match cat.as_str() {
                "image" => {
                    breakdown.image_count += count;
                    breakdown.image_bytes += bytes;
                }
                "video" => {
                    breakdown.video_count += count;
                    breakdown.video_bytes += bytes;
                }
                "audio" => {
                    breakdown.audio_count += count;
                    breakdown.audio_bytes += bytes;
                }
                "document" => {
                    breakdown.document_count += count;
                    breakdown.document_bytes += bytes;
                }
                "apk" | "archive" => {
                    breakdown.archive_apk_count += count;
                    breakdown.archive_apk_bytes += bytes;
                }
                _ => {
                    breakdown.other_count += count;
                    breakdown.other_bytes += bytes;
                }
            }
            breakdown.total_files += count;
            breakdown.total_bytes += bytes;
        }
        Ok(breakdown)
    }

    pub fn find_junk_files(&self, limit: u32) -> Result<Vec<JunkItem>, FerroError> {
        let conn = self.lock_conn()?;
        let mut stmt = conn.prepare(
            "SELECT path, name, size, is_dir,
                CASE
                    WHEN is_dir = 1 THEN 'Empty folder'
                    ELSE 'Temporary / log / backup file'
                END AS reason
             FROM files
             WHERE (is_dir = 0 AND LOWER(extension) IN ('tmp', 'log', 'bak'))
                OR (is_dir = 1 AND NOT EXISTS (SELECT 1 FROM files c WHERE c.parent_path = files.path))
             ORDER BY is_dir ASC, size DESC, LOWER(name) ASC
             LIMIT ?1",
        )?;
        let rows = stmt.query_map(params![limit as i64], |row| {
            Ok(JunkItem {
                path: row.get(0)?,
                name: row.get(1)?,
                size: row.get::<_, i64>(2)?.max(0) as u64,
                is_dir: row.get::<_, i32>(3)? != 0,
                reason: row.get(4)?,
            })
        })?;
        collect_rows(rows)
    }

    pub fn search_fts(
        &self,
        query: &str,
        category_filter: Option<FileCategory>,
        limit: u32,
        offset: u32,
    ) -> Result<Vec<FileEntry>, FerroError> {
        let trimmed = query.trim();
        if trimmed.is_empty() {
            return Ok(Vec::new());
        }

        let fts_query = build_fts_query(trimmed);
        let conn = self.lock_conn()?;

        if let Some(fts) = fts_query {
            let mut sql = String::from(
                "SELECT f.id, f.parent_path, f.name, f.path, f.is_dir, f.size, f.mtime, f.inode, f.category, f.extension, f.is_hidden, f.has_nomedia
                 FROM files_fts fts
                 JOIN files f ON f.id = fts.rowid
                 WHERE files_fts MATCH ?1",
            );
            if let Some(cat) = category_filter {
                sql.push_str(" AND f.category = ?2 ORDER BY f.mtime DESC LIMIT ?3 OFFSET ?4");
                let mut stmt = conn.prepare(&sql)?;
                let rows = stmt.query_map(
                    params![fts, cat.as_str(), limit as i64, offset as i64],
                    map_file_row,
                )?;
                return collect_rows(rows);
            } else {
                sql.push_str(" ORDER BY f.mtime DESC LIMIT ?2 OFFSET ?3");
                let mut stmt = conn.prepare(&sql)?;
                let rows = stmt.query_map(params![fts, limit as i64, offset as i64], map_file_row)?;
                return collect_rows(rows);
            }
        }

        // Fallback LIKE for symbol-only queries
        let like_pattern = format!("%{}%", trimmed);
        let mut stmt = conn.prepare(
            "SELECT id, parent_path, name, path, is_dir, size, mtime, inode, category, extension, is_hidden, has_nomedia
             FROM files
             WHERE name LIKE ?1 OR path LIKE ?1
             ORDER BY mtime DESC
             LIMIT ?2 OFFSET ?3",
        )?;
        let rows = stmt.query_map(params![like_pattern, limit as i64, offset as i64], map_file_row)?;
        collect_rows(rows)
    }

    pub fn query_smart_album(
        &self,
        album: SmartAlbum,
        include_nomedia: bool,
        limit: u32,
        offset: u32,
    ) -> Result<Vec<FileEntry>, FerroError> {
        let conn = self.lock_conn()?;
        let nomedia_clause = if include_nomedia {
            ""
        } else {
            "AND has_nomedia = 0"
        };

        let album_clause = match album {
            SmartAlbum::Camera => {
                "(REPLACE(path, '\\', '/') LIKE '%/DCIM/Camera/%') AND category IN ('image', 'video')"
            }
            SmartAlbum::WhatsAppImages => {
                "(REPLACE(path, '\\', '/') LIKE '%/WhatsApp Images/%') AND category = 'image'"
            }
            SmartAlbum::WhatsAppVideo => {
                "(REPLACE(path, '\\', '/') LIKE '%/WhatsApp Video/%') AND category = 'video'"
            }
            SmartAlbum::Screenshots => {
                "(REPLACE(path, '\\', '/') LIKE '%/Screenshots/%') AND category = 'image'"
            }
            SmartAlbum::Downloads => {
                "(REPLACE(path, '\\', '/') LIKE '%/Download/%' OR REPLACE(path, '\\', '/') LIKE '%/Downloads/%') AND is_dir = 0"
            }
            SmartAlbum::Telegram => {
                "(REPLACE(path, '\\', '/') LIKE '%/Telegram/%') AND is_dir = 0"
            }
            SmartAlbum::Favorites => "is_favorite = 1 AND is_dir = 0",
        };

        let sql = format!(
            "SELECT id, parent_path, name, path, is_dir, size, mtime, inode, category, extension, is_hidden, has_nomedia
             FROM files
             WHERE {album_clause} {nomedia_clause}
             ORDER BY mtime DESC
             LIMIT ?1 OFFSET ?2"
        );

        let mut stmt = conn.prepare(&sql)?;
        let rows = stmt.query_map(params![limit as i64, offset as i64], map_file_row)?;
        collect_rows(rows)
    }

    pub fn get_smart_albums(
        &self,
        include_nomedia: bool,
    ) -> Result<Vec<SmartAlbumSummary>, FerroError> {
        let conn = self.lock_conn()?;
        let has_any: i64 = conn.query_row(
            "SELECT EXISTS(SELECT 1 FROM files WHERE is_dir = 0 LIMIT 1)",
            [],
            |row| row.get(0),
        )?;
        if has_any == 0 {
            return Ok(Vec::new());
        }

        let nomedia_clause = if include_nomedia {
            ""
        } else {
            "AND has_nomedia = 0"
        };

        let specs = [
            (
                "camera",
                "Camera",
                "DCIM/Camera",
                "(REPLACE(path, '\\', '/') LIKE '%/DCIM/Camera/%') AND is_dir = 0 AND category IN ('image', 'video')",
            ),
            (
                "wa_images",
                "WhatsApp Images",
                "WhatsApp/Media/WhatsApp Images",
                "(REPLACE(path, '\\', '/') LIKE '%/WhatsApp Images/%') AND is_dir = 0 AND category = 'image'",
            ),
            (
                "wa_video",
                "WhatsApp Video",
                "WhatsApp/Media/WhatsApp Video",
                "(REPLACE(path, '\\', '/') LIKE '%/WhatsApp Video/%') AND is_dir = 0 AND category = 'video'",
            ),
            (
                "screenshots",
                "Screenshots",
                "Pictures/Screenshots",
                "(REPLACE(path, '\\', '/') LIKE '%/Screenshots/%') AND is_dir = 0 AND category = 'image'",
            ),
            (
                "downloads",
                "Downloads",
                "Download",
                "(REPLACE(path, '\\', '/') LIKE '%/Download/%' OR REPLACE(path, '\\', '/') LIKE '%/Downloads/%') AND is_dir = 0 AND category IN ('image', 'video')",
            ),
        ];

        let mut out = Vec::with_capacity(specs.len());
        for (id, title, hint, where_clause) in specs {
            let count_sql = format!(
                "SELECT COUNT(*) FROM files WHERE {where_clause} {nomedia_clause}"
            );
            let item_count: i64 = conn.query_row(&count_sql, [], |row| row.get(0))?;
            if item_count <= 0 {
                continue;
            }
            let cover_sql = format!(
                "SELECT path FROM files WHERE {where_clause} {nomedia_clause} ORDER BY mtime DESC, id DESC LIMIT 1"
            );
            let cover_path: Option<String> =
                conn.query_row(&cover_sql, [], |row| row.get(0)).optional()?;

            out.push(SmartAlbumSummary {
                id: id.to_string(),
                title: title.to_string(),
                folder_hint: hint.to_string(),
                item_count: item_count as u64,
                cover_path,
            });
        }
        Ok(out)
    }

    pub fn query_large_files(
        &self,
        min_size_bytes: u64,
        limit: u32,
        offset: u32,
    ) -> Result<Vec<FileEntry>, FerroError> {
        let conn = self.lock_conn()?;
        let mut stmt = conn.prepare(
            "SELECT id, parent_path, name, path, is_dir, size, mtime, inode, category, extension, is_hidden, has_nomedia
             FROM files
             WHERE is_dir = 0 AND size >= ?1
             ORDER BY size DESC, mtime DESC
             LIMIT ?2 OFFSET ?3",
        )?;
        let rows = stmt.query_map(
            params![min_size_bytes as i64, limit as i64, offset as i64],
            map_file_row,
        )?;
        collect_rows(rows)
    }

    pub fn get_files_for_dedup(&self, min_size_bytes: u64) -> Result<Vec<FileEntry>, FerroError> {
        let conn = self.lock_conn()?;
        let mut stmt = conn.prepare(
            "SELECT id, parent_path, name, path, is_dir, size, mtime, inode, category, extension, is_hidden, has_nomedia
             FROM files
             WHERE is_dir = 0
               AND is_hidden = 0
               AND size >= ?1
               AND size > 0
               AND REPLACE(path, '\\', '/') NOT LIKE '%/.thumbnails/%'
               AND REPLACE(path, '\\', '/') NOT LIKE '%/.ferrofiles_trash/%'
               AND size IN (
                   SELECT size FROM files
                   WHERE is_dir = 0
                     AND is_hidden = 0
                     AND size >= ?1
                     AND size > 0
                     AND REPLACE(path, '\\', '/') NOT LIKE '%/.thumbnails/%'
                     AND REPLACE(path, '\\', '/') NOT LIKE '%/.ferrofiles_trash/%'
                   GROUP BY size
                   HAVING COUNT(*) > 1
               )
             ORDER BY size DESC
             LIMIT 10000",
        )?;
        let rows = stmt.query_map(params![min_size_bytes as i64], map_file_row)?;
        collect_rows(rows)
    }

    pub fn remove_paths(&self, paths: &[String]) -> Result<u64, FerroError> {
        if paths.is_empty() {
            return Ok(0);
        }
        let mut conn = self.lock_conn()?;
        let tx = conn.transaction()?;
        let mut removed = 0u64;
        {
            let mut stmt = tx.prepare_cached("DELETE FROM files WHERE path = ?1")?;
            for p in paths {
                removed += stmt.execute(params![p])? as u64;
            }
        }
        tx.commit()?;
        Ok(removed)
    }

    pub fn set_favorite(&self, path: &str, is_favorite: bool) -> Result<(), FerroError> {
        let conn = self.lock_conn()?;
        conn.execute(
            "UPDATE files SET is_favorite = ?1 WHERE path = ?2",
            params![is_favorite as i32, path],
        )?;
        Ok(())
    }

    pub fn delete_file_record(&self, path: &str) -> Result<(), FerroError> {
        let conn = self.lock_conn()?;
        conn.execute("DELETE FROM files WHERE path = ?1", params![path])?;
        Ok(())
    }

    pub fn update_file_path(
        &self,
        old_path: &str,
        new_path: &str,
        new_parent: &str,
        new_name: &str,
    ) -> Result<(), FerroError> {
        let conn = self.lock_conn()?;
        conn.execute(
            "UPDATE files SET path = ?1, parent_path = ?2, name = ?3 WHERE path = ?4",
            params![new_path, new_parent, new_name, old_path],
        )?;
        Ok(())
    }

    pub fn insert_trash_entry(
        &self,
        original_path: &str,
        trash_path: &str,
        size: u64,
        deleted_at: i64,
    ) -> Result<TrashEntry, FerroError> {
        let conn = self.lock_conn()?;
        conn.execute(
            "INSERT INTO trash (original_path, trash_path, size, deleted_at) VALUES (?1, ?2, ?3, ?4)",
            params![original_path, trash_path, size as i64, deleted_at],
        )?;
        let id = conn.last_insert_rowid();
        Ok(TrashEntry {
            id,
            original_path: original_path.to_string(),
            trash_path: trash_path.to_string(),
            size,
            deleted_at,
        })
    }

    pub fn take_trash_entry(&self, trash_path: &str) -> Result<Option<TrashEntry>, FerroError> {
        let conn = self.lock_conn()?;
        let entry = conn
            .query_row(
                "SELECT id, original_path, trash_path, size, deleted_at FROM trash WHERE trash_path = ?1",
                params![trash_path],
                |row| {
                    Ok(TrashEntry {
                        id: row.get(0)?,
                        original_path: row.get(1)?,
                        trash_path: row.get(2)?,
                        size: row.get::<_, i64>(3)? as u64,
                        deleted_at: row.get(4)?,
                    })
                },
            )
            .optional()?;

        if entry.is_some() {
            conn.execute("DELETE FROM trash WHERE trash_path = ?1", params![trash_path])?;
        }
        Ok(entry)
    }

    pub fn take_trash_entry_by_id(&self, trash_id: i64) -> Result<Option<TrashEntry>, FerroError> {
        let conn = self.lock_conn()?;
        let entry = conn
            .query_row(
                "SELECT id, original_path, trash_path, size, deleted_at FROM trash WHERE id = ?1",
                params![trash_id],
                |row| {
                    Ok(TrashEntry {
                        id: row.get(0)?,
                        original_path: row.get(1)?,
                        trash_path: row.get(2)?,
                        size: row.get::<_, i64>(3)? as u64,
                        deleted_at: row.get(4)?,
                    })
                },
            )
            .optional()?;

        if entry.is_some() {
            conn.execute("DELETE FROM trash WHERE id = ?1", params![trash_id])?;
        }
        Ok(entry)
    }

    pub fn list_trash_entries(&self) -> Result<Vec<TrashEntry>, FerroError> {
        self.list_trash_entries_limited(500)
    }

    pub fn list_trash_entries_limited(&self, limit: u32) -> Result<Vec<TrashEntry>, FerroError> {
        let conn = self.lock_conn()?;
        let mut stmt = conn.prepare(
            "SELECT id, original_path, trash_path, size, deleted_at FROM trash ORDER BY deleted_at DESC LIMIT ?1",
        )?;
        let rows = stmt.query_map(params![limit as i64], |row| {
            Ok(TrashEntry {
                id: row.get(0)?,
                original_path: row.get(1)?,
                trash_path: row.get(2)?,
                size: row.get::<_, i64>(3)? as u64,
                deleted_at: row.get(4)?,
            })
        })?;
        collect_rows(rows)
    }

    pub fn clear_trash_entries(&self) -> Result<(), FerroError> {
        let conn = self.lock_conn()?;
        conn.execute("DELETE FROM trash", [])?;
        Ok(())
    }

    fn lock_conn(&self) -> Result<std::sync::MutexGuard<'_, Connection>, FerroError> {
        self.conn.lock().map_err(|e| FerroError::Database {
            message: format!("Database mutex poisoned: {e}"),
        })
    }
}

fn map_file_row(row: &rusqlite::Row<'_>) -> rusqlite::Result<FileEntry> {
    let cat_str: String = row.get(8)?;
    Ok(FileEntry {
        id: row.get(0)?,
        parent_path: row.get(1)?,
        name: row.get(2)?,
        path: row.get(3)?,
        is_dir: row.get::<_, i32>(4)? != 0,
        size: row.get::<_, i64>(5)? as u64,
        mtime: row.get(6)?,
        inode: row.get::<_, i64>(7)? as u64,
        category: FileCategory::from_db_str(&cat_str),
        extension: row.get(9)?,
        is_hidden: row.get::<_, i32>(10)? != 0,
        has_nomedia: row.get::<_, i32>(11)? != 0,
    })
}

fn collect_rows<T>(
    rows: rusqlite::MappedRows<'_, impl FnMut(&rusqlite::Row<'_>) -> rusqlite::Result<T>>,
) -> Result<Vec<T>, FerroError> {
    let mut out = Vec::new();
    for item in rows {
        out.push(item?);
    }
    Ok(out)
}

fn build_fts_query(raw: &str) -> Option<String> {
    let tokens: Vec<String> = raw
        .split(|c: char| !c.is_alphanumeric())
        .filter(|s| !s.is_empty())
        .map(|tok| format!("\"{}\"*", tok))
        .collect();

    if tokens.is_empty() {
        None
    } else {
        Some(tokens.join(" "))
    }
}
