package com.ferrofiles.app.share

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiNetworkSpecifier
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.Closeable
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.URI
import java.net.URL
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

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
        val cleanupAction: () -> Unit,
        val gatewayIp: String? = null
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
    if (ssid.isNotEmpty() && hotspotPass != null && (isHttpOrHttpsUrl(hotspotUrl) || hotspotUrl.isEmpty())) {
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

internal fun isLoopbackUrl(url: String): Boolean {
    val uri = runCatching { URI(url.trim()) }.getOrNull() ?: return false
    val host = uri.host?.lowercase(Locale.US) ?: return false
    return host == "127.0.0.1" || host == "localhost" || host == "::1" || host == "0.0.0.0"
}

/**
 * Extracts the TCP port encoded in [url], or returns [defaultPort] if absent/invalid.
 * Pure JVM-testable helper.
 */
fun extractUrlPort(url: String, defaultPort: Int = FerroDropServer.DEFAULT_PORT): Int {
    val parsed = runCatching { URI(url.trim()).port }.getOrNull() ?: -1
    return if (parsed in 1..65535) parsed else defaultPort
}

/**
 * Builds ordered, distinct HTTP endpoint candidates for a joined Hotspot Luring peer.
 * Prefers the live DHCP/route [gatewayIp] learned from [LinkProperties] first (bypassing stale or
 * OS-randomized SoftAP IPs advertised by the sender), followed by any non-loopback [hotspotUrl],
 * and common Android/Windows AP gateway fallbacks when [gatewayIp] is unavailable.
 * Pure JVM-testable helper.
 */
fun buildHotspotCandidateUrls(
    hotspotUrl: String?,
    gatewayIp: String?,
    fallbackPortUrls: List<String> = emptyList(),
    defaultPort: Int = FerroDropServer.DEFAULT_PORT
): List<String> {
    val cleanHotspot = hotspotUrl?.trim()?.trimEnd('/').orEmpty()
    val portSource = cleanHotspot.takeIf { it.isNotBlank() }
        ?: fallbackPortUrls.firstOrNull { isHttpOrHttpsUrl(it) }
        ?: ""
    val port = if (portSource.isNotBlank()) extractUrlPort(portSource, defaultPort) else defaultPort

    val candidates = mutableListOf<String>()
    val cleanGw = gatewayIp?.trim()?.removePrefix("/")?.takeIf {
        it.isNotEmpty() && it != "0.0.0.0" && it != "127.0.0.1" && it != "localhost"
    }
    if (cleanGw != null) {
        candidates.add("http://$cleanGw:$port")
    }
    if (isHttpOrHttpsUrl(cleanHotspot) && !isLoopbackUrl(cleanHotspot)) {
        candidates.add(cleanHotspot)
    }
    if (cleanGw == null) {
        candidates.add("http://192.168.43.1:$port")
        candidates.add("http://192.168.49.1:$port")
        candidates.add("http://172.20.10.1:$port")
    }
    return candidates.distinct()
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

    private const val TAG = "FerroDropOrch"
    private const val LAN_PING_TIMEOUT_MS = 1_200
    private const val HOTSPOT_PING_TIMEOUT_MS = 1_500
    private const val HOTSPOT_PING_ATTEMPTS = 6
    private const val HOTSPOT_PING_RETRY_DELAY_MS = 450L
    private const val HOTSPOT_LINK_PROPS_GRACE_MS = 2_500L
    private const val TUNNEL_PING_TIMEOUT_MS = 8_000

    private fun extractHotspotGatewayFromLinkProperties(lp: LinkProperties?): String? {
        if (lp == null) return null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val dhcp = lp.dhcpServerAddress
            if (dhcp is Inet4Address && !dhcp.isLoopbackAddress && !dhcp.isAnyLocalAddress) {
                dhcp.hostAddress?.let { return it }
            }
        }
        val defaultGw = lp.routes.firstOrNull { route ->
            route.isDefaultRoute &&
                route.gateway is Inet4Address &&
                route.gateway?.isLoopbackAddress == false &&
                route.gateway?.isAnyLocalAddress == false
        }?.gateway?.hostAddress
        if (!defaultGw.isNullOrBlank()) return defaultGw

        val anyRouteGw = lp.routes.firstOrNull { route ->
            val gw = route.gateway
            gw is Inet4Address && !gw.isLoopbackAddress && !gw.isAnyLocalAddress
        }?.gateway?.hostAddress
        if (!anyRouteGw.isNullOrBlank()) return anyRouteGw

        return lp.dnsServers
            .firstOrNull { it is Inet4Address && !it.isLoopbackAddress && !it.isAnyLocalAddress && it.isSiteLocalAddress }
            ?.hostAddress
    }

    private fun hasProvisionedIpv4(lp: LinkProperties?): Boolean {
        if (lp == null) return false
        return lp.linkAddresses.any { linkAddr ->
            val addr = linkAddr.address
            addr is Inet4Address && !addr.isLoopbackAddress && !addr.isAnyLocalAddress
        }
    }

    suspend fun connectToHotspotNetwork(
        context: Context,
        ssid: String,
        password: String,
        timeoutMs: Long = 18_000L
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
        val availableNetwork = AtomicReference<Network?>(null)
        val graceJob = AtomicReference<kotlinx.coroutines.Job?>(null)
        lateinit var networkCallback: ConnectivityManager.NetworkCallback

        val cleanup: () -> Unit = {
            graceJob.getAndSet(null)?.cancel()
            if (unregistered.compareAndSet(false, true)) {
                runCatching { cm.unregisterNetworkCallback(networkCallback) }
            }
        }

        fun buildFactory(network: Network): (URL) -> HttpURLConnection = { url ->
            val conn = network.openConnection(url)
            conn as? HttpURLConnection
                ?: throw IllegalStateException("Expected HttpURLConnection for $url")
        }

        fun completeConnectedIfReady(network: Network, lp: LinkProperties?, forceComplete: Boolean) {
            val gatewayIp = extractHotspotGatewayFromLinkProperties(lp)
            val l3Ready = hasProvisionedIpv4(lp) || !gatewayIp.isNullOrBlank()
            if (!l3Ready && !forceComplete) return

            runCatching {
                Log.d(TAG, "Hotspot L3 ready ssid=$cleanSsid gatewayIp=$gatewayIp l3Ready=$l3Ready")
            }
            graceJob.getAndSet(null)?.cancel()
            val won = outcomeDeferred.complete(
                HotspotJoinResult.Connected(
                    ssid = cleanSsid,
                    connectionFactory = buildFactory(network),
                    cleanupAction = cleanup,
                    gatewayIp = gatewayIp
                )
            )
            if (!won) {
                cleanup()
            }
        }

        networkCallback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                availableNetwork.set(network)
                val initialLp = runCatching { cm.getLinkProperties(network) }.getOrNull()
                completeConnectedIfReady(network, initialLp, forceComplete = false)
                if (!outcomeDeferred.isCompleted && graceJob.get() == null) {
                    val job = CoroutineScope(Dispatchers.IO).launch {
                        delay(HOTSPOT_LINK_PROPS_GRACE_MS)
                        if (!outcomeDeferred.isCompleted && availableNetwork.get() == network) {
                            val latestLp = runCatching { cm.getLinkProperties(network) }.getOrNull()
                            completeConnectedIfReady(network, latestLp, forceComplete = true)
                        }
                    }
                    if (!graceJob.compareAndSet(null, job)) {
                        job.cancel()
                    }
                }
            }

            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
                if (availableNetwork.get() == null) {
                    availableNetwork.set(network)
                }
                completeConnectedIfReady(network, linkProperties, forceComplete = false)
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
                    val lanOutcome = probeLanCandidates(appCtx, step.urls, effectivePin)
                    if (lanOutcome != null) return lanOutcome
                }

                is TransportPlanStep.DirectHotspotJoin -> {
                    onStep("Menyambungkan Hotspot Luring ${step.ssid}...")
                    when (val res = verifyAndBuildHotspotConnection(
                        context = appCtx,
                        ssid = step.ssid,
                        password = step.password,
                        hotspotUrl = step.url,
                        fallbackPortUrls = payload.lanUrls,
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
                                fallbackPortUrls = payload.lanUrls,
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

    @Suppress("DEPRECATION")
    private fun findNonDefaultWifiConnectionFactory(context: Context): ((URL) -> HttpURLConnection)? {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return null
        val activeCaps = cm.activeNetwork?.let { runCatching { cm.getNetworkCapabilities(it) }.getOrNull() }
        if (activeCaps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true) {
            return null
        }
        val wifiNet = cm.allNetworks.firstOrNull { net ->
            val caps = runCatching { cm.getNetworkCapabilities(net) }.getOrNull()
            caps != null &&
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_RESTRICTED)
        } ?: return null
        return { url ->
            val conn = wifiNet.openConnection(url)
            conn as? HttpURLConnection
                ?: throw IllegalStateException("Expected HttpURLConnection for $url")
        }
    }

    private suspend fun probeLanCandidates(
        context: Context,
        urls: List<String>,
        effectivePin: String?
    ): SmartConnectOutcome? {
        val cleanUrls = urls.filter { isHttpOrHttpsUrl(it) && !isLoopbackUrl(it) }.distinct()
            .ifEmpty { urls.filter { isHttpOrHttpsUrl(it) }.distinct() }
        if (cleanUrls.isEmpty()) return null

        val wifiFallbackFactory = runCatching { findNonDefaultWifiConnectionFactory(context) }.getOrNull()
        val attempts = buildList<Pair<String, ((URL) -> HttpURLConnection)?>> {
            for (u in cleanUrls) {
                add(u to null)
                if (wifiFallbackFactory != null) {
                    add(u to wifiFallbackFactory)
                }
            }
        }
        return probeEndpointBatch(
            kind = ResolvedTransportKind.LAN,
            targets = attempts,
            effectivePin = effectivePin,
            hotspotSsid = null,
            cleanupAction = null,
            timeoutMs = LAN_PING_TIMEOUT_MS
        )
    }

    internal suspend fun probeEndpointBatch(
        kind: ResolvedTransportKind,
        targets: List<Pair<String, ((URL) -> HttpURLConnection)?>>,
        effectivePin: String?,
        hotspotSsid: String?,
        cleanupAction: (() -> Unit)?,
        timeoutMs: Int,
        lastErrorOut: AtomicReference<String?>? = null
    ): SmartConnectOutcome? = coroutineScope {
        if (targets.isEmpty()) return@coroutineScope null
        val results = targets.map { (url, factory) ->
            async(Dispatchers.IO) {
                probeSingleEndpoint(
                    kind = kind,
                    baseUrl = url,
                    effectivePin = effectivePin,
                    hotspotSsid = hotspotSsid,
                    connectionFactory = factory,
                    cleanupAction = cleanupAction,
                    timeoutMs = timeoutMs,
                    lastErrorOut = lastErrorOut
                )
            }
        }.awaitAll().filterNotNull()

        results.firstOrNull { it is SmartConnectOutcome.Connected }
            ?: results.firstOrNull()
    }

    private suspend fun probeSingleEndpoint(
        kind: ResolvedTransportKind,
        baseUrl: String,
        effectivePin: String?,
        hotspotSsid: String?,
        connectionFactory: ((URL) -> HttpURLConnection)?,
        cleanupAction: (() -> Unit)?,
        timeoutMs: Int,
        lastErrorOut: AtomicReference<String?>? = null
    ): SmartConnectOutcome? = withContext(Dispatchers.IO) {
        when (val probe = FerroDropClient.probeManifestHead(baseUrl, effectivePin, connectionFactory, timeoutMs)) {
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

            is FerroDropClient.HeadProbeResult.Unreachable -> {
                lastErrorOut?.set(probe.reason)
                runCatching { Log.w(TAG, "Probe failed url=$baseUrl kind=$kind reason=${probe.reason}") }
                null
            }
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
        fallbackPortUrls: List<String> = emptyList(),
        effectivePin: String?,
        onStep: (String) -> Unit
    ): HotspotConnectInternal {
        val cleanUrl = hotspotUrl.trim().trimEnd('/')
        when (val join = connectToHotspotNetwork(context, ssid, password)) {
            is HotspotJoinResult.Connected -> {
                val candidates = buildHotspotCandidateUrls(
                    hotspotUrl = cleanUrl,
                    gatewayIp = join.gatewayIp,
                    fallbackPortUrls = fallbackPortUrls
                )
                onStep("Memverifikasi server FerroDrop di Hotspot $ssid...")
                val lastError = AtomicReference<String?>(null)
                try {
                    repeat(HOTSPOT_PING_ATTEMPTS) { attempt ->
                        val verified = probeEndpointBatch(
                            kind = ResolvedTransportKind.HOTSPOT_LURING,
                            targets = candidates.map { it to join.connectionFactory },
                            effectivePin = effectivePin,
                            hotspotSsid = join.ssid,
                            cleanupAction = join.cleanupAction,
                            timeoutMs = HOTSPOT_PING_TIMEOUT_MS,
                            lastErrorOut = lastError
                        )
                        if (verified != null) {
                            return HotspotConnectInternal.Success(verified)
                        }
                        if (attempt < HOTSPOT_PING_ATTEMPTS - 1) {
                            delay(HOTSPOT_PING_RETRY_DELAY_MS)
                        }
                    }
                    join.cleanupAction()
                    val tried = candidates.joinToString(", ").ifBlank { cleanUrl }
                    val detail = lastError.get()?.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
                    return HotspotConnectInternal.Failed("Server FerroDrop tidak merespons di $tried$detail.")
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
