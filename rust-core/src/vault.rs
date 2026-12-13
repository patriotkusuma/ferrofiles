use std::fs;
use std::path::{Path, PathBuf};
use std::time::{SystemTime, UNIX_EPOCH};

use chacha20poly1305::aead::{Aead, KeyInit};
use chacha20poly1305::{Key, XChaCha20Poly1305, XNonce};
use rand::RngCore;
use serde::{Deserialize, Serialize};

use crate::error::FerroError;
use crate::models::VaultEntry;

const MAGIC_META: &[u8; 5] = b"FRVM1";
const MAGIC_DATA: &[u8; 5] = b"FRVT1";
const NONCE_LEN: usize = 24;

#[derive(Debug, Serialize, Deserialize)]
struct VaultMetadata {
    id: String,
    orig_name: String,
    orig_path: String,
    orig_size: u64,
    mime_hint: String,
    locked_at: i64,
}

fn parse_cipher(key_hex: &str) -> Result<XChaCha20Poly1305, FerroError> {
    let bytes = hex::decode(key_hex.trim()).map_err(|e| FerroError::InvalidPath {
        message: format!("Invalid vault key hex: {e}"),
    })?;
    if bytes.len() != 32 {
        return Err(FerroError::InvalidPath {
            message: format!(
                "Vault key must be 32 bytes (64 hex chars), got {} bytes",
                bytes.len()
            ),
        });
    }
    let key = Key::from_slice(&bytes);
    Ok(XChaCha20Poly1305::new(key))
}

fn encrypt_blob(
    cipher: &XChaCha20Poly1305,
    magic: &[u8; 5],
    plaintext: &[u8],
) -> Result<Vec<u8>, FerroError> {
    let mut nonce_bytes = [0u8; NONCE_LEN];
    rand::thread_rng().fill_bytes(&mut nonce_bytes);
    let nonce = XNonce::from_slice(&nonce_bytes);

    let ciphertext = cipher
        .encrypt(nonce, plaintext)
        .map_err(|_| FerroError::Io {
            message: "Vault AEAD encryption failed".to_string(),
        })?;

    let mut out = Vec::with_capacity(magic.len() + NONCE_LEN + ciphertext.len());
    out.extend_from_slice(magic);
    out.extend_from_slice(&nonce_bytes);
    out.extend_from_slice(&ciphertext);
    Ok(out)
}

fn decrypt_blob(
    cipher: &XChaCha20Poly1305,
    expected_magic: &[u8; 5],
    blob: &[u8],
) -> Result<Vec<u8>, FerroError> {
    let header_len = expected_magic.len() + NONCE_LEN;
    if blob.len() < header_len {
        return Err(FerroError::Io {
            message: "Vault file is truncated or corrupt".to_string(),
        });
    }
    if &blob[..expected_magic.len()] != expected_magic {
        return Err(FerroError::Io {
            message: "Invalid vault file magic header".to_string(),
        });
    }
    let nonce = XNonce::from_slice(&blob[expected_magic.len()..header_len]);
    let ciphertext = &blob[header_len..];
    cipher.decrypt(nonce, ciphertext).map_err(|_| FerroError::Io {
        message: "Vault decryption failed (wrong key or tampered data)".to_string(),
    })
}

pub fn vault_encrypt_file(
    src_path: &str,
    vault_dir: &str,
    key_hex: &str,
    delete_source: bool,
) -> Result<VaultEntry, FerroError> {
    let cipher = parse_cipher(key_hex)?;
    let src = Path::new(src_path);
    if !src.exists() || !src.is_file() {
        return Err(FerroError::NotFound {
            message: format!("Source file not found for vault: {src_path}"),
        });
    }

    let raw_bytes = fs::read(src)?;
    let orig_size = raw_bytes.len() as u64;
    let orig_name = src
        .file_name()
        .map(|n| n.to_string_lossy().to_string())
        .unwrap_or_else(|| "secret.bin".to_string());
    let mime_hint = src
        .extension()
        .map(|e| e.to_string_lossy().to_ascii_lowercase())
        .unwrap_or_default();
    let locked_at = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_secs() as i64)
        .unwrap_or(0);

    let salt = rand::thread_rng().next_u64();
    let id_full = blake3::hash(format!("{src_path}|{locked_at}|{salt}").as_bytes())
        .to_hex()
        .to_string();
    let id = id_full[..32].to_string();

    let vdir = PathBuf::from(vault_dir);
    fs::create_dir_all(&vdir)?;

    let meta = VaultMetadata {
        id: id.clone(),
        orig_name: orig_name.clone(),
        orig_path: src_path.to_string(),
        orig_size,
        mime_hint,
        locked_at,
    };
    let meta_json = serde_json::to_vec(&meta).map_err(|e| FerroError::Io {
        message: format!("Failed to serialize vault metadata: {e}"),
    })?;

    let enc_meta = encrypt_blob(&cipher, MAGIC_META, &meta_json)?;
    let enc_data = encrypt_blob(&cipher, MAGIC_DATA, &raw_bytes)?;

    let meta_path = vdir.join(format!("{id}.fmeta"));
    let vault_path = vdir.join(format!("{id}.fvault"));
    fs::write(&meta_path, enc_meta)?;
    fs::write(&vault_path, enc_data)?;

    if delete_source {
        fs::remove_file(src)?;
    }

    Ok(VaultEntry {
        id,
        orig_name,
        orig_path: src_path.to_string(),
        orig_size,
        locked_at,
        vault_path: vault_path.to_string_lossy().to_string(),
    })
}

pub fn vault_decrypt_file(
    vault_path: &str,
    dest_dir: &str,
    key_hex: &str,
    delete_vault_file: bool,
) -> Result<String, FerroError> {
    let cipher = parse_cipher(key_hex)?;
    let vpath = Path::new(vault_path);
    if !vpath.exists() {
        return Err(FerroError::NotFound {
            message: format!("Vault file not found: {vault_path}"),
        });
    }

    let vdir = vpath.parent().ok_or_else(|| FerroError::InvalidPath {
        message: format!("Invalid vault path: {vault_path}"),
    })?;
    let id = vpath
        .file_stem()
        .and_then(|s| s.to_str())
        .ok_or_else(|| FerroError::InvalidPath {
            message: format!("Invalid vault file stem: {vault_path}"),
        })?;

    let meta_path = vdir.join(format!("{id}.fmeta"));
    let data_path = vdir.join(format!("{id}.fvault"));

    let enc_meta = fs::read(&meta_path)?;
    let meta_bytes = decrypt_blob(&cipher, MAGIC_META, &enc_meta)?;
    let meta: VaultMetadata = serde_json::from_slice(&meta_bytes).map_err(|e| FerroError::Io {
        message: format!("Corrupt vault metadata JSON: {e}"),
    })?;

    let enc_data = fs::read(&data_path)?;
    let plaintext = decrypt_blob(&cipher, MAGIC_DATA, &enc_data)?;

    let target_path = if dest_dir.trim().is_empty() {
        PathBuf::from(&meta.orig_path)
    } else {
        PathBuf::from(dest_dir).join(&meta.orig_name)
    };

    if let Some(parent) = target_path.parent() {
        if !parent.as_os_str().is_empty() {
            fs::create_dir_all(parent)?;
        }
    }

    fs::write(&target_path, plaintext)?;

    if delete_vault_file {
        let _ = fs::remove_file(&data_path);
        let _ = fs::remove_file(&meta_path);
    }

    Ok(target_path.to_string_lossy().to_string())
}

pub fn vault_list_entries(vault_dir: &str, key_hex: &str) -> Result<Vec<VaultEntry>, FerroError> {
    let cipher = parse_cipher(key_hex)?;
    let vdir = Path::new(vault_dir);
    if !vdir.exists() {
        return Ok(Vec::new());
    }

    let mut entries = Vec::new();
    for item in fs::read_dir(vdir)? {
        let item = item?;
        let path = item.path();
        if path.extension().and_then(|e| e.to_str()) != Some("fmeta") {
            continue;
        }
        let enc_meta = fs::read(&path)?;
        let meta_bytes = decrypt_blob(&cipher, MAGIC_META, &enc_meta)?;
        let meta: VaultMetadata =
            serde_json::from_slice(&meta_bytes).map_err(|e| FerroError::Io {
                message: format!("Corrupt vault metadata JSON: {e}"),
            })?;
        let vault_path = vdir.join(format!("{}.fvault", meta.id));
        entries.push(VaultEntry {
            id: meta.id,
            orig_name: meta.orig_name,
            orig_path: meta.orig_path,
            orig_size: meta.orig_size,
            locked_at: meta.locked_at,
            vault_path: vault_path.to_string_lossy().to_string(),
        });
    }

    entries.sort_by(|a, b| b.locked_at.cmp(&a.locked_at));
    Ok(entries)
}
