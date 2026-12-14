package com.ferrofiles.app.share

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiNetworkSpecifier
import android.os.Build
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.Closeable
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

enum class ResolvedTransportKind(val label: String) {
    LAN("Wi-Fi / LAN"),
    HOTSPOT_LURING("Hotspot Luring"),
    INTERNET_TUNNEL("Internet Tunnel")
}

class ScopedPeerConnection(
    val kind: ResolvedTransportKind,
    val baseUrl: String,
    val pin: String?,
    val hotspotSsid: String?,
    val connectionFactory: ((URL) -> HttpURLConnection)?,
    private val cleanupAction: (() -> Unit)? = null
) : Closeable {
    private val closed = AtomicBoolean(false)

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            runCatching { cleanupAction?.invoke() }
        }
    }
}

sealed class SmartConnectOutcome {
    data class Connected(val connection: ScopedPeerConnection) : SmartConnectOutcome()

    data class PinRequired(
        val kind: ResolvedTransportKind,
        val baseUrl: String,
        val connection: ScopedPeerConnection,
        val message: String = "PIN 4-digit diperlukan oleh perangkat pengirim"
    ) : SmartConnectOutcome()

    data class ManualWifiFallbackRequired(
        val ssid: String,
        val password: String,
        val url: String,
        val reason: String = "Sambungkan Wi-Fi ke hotspot pengirim secara manual lalu coba lagi"
    ) : SmartConnectOutcome()

    data class Error(val message: String) : SmartConnectOutcome()
}

sealed class HotspotJoinResult {
    data class Connected(
        val ssid: String,
        val connectionFactory: (URL) -> HttpURLConnection,
        val cleanupAction: () -> Unit
    ) : HotspotJoinResult()

    data class ManualFallbackRequired(
        val ssid: String,
        val password: String,
        val reason: String
    ) : HotspotJoinResult()

    data class Failed(val reason: String) : HotspotJoinResult()
}

sealed class TransportPlanStep {
    abstract val kind: ResolvedTransportKind

    data class LanProbe(val urls: List<String>) : TransportPlanStep() {
        override val kind: ResolvedTransportKind = ResolvedTransportKind.LAN
    }

    data class DirectHotspotJoin(
        val ssid: String,
        val password: String,
        val url: String
    ) : TransportPlanStep() {
        override val kind: ResolvedTransportKind = ResolvedTransportKind.HOTSPOT_LURING
    }

    data class BleHotspotProbe(val sessionId: String) : TransportPlanStep() {
        override val kind: ResolvedTransportKind = ResolvedTransportKind.HOTSPOT_LURING
    }

    data class TunnelProbe(val url: String) : TransportPlanStep() {
        override val kind: ResolvedTransportKind = ResolvedTransportKind.INTERNET_TUNNEL
    }
}

/**
 * Pure JVM-testable transport planner deciding the exact connection order for a [SmartDropPayload]:
 * 1. LAN URLs (`HEAD /api/v1/manifest`, 400ms)
 * 2. Direct Hotspot Luring credentials (`WifiNetworkSpecifier`)
 * 3. Else BLE proximity handshake (`BleProximityManager`) when [bleReady] is true
 * 4. Internet reverse tunnel (`tunnelUrl`)
 */
fun planTransportOrder(
    payload: SmartDropPayload,
    bleReady: Boolean = false
): List<TransportPlanStep> {
    val steps = mutableListOf<TransportPlanStep>()

    val cleanLanUrls = payload.lanUrls
        .map { it.trim().trimEnd('/') }
        .filter { isHttpOrHttpsUrl(it) }
        .distinct()
    if (cleanLanUrls.isNotEmpty()) {
        steps.add(TransportPlanStep.LanProbe(cleanLanUrls))
    }

    val ssid = payload.hotspotSsid?.trim().orEmpty()
    val hotspotPass = payload.hotspotPassword
    val hotspotUrl = payload.hotspotUrl?.trim()?.trimEnd('/').orEmpty()
    if (ssid.isNotEmpty() && hotspotPass != null && isHttpOrHttpsUrl(hotspotUrl)) {
        steps.add(
            TransportPlanStep.DirectHotspotJoin(
                ssid = ssid,
                password = hotspotPass,
                url = hotspotUrl
            )
        )
    } else if (payload.bleActive && bleReady && payload.sessionId.isNotBlank()) {
        steps.add(TransportPlanStep.BleHotspotProbe(payload.sessionId.trim()))
    }

    val tunnelUrl = payload.tunnelUrl?.trim()?.trimEnd('/').orEmpty()
    if (isHttpOrHttpsUrl(tunnelUrl)) {
        steps.add(TransportPlanStep.TunnelProbe(tunnelUrl))
    }

    return steps
}

/**
 * Pure JVM helper converting a standalone `http(s)://...` link into a [SmartDropPayload]
 * routed to [SmartDropPayload.lanUrls] for local addresses or [SmartDropPayload.tunnelUrl] for remote hosts.
 */
fun payloadFromWebUrl(url: String, pin: String? = null): SmartDropPayload {
    val cleanUrl = url.trim().trimEnd('/')
    val cleanPin = pin?.trim()?.takeIf { it.isNotEmpty() }
    val isLocal = isLikelyLanUrl(cleanUrl)
    return SmartDropPayload(
        version = 1,
        sessionId = "web",
        deviceName = "FerroDrop Peer",
        pin = cleanPin,
        lanUrls = if (isLocal) listOf(cleanUrl) else emptyList(),
        tunnelUrl = if (!isLocal) cleanUrl else null
    )
}

private fun isHttpOrHttpsUrl(url: String): Boolean {
    if (url.isBlank()) return false
    val lower = url.lowercase(Locale.US)
    return lower.startsWith("http://") || lower.startsWith("https://")
}

private fun isLikelyLanUrl(url: String): Boolean {
    val uri = runCatching { URI(url) }.getOrNull() ?: return false
    val host = uri.host?.lowercase(Locale.US) ?: return false
    if (host == "localhost" || host == "127.0.0.1" || host.endsWith(".local")) return true
    if (host.startsWith("192.168.") || host.startsWith("10.")) return true
    if (host.startsWith("172.")) {
        val second = host.removePrefix("172.").substringBefore('.').toIntOrNull()
        if (second != null && second in 16..31) return true
    }
    return uri.scheme.equals("http", ignoreCase = true) && host.all { it.isDigit() || it == '.' }
}

/**
 * Smart Auto Transfer Orchestrator:
 * Automatically picks the fastest zero-friction path across LAN -> Hotspot Luring (direct or BLE-triggered)
 * -> Internet Tunnel using scoped `Network.openConnection(url)` so cellular internet stays untouched.
 */
object SmartTransferOrchestrator {

    private const val LAN_PING_TIMEOUT_MS = 400
    private const val HOTSPOT_PING_TIMEOUT_MS = 900
    private const val HOTSPOT_PING_ATTEMPTS = 3
    private const val HOTSPOT_PING_RETRY_DELAY_MS = 250L
    private const val TUNNEL_PING_TIMEOUT_MS = 8_000

    suspend fun connectToHotspotNetwork(
        context: Context,
        ssid: String,
        password: String,
        timeoutMs: Long = 15_000L
    ): HotspotJoinResult {
        val appCtx = context.applicationContext
        val cleanSsid = ssid.trim()
        if (cleanSsid.isEmpty()) {
            return HotspotJoinResult.Failed("SSID hotspot tidak valid.")
        }

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return HotspotJoinResult.ManualFallbackRequired(
                ssid = cleanSsid,
                password = password,
                reason = "Android 8–9 memerlukan sambungan Wi-Fi hotspot secara manual."
            )
        }

        val hasChangeNet = ContextCompat.checkSelfPermission(
            appCtx,
            Manifest.permission.CHANGE_NETWORK_STATE
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasChangeNet) {
            return HotspotJoinResult.ManualFallbackRequired(
                ssid = cleanSsid,
                password = password,
                reason = "Izin CHANGE_NETWORK_STATE diperlukan untuk menyambung hotspot otomatis."
            )
        }

        val cm = appCtx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return HotspotJoinResult.ManualFallbackRequired(
                ssid = cleanSsid,
                password = password,
                reason = "ConnectivityManager tidak tersedia."
            )

        val specBuilder = WifiNetworkSpecifier.Builder().setSsid(cleanSsid)
        if (password.isNotEmpty()) {
            specBuilder.setWpa2Passphrase(password)
        }
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .setNetworkSpecifier(specBuilder.build())
            .build()

        val outcomeDeferred = CompletableDeferred<HotspotJoinResult>()
        val unregistered = AtomicBoolean(false)
        lateinit var networkCallback: ConnectivityManager.NetworkCallback

        val cleanup: () -> Unit = {
            if (unregistered.compareAndSet(false, true)) {
                runCatching { cm.unregisterNetworkCallback(networkCallback) }
            }
        }

        networkCallback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                val factory: (URL) -> HttpURLConnection = { url ->
                    val conn = network.openConnection(url)
                    conn as? HttpURLConnection
                        ?: throw IllegalStateException("Expected HttpURLConnection for $url")
                }
                val won = outcomeDeferred.complete(
                    HotspotJoinResult.Connected(
                        ssid = cleanSsid,
                        connectionFactory = factory,
                        cleanupAction = cleanup
                    )
                )
                if (!won) {
                    cleanup()
                }
            }

            override fun onUnavailable() {
                outcomeDeferred.complete(
                    HotspotJoinResult.ManualFallbackRequired(
                        ssid = cleanSsid,
                        password = password,
                        reason = "Sambungan Wi-Fi Hotspot dibatalkan atau hotspot belum terjangkau."
                    )
                )
            }

            override fun onLost(network: Network) {
                outcomeDeferred.complete(
                    HotspotJoinResult.ManualFallbackRequired(
                        ssid = cleanSsid,
                        password = password,
                        reason = "Koneksi Wi-Fi Hotspot terputus."
                    )
                )
            }
        }

        return try {
            cm.requestNetwork(request, networkCallback)
            val result = withTimeoutOrNull(timeoutMs.coerceAtLeast(3_000L)) {
                outcomeDeferred.await()
            } ?: HotspotJoinResult.ManualFallbackRequired(
                ssid = cleanSsid,
                password = password,
                reason = "Waktu tunggu sambungan Hotspot otomatis habis."
            )

            if (result !is HotspotJoinResult.Connected) {
                cleanup()
            }
            result
        } catch (ce: CancellationException) {
            withContext(NonCancellable) { cleanup() }
            throw ce
        } catch (_: SecurityException) {
            cleanup()
            HotspotJoinResult.ManualFallbackRequired(
                ssid = cleanSsid,
                password = password,
                reason = "Izin jaringan Wi-Fi otomatis ditolak oleh sistem."
            )
        } catch (t: Throwable) {
            cleanup()
            HotspotJoinResult.ManualFallbackRequired(
                ssid = cleanSsid,
                password = password,
                reason = t.localizedMessage ?: "Gagal menyambung hotspot secara otomatis."
            )
        }
    }

    suspend fun resolveAndConnect(
        context: Context,
        payload: SmartDropPayload,
        pinOverride: String? = null,
        onStep: (String) -> Unit = {}
    ): SmartConnectOutcome {
        val appCtx = context.applicationContext
        val effectivePin = pinOverride?.trim()?.takeIf { it.isNotEmpty() }
            ?: payload.pin?.trim()?.takeIf { it.isNotEmpty() }

        val bleReady = BleProximityManager.hasScannerBlePermissions(appCtx) &&
            BleProximityManager.isBluetoothReady(appCtx)
        val plan = planTransportOrder(payload, bleReady = bleReady)

        if (plan.isEmpty()) {
            val msg = if (payload.bleActive && !bleReady) {
                "Aktifkan Bluetooth dan berikan izin Bluetooth agar perangkat sekitar dapat dijangkau, atau sambungkan ke Wi-Fi yang sama."
            } else {
                "Kode QR tidak berisi jalur koneksi FerroDrop yang valid."
            }
            return SmartConnectOutcome.Error(msg)
        }

        var pendingManualFallback: SmartConnectOutcome.ManualWifiFallbackRequired? = null
        var bleDiagnostic: String? = null
        var lastProbeError: String? = null

        for (step in plan) {
            when (step) {
                is TransportPlanStep.LanProbe -> {
                    onStep("Mencari perangkat di Wi-Fi / LAN yang sama...")
                    val lanOutcome = probeLanCandidates(step.urls, effectivePin)
                    if (lanOutcome != null) return lanOutcome
                }

                is TransportPlanStep.DirectHotspotJoin -> {
                    onStep("Menyambungkan Hotspot Luring ${step.ssid}...")
                    when (val res = verifyAndBuildHotspotConnection(
                        context = appCtx,
                        ssid = step.ssid,
                        password = step.password,
                        hotspotUrl = step.url,
                        effectivePin = effectivePin,
                        onStep = onStep
                    )) {
                        is HotspotConnectInternal.Success -> return res.outcome
                        is HotspotConnectInternal.ManualFallback -> pendingManualFallback = res.fallback
                        is HotspotConnectInternal.Failed -> lastProbeError = res.reason
                    }
                }

                is TransportPlanStep.BleHotspotProbe -> {
                    onStep("Mencari sinyal Bluetooth perangkat sekitar...")
                    when (val ble = BleProximityManager.probeNearbyAndRequestHotspot(appCtx, step.sessionId)) {
                        is BleProximityResult.NearbyHotspot -> {
                            onStep("Perangkat terdeteksi! Menyambung Hotspot ${ble.ssid}...")
                            when (val res = verifyAndBuildHotspotConnection(
                                context = appCtx,
                                ssid = ble.ssid,
                                password = ble.password,
                                hotspotUrl = ble.url,
                                effectivePin = effectivePin,
                                onStep = onStep
                            )) {
                                is HotspotConnectInternal.Success -> return res.outcome
                                is HotspotConnectInternal.ManualFallback -> pendingManualFallback = res.fallback
                                is HotspotConnectInternal.Failed -> lastProbeError = res.reason
                            }
                        }

                        is BleProximityResult.NearbyLan -> {
                            onStep("Perangkat merespons via LAN...")
                            val outcome = probeSingleEndpoint(
                                kind = ResolvedTransportKind.LAN,
                                baseUrl = ble.url,
                                effectivePin = effectivePin,
                                hotspotSsid = null,
                                connectionFactory = null,
                                cleanupAction = null,
                                timeoutMs = HOTSPOT_PING_TIMEOUT_MS
                            )
                            if (outcome != null) return outcome
                        }

                        is BleProximityResult.NearbyButHotspotFailed -> {
                            bleDiagnostic = ble.reason
                        }

                        BleProximityResult.NotNearby -> {
                            bleDiagnostic = "Perangkat pengirim tidak berada di jangkauan Bluetooth."
                        }

                        is BleProximityResult.BluetoothUnavailable -> {
                            bleDiagnostic = ble.reason
                        }
                    }
                }

                is TransportPlanStep.TunnelProbe -> {
                    onStep("Menghubungkan melalui Internet Tunnel...")
                    val tunnelOutcome = probeSingleEndpoint(
                        kind = ResolvedTransportKind.INTERNET_TUNNEL,
                        baseUrl = step.url,
                        effectivePin = effectivePin,
                        hotspotSsid = null,
                        connectionFactory = null,
                        cleanupAction = null,
                        timeoutMs = TUNNEL_PING_TIMEOUT_MS
                    )
                    if (tunnelOutcome != null) return tunnelOutcome
                    lastProbeError = "Internet Tunnel tidak merespons atau masa aktif tunnel sudah berakhir."
                }
            }
        }

        if (pendingManualFallback != null) {
            return pendingManualFallback
        }

        val summary = buildString {
            append("Tidak dapat menjangkau perangkat pengirim.")
            if (payload.bleActive && !bleReady) {
                append(" Aktifkan Bluetooth & izin Bluetooth untuk koneksi jarak dekat tanpa Wi-Fi.")
            } else if (!bleDiagnostic.isNullOrBlank()) {
                append(' ').append(bleDiagnostic)
            }
            if (!lastProbeError.isNullOrBlank()) {
                append(' ').append(lastProbeError)
            }
        }
        return SmartConnectOutcome.Error(summary)
    }

    private suspend fun probeLanCandidates(
        urls: List<String>,
        effectivePin: String?
    ): SmartConnectOutcome? = withContext(Dispatchers.IO) {
        for (url in urls) {
            val outcome = probeSingleEndpoint(
                kind = ResolvedTransportKind.LAN,
                baseUrl = url,
                effectivePin = effectivePin,
                hotspotSsid = null,
                connectionFactory = null,
                cleanupAction = null,
                timeoutMs = LAN_PING_TIMEOUT_MS
            )
            if (outcome != null) return@withContext outcome
        }
        null
    }

    private suspend fun probeSingleEndpoint(
        kind: ResolvedTransportKind,
        baseUrl: String,
        effectivePin: String?,
        hotspotSsid: String?,
        connectionFactory: ((URL) -> HttpURLConnection)?,
        cleanupAction: (() -> Unit)?,
        timeoutMs: Int
    ): SmartConnectOutcome? = withContext(Dispatchers.IO) {
        when (FerroDropClient.probeManifestHead(baseUrl, effectivePin, connectionFactory, timeoutMs)) {
            FerroDropClient.HeadProbeResult.Authorized -> {
                SmartConnectOutcome.Connected(
                    ScopedPeerConnection(
                        kind = kind,
                        baseUrl = baseUrl,
                        pin = effectivePin,
                        hotspotSsid = hotspotSsid,
                        connectionFactory = connectionFactory,
                        cleanupAction = cleanupAction
                    )
                )
            }

            FerroDropClient.HeadProbeResult.PinRequired -> {
                SmartConnectOutcome.PinRequired(
                    kind = kind,
                    baseUrl = baseUrl,
                    connection = ScopedPeerConnection(
                        kind = kind,
                        baseUrl = baseUrl,
                        pin = null,
                        hotspotSsid = hotspotSsid,
                        connectionFactory = connectionFactory,
                        cleanupAction = cleanupAction
                    )
                )
            }

            is FerroDropClient.HeadProbeResult.Unreachable -> null
        }
    }

    private sealed class HotspotConnectInternal {
        data class Success(val outcome: SmartConnectOutcome) : HotspotConnectInternal()
        data class ManualFallback(val fallback: SmartConnectOutcome.ManualWifiFallbackRequired) : HotspotConnectInternal()
        data class Failed(val reason: String) : HotspotConnectInternal()
    }

    private suspend fun verifyAndBuildHotspotConnection(
        context: Context,
        ssid: String,
        password: String,
        hotspotUrl: String,
        effectivePin: String?,
        onStep: (String) -> Unit
    ): HotspotConnectInternal {
        val cleanUrl = hotspotUrl.trim().trimEnd('/')
        when (val join = connectToHotspotNetwork(context, ssid, password)) {
            is HotspotJoinResult.Connected -> {
                onStep("Memverifikasi server FerroDrop di Hotspot $ssid...")
                try {
                    repeat(HOTSPOT_PING_ATTEMPTS) { attempt ->
                        val verified = probeSingleEndpoint(
                            kind = ResolvedTransportKind.HOTSPOT_LURING,
                            baseUrl = cleanUrl,
                            effectivePin = effectivePin,
                            hotspotSsid = join.ssid,
                            connectionFactory = join.connectionFactory,
                            cleanupAction = join.cleanupAction,
                            timeoutMs = HOTSPOT_PING_TIMEOUT_MS
                        )
                        if (verified != null) {
                            return HotspotConnectInternal.Success(verified)
                        }
                        if (attempt < HOTSPOT_PING_ATTEMPTS - 1) {
                            delay(HOTSPOT_PING_RETRY_DELAY_MS)
                        }
                    }
                    join.cleanupAction()
                    return HotspotConnectInternal.Failed("Server FerroDrop tidak merespons di $cleanUrl.")
                } catch (ce: CancellationException) {
                    withContext(NonCancellable) { join.cleanupAction() }
                    throw ce
                }
            }

            is HotspotJoinResult.ManualFallbackRequired -> {
                return HotspotConnectInternal.ManualFallback(
                    SmartConnectOutcome.ManualWifiFallbackRequired(
                        ssid = join.ssid,
                        password = join.password,
                        url = cleanUrl,
                        reason = join.reason
                    )
                )
            }

            is HotspotJoinResult.Failed -> {
                return HotspotConnectInternal.Failed(join.reason)
            }
        }
    }
}
