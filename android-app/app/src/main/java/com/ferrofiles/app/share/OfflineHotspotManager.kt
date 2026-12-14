package com.ferrofiles.app.share

import android.Manifest
import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import java.nio.charset.StandardCharsets

data class HotspotCredentials(
    val ssid: String,
    val passphrase: String,
    val wifiQrPayload: String = buildWifiQrPayload(ssid, passphrase)
)

/**
 * Escapes `\`, `;`, `,`, `"`, and `:` according to the ZXing `WIFI:` QR specification.
 * Pure JVM-testable helper.
 */
fun escapeWifiQrField(value: String): String {
    if (value.isEmpty()) return ""
    val sb = StringBuilder(value.length + 8)
    for (ch in value) {
        when (ch) {
            '\\', ';', ',', '"', ':' -> {
                sb.append('\\')
                sb.append(ch)
            }
            else -> sb.append(ch)
        }
    }
    return sb.toString()
}

/**
 * Builds a standard ZXing/iOS/Android Camera `WIFI:` QR payload.
 * Uses `T:nopass` when [password] is empty, otherwise `T:WPA`.
 * Pure JVM-testable helper.
 */
fun buildWifiQrPayload(ssid: String, password: String): String {
    if (ssid.isBlank()) return ""
    val escapedSsid = escapeWifiQrField(ssid)
    return if (password.isEmpty()) {
        "WIFI:T:nopass;S:$escapedSsid;;"
    } else {
        "WIFI:T:WPA;S:$escapedSsid;P:${escapeWifiQrField(password)};;"
    }
}

/**
 * Strips surrounding double quotes `"..."` safely from Android SSID strings.
 * Pure JVM-testable helper.
 */
fun extractCleanSsid(raw: String?): String {
    if (raw.isNullOrBlank()) return ""
    val trimmed = raw.trim()
    return if (trimmed.length >= 2 && trimmed.startsWith('"') && trimmed.endsWith('"')) {
        trimmed.substring(1, trimmed.length - 1)
    } else {
        trimmed
    }
}

/**
 * Pure JVM-testable helper for unquoting `WifiSsid.toString()` output on Android 13+ (API 33+).
 */
fun extractSsidFromWifiSsid(raw: String?): String = extractCleanSsid(raw)

/**
 * Maps `LocalOnlyHotspotCallback.ERROR_*` codes to clear, actionable Indonesian diagnostics.
 * Pure JVM-testable helper.
 */
fun describeHotspotFailure(reason: Int, locationEnabled: Boolean = true): String = when (reason) {
    WifiManager.LocalOnlyHotspotCallback.ERROR_NO_CHANNEL ->
        "Kanal Wi-Fi untuk Hotspot Luring tidak tersedia. Matikan lalu nyalakan kembali Wi-Fi atau gunakan Hotspot Portabel."
    WifiManager.LocalOnlyHotspotCallback.ERROR_INCOMPATIBLE_MODE ->
        "Mode Wi-Fi bentrok (mis. Hotspot Portabel atau Wi-Fi Direct sedang aktif). Matikan hotspot lain atau gunakan Hotspot Portabel."
    WifiManager.LocalOnlyHotspotCallback.ERROR_TETHERING_DISALLOWED ->
        "Hotspot Luring dibatasi oleh kebijakan perangkat/operator. Gunakan jaringan Wi-Fi yang sama atau Hotspot Portabel."
    WifiManager.LocalOnlyHotspotCallback.ERROR_GENERIC ->
        if (!locationEnabled) {
            "Aktifkan Lokasi (GPS) & Wi-Fi HP terlebih dahulu, atau gunakan Hotspot Portabel."
        } else {
            "Aktifkan Wi-Fi & Lokasi (GPS) HP terlebih dahulu, atau gunakan Hotspot Portabel."
        }
    else ->
        "Aktifkan Wi-Fi & Lokasi (GPS) HP terlebih dahulu, atau gunakan Hotspot Portabel (kode $reason)."
}

/**
 * Manages Android `LocalOnlyHotspot` (Mode Luring Offline Hotspot AP) across API 26-34+,
 * extracting temporary SSID/WPA2 passphrase credentials and generating standard `WIFI:` QR strings.
 */
class OfflineHotspotManager {

    interface HotspotListener {
        fun onHotspotStarted(credentials: HotspotCredentials)
        fun onHotspotStopped(reason: String?)
        fun onHotspotFailed(message: String, reasonCode: Int? = null)
    }

    private val lock = Any()
    private var currentReservation: WifiManager.LocalOnlyHotspotReservation? = null
    private var currentCredentials: HotspotCredentials? = null
    private var activeListener: HotspotListener? = null
    private var sessionGeneration: Long = 0L
    private var isStarting: Boolean = false

    fun isHotspotActive(): Boolean = synchronized(lock) {
        currentReservation != null && currentCredentials != null
    }

    fun currentCredentials(): HotspotCredentials? = synchronized(lock) {
        currentCredentials
    }

    @SuppressLint("MissingPermission")
    fun startHotspot(context: Context, listener: HotspotListener) {
        val appCtx = context.applicationContext
        if (!hasHotspotPermission(appCtx)) {
            val missingLabel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                "Izin Perangkat Wi-Fi Sekitar (NEARBY_WIFI_DEVICES) diperlukan untuk Mode Luring. Berikan izin atau gunakan Hotspot Portabel."
            } else {
                "Izin Lokasi Akurat (ACCESS_FINE_LOCATION) diperlukan di Android 8–12 untuk Mode Luring. Berikan izin atau gunakan Hotspot Portabel."
            }
            listener.onHotspotFailed(missingLabel)
            return
        }

        val wifiManager = appCtx.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        if (wifiManager == null) {
            listener.onHotspotFailed("Layanan Wi-Fi tidak tersedia di perangkat ini.")
            return
        }

        val existingCreds: HotspotCredentials?
        val generation: Long
        synchronized(lock) {
            if (currentReservation != null && currentCredentials != null) {
                existingCreds = currentCredentials
                activeListener = listener
                generation = sessionGeneration
            } else {
                existingCreds = null
                generation = ++sessionGeneration
                activeListener = listener
                isStarting = true
            }
        }

        if (existingCreds != null) {
            listener.onHotspotStarted(existingCreds)
            return
        }

        val callback = object : WifiManager.LocalOnlyHotspotCallback() {
            override fun onStarted(reservation: WifiManager.LocalOnlyHotspotReservation) {
                val credentials = extractCredentials(reservation)
                val targetListener: HotspotListener?
                val stale: Boolean
                synchronized(lock) {
                    stale = generation != sessionGeneration
                    if (stale) {
                        targetListener = null
                    } else {
                        isStarting = false
                        currentReservation = reservation
                        currentCredentials = credentials
                        targetListener = activeListener
                    }
                }
                if (stale) {
                    runCatching { reservation.close() }
                    return
                }
                targetListener?.onHotspotStarted(credentials)
            }

            override fun onStopped() {
                val targetListener: HotspotListener?
                synchronized(lock) {
                    if (generation != sessionGeneration) return
                    isStarting = false
                    currentReservation = null
                    currentCredentials = null
                    targetListener = activeListener
                    activeListener = null
                }
                targetListener?.onHotspotStopped("Hotspot Luring dihentikan oleh sistem.")
            }

            override fun onFailed(reason: Int) {
                val targetListener: HotspotListener?
                synchronized(lock) {
                    if (generation != sessionGeneration) return
                    isStarting = false
                    currentReservation = null
                    currentCredentials = null
                    targetListener = activeListener
                    activeListener = null
                }
                val locationEnabled = isLocationServiceEnabled(appCtx)
                targetListener?.onHotspotFailed(
                    message = describeHotspotFailure(reason, locationEnabled),
                    reasonCode = reason
                )
            }
        }

        try {
            wifiManager.startLocalOnlyHotspot(callback, Handler(Looper.getMainLooper()))
        } catch (_: SecurityException) {
            synchronized(lock) {
                if (generation == sessionGeneration) {
                    isStarting = false
                    activeListener = null
                }
            }
            listener.onHotspotFailed(
                "Izin Wi-Fi Sekitar / Lokasi ditolak, atau Lokasi (GPS) HP nonaktif. Aktifkan Wi-Fi & Lokasi (GPS) lalu coba lagi, atau gunakan Hotspot Portabel."
            )
        } catch (t: Throwable) {
            synchronized(lock) {
                if (generation == sessionGeneration) {
                    isStarting = false
                    activeListener = null
                }
            }
            listener.onHotspotFailed(
                t.localizedMessage?.takeIf { it.isNotBlank() }
                    ?: "Aktifkan Wi-Fi & Lokasi (GPS) HP terlebih dahulu, atau gunakan Hotspot Portabel."
            )
        }
    }

    fun stopHotspot() {
        val reservationToClose: WifiManager.LocalOnlyHotspotReservation?
        synchronized(lock) {
            ++sessionGeneration
            isStarting = false
            reservationToClose = currentReservation
            currentReservation = null
            currentCredentials = null
            activeListener = null
        }
        runCatching { reservationToClose?.close() }
    }

    private fun extractCredentials(
        reservation: WifiManager.LocalOnlyHotspotReservation
    ): HotspotCredentials {
        val ssid: String
        val passphrase: String
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val softApConfig = reservation.softApConfiguration
            ssid = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val wifiSsid = softApConfig?.wifiSsid
                val bytesSsid = runCatching {
                    wifiSsid?.bytes?.takeIf { it.isNotEmpty() }?.toString(StandardCharsets.UTF_8)
                }.getOrNull()
                if (!bytesSsid.isNullOrBlank()) {
                    extractCleanSsid(bytesSsid)
                } else {
                    extractSsidFromWifiSsid(wifiSsid?.toString())
                }
            } else {
                @Suppress("DEPRECATION")
                extractCleanSsid(softApConfig?.ssid)
            }
            passphrase = softApConfig?.passphrase.orEmpty()
        } else {
            @Suppress("DEPRECATION")
            val wifiConfig = reservation.wifiConfiguration
            @Suppress("DEPRECATION")
            ssid = extractCleanSsid(wifiConfig?.SSID)
            @Suppress("DEPRECATION")
            passphrase = wifiConfig?.preSharedKey.orEmpty()
        }

        return HotspotCredentials(
            ssid = ssid,
            passphrase = passphrase,
            wifiQrPayload = buildWifiQrPayload(ssid, passphrase)
        )
    }

    companion object {
        fun requiredHotspotPermissions(): Array<String> =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                arrayOf(Manifest.permission.NEARBY_WIFI_DEVICES)
            } else {
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
            }

        fun hasHotspotPermission(context: Context): Boolean {
            val changeWifiGranted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.CHANGE_WIFI_STATE
            ) == PackageManager.PERMISSION_GRANTED
            if (!changeWifiGranted) return false

            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.NEARBY_WIFI_DEVICES
                ) == PackageManager.PERMISSION_GRANTED
            } else {
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.ACCESS_FINE_LOCATION
                ) == PackageManager.PERMISSION_GRANTED
            }
        }

        fun isLocationServiceEnabled(context: Context): Boolean {
            val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
                ?: return true
            return runCatching { LocationManagerCompat.isLocationEnabled(lm) }.getOrDefault(true)
        }

        fun openHotspotSettingsIntent(): Intent =
            Intent(Settings.ACTION_WIRELESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        fun openTetherOrWirelessSettingsIntent(context: Context): Intent {
            val directTether = Intent().apply {
                component = ComponentName(
                    "com.android.settings",
                    "com.android.settings.TetherSettings"
                )
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val resolved = runCatching {
                context.packageManager.resolveActivity(directTether, PackageManager.MATCH_DEFAULT_ONLY)
            }.getOrNull()
            return if (resolved != null) directTether else openHotspotSettingsIntent()
        }

        fun openLocationSettingsIntent(): Intent =
            Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
