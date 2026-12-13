package com.ferrofiles.app.remote

import android.content.Context
import com.ferrofiles.app.security.VaultKeyManager
import org.json.JSONArray
import org.json.JSONObject

enum class RemoteProtocol(val label: String) {
    SFTP("SFTP (SSH)"),
    WEBDAV("WebDAV / Nextcloud"),
    GDRIVE("Google Drive Bridge"),
    ONEDRIVE("OneDrive Bridge"),
    DROPBOX("Dropbox Bridge"),
    S3("S3-Compatible")
}

data class RemoteServerConfig(
    val id: String,
    val name: String,
    val protocol: RemoteProtocol,
    val hostOrEndpoint: String,
    val port: Int = 22,
    val username: String = "",
    val secret: String = "",
    val basePath: String = "/"
)

data class RemoteFileEntry(
    val name: String,
    val path: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val modifiedMs: Long
)

object RemoteConfigStore {
    private const val PREFS_NAME = "ferrofiles_remote_prefs"
    private const val KEY_SERVERS = "saved_servers_v1"

    fun loadAll(context: Context): List<RemoteServerConfig> {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_SERVERS, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val encSecret = obj.optString("secret_enc", "")
                    val secret = if (encSecret.isNotEmpty()) {
                        VaultKeyManager.decryptSecret(encSecret).orEmpty()
                    } else ""
                    val proto = runCatching {
                        RemoteProtocol.valueOf(obj.optString("protocol"))
                    }.getOrDefault(RemoteProtocol.SFTP)
                    add(
                        RemoteServerConfig(
                            id = obj.optString("id"),
                            name = obj.optString("name"),
                            protocol = proto,
                            hostOrEndpoint = obj.optString("host"),
                            port = obj.optInt("port", 22),
                            username = obj.optString("username"),
                            secret = secret,
                            basePath = obj.optString("base_path", "/")
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun saveAll(context: Context, list: List<RemoteServerConfig>) {
        val arr = JSONArray()
        list.forEach { cfg ->
            val obj = JSONObject()
                .put("id", cfg.id)
                .put("name", cfg.name)
                .put("protocol", cfg.protocol.name)
                .put("host", cfg.hostOrEndpoint)
                .put("port", cfg.port)
                .put("username", cfg.username)
                .put("base_path", cfg.basePath)
            if (cfg.secret.isNotEmpty()) {
                obj.put("secret_enc", VaultKeyManager.encryptSecret(cfg.secret))
            }
            arr.put(obj)
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_SERVERS, arr.toString())
            .apply()
    }
}
