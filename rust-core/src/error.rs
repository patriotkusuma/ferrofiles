use thiserror::Error;

#[derive(Debug, Error, uniffi::Error)]
pub enum FerroError {
    #[error("I/O error: {message}")]
    Io { message: String },

    #[error("Database error: {message}")]
    Database { message: String },

    #[error("Invalid path: {message}")]
    InvalidPath { message: String },

    #[error("Not found: {message}")]
    NotFound { message: String },

    #[error("Trash operation failed: {message}")]
    TrashFailed { message: String },

    #[error("Scan failed: {message}")]
    ScanFailed { message: String },
}

impl From<std::io::Error> for FerroError {
    fn from(err: std::io::Error) -> Self {
        Self::Io {
            message: err.to_string(),
        }
    }
}

impl From<rusqlite::Error> for FerroError {
    fn from(err: rusqlite::Error) -> Self {
        Self::Database {
            message: err.to_string(),
        }
    }
}
