package com.ferrofiles.app.share

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.BluetoothLeAdvertiser
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.ParcelUuid
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

sealed class BleReply {
    data class Hotspot(val ssid: String, val password: String, val url: String) : BleReply()
    data class Lan(val url: String) : BleReply()
    data object Busy : BleReply()
    data class Error(val message: String) : BleReply()
    data class Unknown(val raw: String) : BleReply()
}

sealed class BleHotspotResponse {
    data class Hotspot(val ssid: String, val password: String, val url: String) : BleHotspotResponse()
    data class Lan(val url: String) : BleHotspotResponse()
    data object Busy : BleHotspotResponse()
    data class Error(val message: String) : BleHotspotResponse()
}

sealed class BleProximityResult {
    data class NearbyHotspot(
        val ssid: String,
        val password: String,
        val url: String,
        val rssi: Int
    ) : BleProximityResult()

    data class NearbyLan(
        val url: String,
        val rssi: Int
    ) : BleProximityResult()

    data class NearbyButHotspotFailed(
        val reason: String,
        val rssi: Int
    ) : BleProximityResult()

    data object NotNearby : BleProximityResult()
    data class BluetoothUnavailable(val reason: String) : BleProximityResult()
}

interface BleControlHandler {
    fun onRequestHotspot(): BleHotspotResponse
    fun onRequestTunnel(): BleHotspotResponse = BleHotspotResponse.Error("Tunnel internet belum aktif")
    fun onStatusRequest(): BleHotspotResponse = BleHotspotResponse.Busy
    fun onAdvertisingStarted() {}
    fun onAdvertisingFailed(reason: String) {}
}

/**
 * Pure JVM helper: builds `"<VERB>:<sessionId>"` UTF-8 command bytes for GATT control.
 */
fun buildBleCommand(verb: String, sessionId: String): ByteArray {
    val cleanVerb = verb.trim()
    val cleanSid = sessionId.trim()
    return "$cleanVerb:$cleanSid".toByteArray(StandardCharsets.UTF_8)
}

/**
 * Pure JVM helper: parses `"<VERB>:<sessionId>"` and returns the verb ONLY when
 * [expectedSessionId] matches in constant time (`MessageDigest.isEqual`).
 */
fun parseBleCommand(raw: ByteArray, expectedSessionId: String): String? {
    if (raw.isEmpty() || expectedSessionId.isEmpty()) return null
    val text = String(raw, StandardCharsets.UTF_8).trimEnd('\u0000')
    val colonIdx = text.indexOf(':')
    if (colonIdx <= 0) return null

    val verb = text.substring(0, colonIdx).trim()
    if (verb.isEmpty() || !verb.all { it.isLetterOrDigit() || it == '_' }) return null

    val providedSid = text.substring(colonIdx + 1)
    val match = MessageDigest.isEqual(
        providedSid.toByteArray(StandardCharsets.UTF_8),
        expectedSessionId.toByteArray(StandardCharsets.UTF_8)
    )
    return if (match) verb else null
}

/**
 * Pure JVM helper: encodes BLE GATT reply lines (`HOTSPOT|<ssid>|<pass>|<url>`,
 * `LAN|<url>`, `BUSY`, `ERR|<msg>`), escaping `\` and `|` safely.
 */
fun encodeBleReply(
    status: String,
    a: String = "",
    b: String = "",
    c: String = ""
): String {
    val tag = status.trim().uppercase()
    return when {
        tag == "HOTSPOT" || c.isNotEmpty() ->
            "$tag|${escapeBlePipeField(a)}|${escapeBlePipeField(b)}|${escapeBlePipeField(c)}"
        b.isNotEmpty() ->
            "$tag|${escapeBlePipeField(a)}|${escapeBlePipeField(b)}"
        tag == "LAN" || tag == "ERR" || a.isNotEmpty() ->
            "$tag|${escapeBlePipeField(a)}"
        else -> tag
    }
}

/**
 * Pure JVM helper: decodes BLE GATT reply strings into [BleReply].
 */
fun decodeBleReply(raw: String): BleReply {
    val trimmed = raw.trimEnd('\u0000').trim()
    if (trimmed.isEmpty()) return BleReply.Unknown(raw)

    val parts = splitUnescapedPipes(trimmed).map(::unescapeBlePipeField)
    return when (parts.firstOrNull()?.uppercase()) {
        "HOTSPOT" -> {
            if (parts.size >= 4) {
                BleReply.Hotspot(ssid = parts[1], password = parts[2], url = parts[3])
            } else {
                BleReply.Unknown(raw)
            }
        }
        "LAN" -> {
            val url = parts.getOrNull(1).orEmpty()
            if (url.isNotBlank()) BleReply.Lan(url) else BleReply.Unknown(raw)
        }
        "BUSY" -> BleReply.Busy
        "ERR" -> BleReply.Error(parts.getOrNull(1).orEmpty().ifBlank { "Kesalahan perangkat pengirim" })
        else -> BleReply.Unknown(raw)
    }
}

fun decodeBleReply(raw: ByteArray): BleReply =
    decodeBleReply(String(raw, StandardCharsets.UTF_8))

/**
 * Pure JVM helper: truncates/encodes [sessionId] into at most 8 UTF-8 bytes so
 * 128-bit `ServiceData` fits cleanly inside the 31-byte BLE scan response packet.
 */
fun buildBleServiceDataBytes(sessionId: String): ByteArray {
    val bytes = sessionId.trim().toByteArray(StandardCharsets.UTF_8)
    return if (bytes.size <= BleProximityManager.MAX_SERVICE_DATA_BYTES) {
        bytes
    } else {
        bytes.copyOf(BleProximityManager.MAX_SERVICE_DATA_BYTES)
    }
}

/**
 * Pure JVM helper: constant-time check comparing received BLE `ServiceData` against [expectedSessionId].
 */
fun matchesBleServiceData(serviceData: ByteArray?, expectedSessionId: String): Boolean {
    if (serviceData == null || serviceData.isEmpty() || expectedSessionId.isBlank()) return false
    val expected = buildBleServiceDataBytes(expectedSessionId)
    return MessageDigest.isEqual(serviceData, expected)
}

private fun escapeBlePipeField(value: String): String {
    if (value.isEmpty()) return ""
    val sb = StringBuilder(value.length + 4)
    for (ch in value) {
        when (ch) {
            '\\', '|' -> {
                sb.append('\\')
                sb.append(ch)
            }
            else -> sb.append(ch)
        }
    }
    return sb.toString()
}

private fun unescapeBlePipeField(value: String): String {
    if (value.isEmpty() || !value.contains('\\')) return value
    val sb = StringBuilder(value.length)
    var i = 0
    while (i < value.length) {
        val ch = value[i]
        if (ch == '\\' && i + 1 < value.length) {
            sb.append(value[i + 1])
            i += 2
        } else {
            sb.append(ch)
            i++
        }
    }
    return sb.toString()
}

private fun splitUnescapedPipes(input: String): List<String> {
    val parts = mutableListOf<String>()
    val current = StringBuilder()
    var i = 0
    while (i < input.length) {
        val ch = input[i]
        if (ch == '\\' && i + 1 < input.length) {
            current.append(ch).append(input[i + 1])
            i += 2
            continue
        }
        if (ch == '|') {
            parts.add(current.toString())
            current.setLength(0)
        } else {
            current.append(ch)
        }
        i++
    }
    parts.add(current.toString())
    return parts
}

/**
 * Zero-pairing BLE Proximity Beacon + On-Demand GATT Control (`SERVICE_UUID` / `CONTROL_CHAR_UUID`).
 *
 * Sender advertises `SERVICE_UUID` in primary ADV_IND (21 bytes) and 8-byte `sessionId` in
 * `ServiceData` scan response (26 bytes) with `includeDeviceName = false`, then serves unencrypted
 * READ/WRITE/NOTIFY GATT commands so a nearby receiver can wake LocalOnlyHotspot automatically.
 */
class BleProximityManager {

    private val lock = Any()
    private var sessionGeneration: Long = 0L
    private var gattServer: BluetoothGattServer? = null
    private var advertiser: BluetoothLeAdvertiser? = null
    private var advertiseCallback: AdvertiseCallback? = null
    private var workerExecutor: ExecutorService? = null
    private var controlCharacteristic: BluetoothGattCharacteristic? = null

    private val latestReplyBytes = AtomicReference(encodeBleReply("BUSY").toByteArray(StandardCharsets.UTF_8))
    private val subscribedDeviceAddresses = CopyOnWriteArraySet<String>()
    private val connectedDevicesByAddress = ConcurrentHashMap<String, BluetoothDevice>()
    private val preparedWritesByAddress = ConcurrentHashMap<String, ByteArray>()

    @SuppressLint("MissingPermission")
    fun startAdvertisingAndGatt(
        context: Context,
        sessionId: String,
        handler: BleControlHandler
    ): Boolean {
        val appCtx = context.applicationContext
        val cleanSid = sessionId.trim()
        if (cleanSid.isEmpty()) {
            handler.onAdvertisingFailed("Session ID BLE tidak boleh kosong.")
            return false
        }
        if (!hasSenderBlePermissions(appCtx)) {
            handler.onAdvertisingFailed("Izin Bluetooth sekitar belum diberikan.")
            return false
        }

        val btManager = appCtx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter = btManager?.adapter
        if (btManager == null || adapter == null || !runCatching { adapter.isEnabled }.getOrDefault(false)) {
            handler.onAdvertisingFailed("Bluetooth tidak aktif di perangkat ini.")
            return false
        }

        val leAdvertiser = runCatching { adapter.bluetoothLeAdvertiser }.getOrNull()
        if (leAdvertiser == null) {
            handler.onAdvertisingFailed("Perangkat tidak mendukung BLE Advertising.")
            return false
        }

        val generation: Long
        val executor: ExecutorService
        synchronized(lock) {
            stopLocked()
            generation = ++sessionGeneration
            executor = Executors.newSingleThreadExecutor { r ->
                Thread(r, "FerroDrop-BleGatt").apply { isDaemon = true }
            }
            workerExecutor = executor
            advertiser = leAdvertiser
            latestReplyBytes.set(encodeBleReply("BUSY").toByteArray(StandardCharsets.UTF_8))
        }

        val advCallback = object : AdvertiseCallback() {
            override fun onStartSuccess(settingsInEffect: AdvertiseSettings?) {
                val active = synchronized(lock) { generation == sessionGeneration }
                if (active) {
                    handler.onAdvertisingStarted()
                }
            }

            override fun onStartFailure(errorCode: Int) {
                val active = synchronized(lock) { generation == sessionGeneration }
                if (active) {
                    handler.onAdvertisingFailed(describeAdvertiseError(errorCode))
                }
            }
        }

        val gattCallback = object : BluetoothGattServerCallback() {
            override fun onConnectionStateChange(device: BluetoothDevice?, status: Int, newState: Int) {
                val addr = device?.address ?: return
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    connectedDevicesByAddress[addr] = device
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    connectedDevicesByAddress.remove(addr)
                    subscribedDeviceAddresses.remove(addr)
                    preparedWritesByAddress.remove(addr)
                }
            }

            override fun onServiceAdded(status: Int, service: BluetoothGattService?) {
                val isCurrent = synchronized(lock) { generation == sessionGeneration }
                if (!isCurrent) return
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    handler.onAdvertisingFailed("Gagal mendaftarkan layanan GATT BLE (status $status)")
                    stop()
                    return
                }
                startLeAdvertising(leAdvertiser, cleanSid, advCallback, handler, generation)
            }

            override fun onCharacteristicReadRequest(
                device: BluetoothDevice?,
                requestId: Int,
                offset: Int,
                characteristic: BluetoothGattCharacteristic?
            ) {
                val srv = synchronized(lock) { gattServer } ?: return
                if (device == null || characteristic?.uuid != CONTROL_CHAR_UUID) {
                    runCatching { srv.sendResponse(device, requestId, BluetoothGatt.GATT_FAILURE, offset, null) }
                    return
                }
                val full = latestReplyBytes.get()
                if (offset < 0 || offset > full.size) {
                    runCatching { srv.sendResponse(device, requestId, BluetoothGatt.GATT_INVALID_OFFSET, offset, null) }
                    return
                }
                val slice = if (offset == full.size) ByteArray(0) else full.copyOfRange(offset, full.size)
                runCatching { srv.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, slice) }
            }

            override fun onCharacteristicWriteRequest(
                device: BluetoothDevice?,
                requestId: Int,
                characteristic: BluetoothGattCharacteristic?,
                preparedWrite: Boolean,
                responseNeeded: Boolean,
                offset: Int,
                value: ByteArray?
            ) {
                val srv = synchronized(lock) { gattServer } ?: return
                if (device == null || characteristic?.uuid != CONTROL_CHAR_UUID) {
                    if (responseNeeded) {
                        runCatching { srv.sendResponse(device, requestId, BluetoothGatt.GATT_FAILURE, offset, null) }
                    }
                    return
                }

                val payload = value ?: ByteArray(0)
                if (preparedWrite) {
                    val existing = preparedWritesByAddress[device.address] ?: ByteArray(0)
                    val end = (offset.coerceAtLeast(0) + payload.size).coerceAtMost(512)
                    val next = ByteArray(maxOf(existing.size, end))
                    System.arraycopy(existing, 0, next, 0, existing.size)
                    val copyLen = (end - offset.coerceAtLeast(0)).coerceAtLeast(0)
                    if (copyLen > 0) {
                        System.arraycopy(payload, 0, next, offset.coerceAtLeast(0), copyLen)
                    }
                    preparedWritesByAddress[device.address] = next
                    if (responseNeeded) {
                        runCatching { srv.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, payload) }
                    }
                    return
                }

                if (responseNeeded) {
                    runCatching { srv.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, payload) }
                }
                dispatchIncomingBleCommand(device, payload, cleanSid, handler, generation)
            }

            override fun onExecuteWrite(device: BluetoothDevice?, requestId: Int, execute: Boolean) {
                val srv = synchronized(lock) { gattServer } ?: return
                if (device == null) return
                val buffered = preparedWritesByAddress.remove(device.address)
                runCatching { srv.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, null) }
                if (execute && buffered != null) {
                    dispatchIncomingBleCommand(device, buffered, cleanSid, handler, generation)
                }
            }

            override fun onDescriptorReadRequest(
                device: BluetoothDevice?,
                requestId: Int,
                offset: Int,
                descriptor: BluetoothGattDescriptor?
            ) {
                val srv = synchronized(lock) { gattServer } ?: return
                if (device == null || descriptor?.uuid != CCCD_UUID) {
                    runCatching { srv.sendResponse(device, requestId, BluetoothGatt.GATT_FAILURE, offset, null) }
                    return
                }
                val bytes = if (device.address in subscribedDeviceAddresses) {
                    BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                } else {
                    BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE
                }
                val slice = if (offset in 0..bytes.size) bytes.copyOfRange(offset, bytes.size) else ByteArray(0)
                runCatching { srv.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, slice) }
            }

            override fun onDescriptorWriteRequest(
                device: BluetoothDevice?,
                requestId: Int,
                descriptor: BluetoothGattDescriptor?,
                preparedWrite: Boolean,
                responseNeeded: Boolean,
                offset: Int,
                value: ByteArray?
            ) {
                val srv = synchronized(lock) { gattServer } ?: return
                if (device == null || descriptor?.uuid != CCCD_UUID) {
                    if (responseNeeded) {
                        runCatching { srv.sendResponse(device, requestId, BluetoothGatt.GATT_FAILURE, offset, null) }
                    }
                    return
                }
                val enabled = value != null && value.contentEquals(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                if (enabled) {
                    subscribedDeviceAddresses.add(device.address)
                } else {
                    subscribedDeviceAddresses.remove(device.address)
                }
                if (responseNeeded) {
                    runCatching { srv.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, value) }
                }
            }
        }

        return try {
            val server = btManager.openGattServer(appCtx, gattCallback)
            if (server == null) {
                handler.onAdvertisingFailed("Tidak dapat membuka BluetoothGattServer.")
                stop()
                return false
            }

            val controlChar = BluetoothGattCharacteristic(
                CONTROL_CHAR_UUID,
                BluetoothGattCharacteristic.PROPERTY_READ or
                    BluetoothGattCharacteristic.PROPERTY_WRITE or
                    BluetoothGattCharacteristic.PROPERTY_NOTIFY,
                BluetoothGattCharacteristic.PERMISSION_READ or
                    BluetoothGattCharacteristic.PERMISSION_WRITE
            )
            val cccd = BluetoothGattDescriptor(
                CCCD_UUID,
                BluetoothGattDescriptor.PERMISSION_READ or BluetoothGattDescriptor.PERMISSION_WRITE
            )
            controlChar.addDescriptor(cccd)

            val service = BluetoothGattService(
                SERVICE_UUID,
                BluetoothGattService.SERVICE_TYPE_PRIMARY
            )
            service.addCharacteristic(controlChar)

            synchronized(lock) {
                if (generation != sessionGeneration) {
                    runCatching { server.close() }
                    return false
                }
                gattServer = server
                controlCharacteristic = controlChar
                advertiseCallback = advCallback
            }

            val added = server.addService(service)
            if (!added) {
                handler.onAdvertisingFailed("Gagal menambahkan layanan GATT FerroDrop.")
                stop()
                return false
            }
            true
        } catch (_: SecurityException) {
            handler.onAdvertisingFailed("Izin Bluetooth ditolak oleh sistem.")
            stop()
            false
        } catch (t: Throwable) {
            handler.onAdvertisingFailed(t.localizedMessage ?: "Gagal memulai BLE Beacon.")
            stop()
            false
        }
    }

    @SuppressLint("MissingPermission")
    private fun startLeAdvertising(
        leAdvertiser: BluetoothLeAdvertiser,
        sessionId: String,
        advCallback: AdvertiseCallback,
        handler: BleControlHandler,
        generation: Long
    ) {
        val isCurrent = synchronized(lock) { generation == sessionGeneration }
        if (!isCurrent) return

        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH)
            .setConnectable(true)
            .setTimeout(0)
            .build()

        // Primary ADV_IND: 3B Flags + 18B 128-bit Service UUID = 21B (<= 31B)
        val advertiseData = AdvertiseData.Builder()
            .setIncludeDeviceName(false)
            .setIncludeTxPowerLevel(false)
            .addServiceUuid(ParcelUuid(SERVICE_UUID))
            .build()

        // Scan Response: 2B Header + 16B UUID + <=8B sessionId = <=26B (<= 31B)
        val scanResponse = AdvertiseData.Builder()
            .setIncludeDeviceName(false)
            .setIncludeTxPowerLevel(false)
            .addServiceData(ParcelUuid(SERVICE_UUID), buildBleServiceDataBytes(sessionId))
            .build()

        try {
            leAdvertiser.startAdvertising(settings, advertiseData, scanResponse, advCallback)
        } catch (_: SecurityException) {
            handler.onAdvertisingFailed("Izin BLUETOOTH_ADVERTISE ditolak.")
            stop()
        } catch (t: Throwable) {
            handler.onAdvertisingFailed(t.localizedMessage ?: "Gagal menyiarkan iklan BLE.")
            stop()
        }
    }

    private fun dispatchIncomingBleCommand(
        device: BluetoothDevice,
        payload: ByteArray,
        expectedSessionId: String,
        handler: BleControlHandler,
        generation: Long
    ) {
        val verb = parseBleCommand(payload, expectedSessionId)
        if (verb == null) {
            val errBytes = encodeBleReply("ERR", "SESSION_MISMATCH").toByteArray(StandardCharsets.UTF_8)
            latestReplyBytes.set(errBytes)
            notifyDeviceIfSubscribed(device, errBytes, generation)
            return
        }

        latestReplyBytes.set(encodeBleReply("BUSY").toByteArray(StandardCharsets.UTF_8))
        val exec = synchronized(lock) {
            if (generation == sessionGeneration) workerExecutor else null
        } ?: return

        exec.execute {
            val currentGen = synchronized(lock) { generation == sessionGeneration }
            if (!currentGen) return@execute

            val response = runCatching {
                when (verb) {
                    VERB_REQ_HOTSPOT -> handler.onRequestHotspot()
                    VERB_REQ_TUNNEL -> handler.onRequestTunnel()
                    VERB_STATUS -> handler.onStatusRequest()
                    else -> BleHotspotResponse.Error("Perintah tidak didukung")
                }
            }.getOrElse { err ->
                BleHotspotResponse.Error(err.localizedMessage ?: "Gagal memproses permintaan BLE")
            }

            val encoded = when (response) {
                is BleHotspotResponse.Hotspot ->
                    encodeBleReply("HOTSPOT", response.ssid, response.password, response.url)
                is BleHotspotResponse.Lan ->
                    encodeBleReply("LAN", response.url)
                is BleHotspotResponse.Busy ->
                    encodeBleReply("BUSY")
                is BleHotspotResponse.Error ->
                    encodeBleReply("ERR", response.message)
            }
            val replyBytes = encoded.toByteArray(StandardCharsets.UTF_8)
            latestReplyBytes.set(replyBytes)
            notifyDeviceIfSubscribed(device, replyBytes, generation)
        }
    }

    @SuppressLint("MissingPermission")
    private fun notifyDeviceIfSubscribed(
        device: BluetoothDevice,
        bytes: ByteArray,
        generation: Long
    ) {
        if (device.address !in subscribedDeviceAddresses) return
        val srv: BluetoothGattServer
        val ch: BluetoothGattCharacteristic
        synchronized(lock) {
            if (generation != sessionGeneration) return
            srv = gattServer ?: return
            ch = controlCharacteristic ?: return
        }

        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                srv.notifyCharacteristicChanged(device, ch, false, bytes)
            } else {
                @Suppress("DEPRECATION")
                ch.value = bytes
                @Suppress("DEPRECATION")
                srv.notifyCharacteristicChanged(device, ch, false)
            }
        }
    }

    fun stop() {
        synchronized(lock) {
            stopLocked()
        }
    }

    @SuppressLint("MissingPermission")
    private fun stopLocked() {
        ++sessionGeneration
        val cb = advertiseCallback
        val adv = advertiser
        advertiseCallback = null
        advertiser = null
        if (adv != null && cb != null) {
            runCatching { adv.stopAdvertising(cb) }
        }

        val srv = gattServer
        gattServer = null
        controlCharacteristic = null
        if (srv != null) {
            runCatching { srv.clearServices() }
            runCatching { srv.close() }
        }

        workerExecutor?.shutdownNow()
        workerExecutor = null
        subscribedDeviceAddresses.clear()
        connectedDevicesByAddress.clear()
        preparedWritesByAddress.clear()
        latestReplyBytes.set(encodeBleReply("BUSY").toByteArray(StandardCharsets.UTF_8))
    }

    private data class ScanMatch(
        val device: BluetoothDevice,
        val rssi: Int
    )

    companion object {
        val SERVICE_UUID: UUID = UUID.fromString("7f3e4b20-1a84-4c9d-9e12-00000000fe40")
        val CONTROL_CHAR_UUID: UUID = UUID.fromString("7f3e4b20-1a84-4c9d-9e12-00000000fe41")
        val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

        const val MAX_SERVICE_DATA_BYTES = 8
        const val VERB_REQ_HOTSPOT = "REQ_HOTSPOT"
        const val VERB_REQ_TUNNEL = "REQ_TUNNEL"
        const val VERB_STATUS = "STATUS"

        private const val REQUESTED_MTU = 247
        private const val GATT_POLL_INTERVAL_MS = 350L

        @JvmStatic
        fun buildBleCommand(verb: String, sessionId: String): ByteArray =
            com.ferrofiles.app.share.buildBleCommand(verb, sessionId)

        @JvmStatic
        fun parseBleCommand(raw: ByteArray, expectedSessionId: String): String? =
            com.ferrofiles.app.share.parseBleCommand(raw, expectedSessionId)

        @JvmStatic
        fun encodeBleReply(status: String, a: String = "", b: String = "", c: String = ""): String =
            com.ferrofiles.app.share.encodeBleReply(status, a, b, c)

        @JvmStatic
        fun decodeBleReply(raw: String): BleReply =
            com.ferrofiles.app.share.decodeBleReply(raw)

        /**
         * Returns `true` for transient Android BLE GATT failures (such as GATT_ERROR 133 or
         * early link drops before hotspot credentials arrived) that merit one immediate retry.
         */
        @JvmStatic
        fun shouldRetryBleGatt(reason: String): Boolean {
            val lower = reason.lowercase()
            return lower.contains("status 133") ||
                lower.contains("terputus") ||
                lower.contains("discovery") ||
                lower.contains("gagal mengirim")
        }

        fun requiredSenderBlePermissions(): Array<String> =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                arrayOf(
                    Manifest.permission.BLUETOOTH_ADVERTISE,
                    Manifest.permission.BLUETOOTH_CONNECT
                )
            } else {
                arrayOf(
                    Manifest.permission.BLUETOOTH,
                    Manifest.permission.BLUETOOTH_ADMIN
                )
            }

        fun requiredScannerBlePermissions(): Array<String> =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                arrayOf(
                    Manifest.permission.BLUETOOTH_SCAN,
                    Manifest.permission.BLUETOOTH_CONNECT
                )
            } else {
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.BLUETOOTH,
                    Manifest.permission.BLUETOOTH_ADMIN
                )
            }

        fun hasSenderBlePermissions(context: Context): Boolean =
            requiredSenderBlePermissions().all { perm ->
                ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
            }

        fun hasScannerBlePermissions(context: Context): Boolean =
            requiredScannerBlePermissions().all { perm ->
                ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
            }

        fun isBluetoothReady(context: Context): Boolean {
            val btManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
                ?: return false
            val adapter = btManager.adapter ?: return false
            return runCatching { adapter.isEnabled }.getOrDefault(false)
        }

        /**
         * Receiver-side proximity probe:
         * 1. Scans BLE for [SERVICE_UUID] up to [scanTimeoutMs], inspecting all callbacks for matching
         *    `ServiceData == sessionId` (or keeping an unpopulated-ServiceData candidate as fallback).
         * 2. Connects unencrypted LE GATT, requests larger MTU, subscribes to CCCD notify, writes
         *    `REQ_HOTSPOT:<sessionId>`, and waits/polls up to [gattTimeoutMs] for `HOTSPOT|...`.
         * 3. Always disconnects & closes [BluetoothGatt] in `finally`.
         */
        @SuppressLint("MissingPermission")
        suspend fun probeNearbyAndRequestHotspot(
            context: Context,
            sessionId: String,
            scanTimeoutMs: Long = 3_500L,
            gattTimeoutMs: Long = 18_000L
        ): BleProximityResult {
            val appCtx = context.applicationContext
            val cleanSid = sessionId.trim()
            if (cleanSid.isEmpty()) return BleProximityResult.NotNearby

            if (!hasScannerBlePermissions(appCtx)) {
                return BleProximityResult.BluetoothUnavailable("Izin pemindaian Bluetooth belum diberikan.")
            }
            val btManager = appCtx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
            val adapter = btManager?.adapter
            if (adapter == null || !runCatching { adapter.isEnabled }.getOrDefault(false)) {
                return BleProximityResult.BluetoothUnavailable("Bluetooth sedang nonaktif.")
            }
            val scanner = runCatching { adapter.bluetoothLeScanner }.getOrNull()
                ?: return BleProximityResult.BluetoothUnavailable("Pemindai BLE tidak tersedia.")

            val match = scanForSessionBeacon(scanner, cleanSid, scanTimeoutMs.coerceAtLeast(800L))
                ?: return BleProximityResult.NotNearby

            val perAttemptTimeout = gattTimeoutMs.coerceAtLeast(3_000L)
            val first = queryHotspotOverGatt(
                context = appCtx,
                match = match,
                sessionId = cleanSid,
                gattTimeoutMs = perAttemptTimeout
            )
            if (first is BleProximityResult.NearbyButHotspotFailed && shouldRetryBleGatt(first.reason)) {
                delay(350L)
                return queryHotspotOverGatt(
                    context = appCtx,
                    match = match,
                    sessionId = cleanSid,
                    gattTimeoutMs = perAttemptTimeout
                )
            }
            return first
        }

        @SuppressLint("MissingPermission")
        private suspend fun scanForSessionBeacon(
            scanner: BluetoothLeScanner,
            sessionId: String,
            scanTimeoutMs: Long
        ): ScanMatch? {
            val matchedDeferred = CompletableDeferred<ScanMatch?>()
            val fallbackCandidate = AtomicReference<ScanMatch?>(null)
            val serviceParcelUuid = ParcelUuid(SERVICE_UUID)

            fun inspectResult(result: ScanResult) {
                val device = result.device ?: return
                val record = result.scanRecord
                val serviceData = record?.getServiceData(serviceParcelUuid)
                if (serviceData != null) {
                    if (matchesBleServiceData(serviceData, sessionId)) {
                        matchedDeferred.complete(ScanMatch(device, result.rssi))
                    } else {
                        // Different FerroDrop session: clear if this device was stored as fallback
                        fallbackCandidate.updateAndGet { current ->
                            if (current?.device?.address == device.address) null else current
                        }
                    }
                } else {
                    val hasUuid = record?.serviceUuids?.contains(serviceParcelUuid) == true
                    if (hasUuid) {
                        fallbackCandidate.compareAndSet(null, ScanMatch(device, result.rssi))
                    }
                }
            }

            val callback = object : ScanCallback() {
                override fun onScanResult(callbackType: Int, result: ScanResult?) {
                    if (result != null) inspectResult(result)
                }

                override fun onBatchScanResults(results: MutableList<ScanResult>?) {
                    results?.forEach(::inspectResult)
                }

                override fun onScanFailed(errorCode: Int) {
                    matchedDeferred.complete(null)
                }
            }

            val filters = listOf(
                ScanFilter.Builder()
                    .setServiceUuid(serviceParcelUuid)
                    .build()
            )
            val settings = ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                .build()

            return try {
                scanner.startScan(filters, settings, callback)
                withTimeoutOrNull(scanTimeoutMs) {
                    matchedDeferred.await()
                } ?: fallbackCandidate.get()
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: SecurityException) {
                null
            } catch (_: Throwable) {
                null
            } finally {
                withContext(NonCancellable) {
                    runCatching { scanner.stopScan(callback) }
                }
            }
        }

        @SuppressLint("MissingPermission")
        private suspend fun queryHotspotOverGatt(
            context: Context,
            match: ScanMatch,
            sessionId: String,
            gattTimeoutMs: Long
        ): BleProximityResult {
            val gattRef = AtomicReference<BluetoothGatt?>(null)
            val resultDeferred = CompletableDeferred<BleProximityResult>()
            val controlCharRef = AtomicReference<BluetoothGattCharacteristic?>(null)
            val discoveryStarted = AtomicBoolean(false)
            val commandAttempted = AtomicBoolean(false)
            val commandAcked = AtomicBoolean(false)
            val opInFlight = AtomicBoolean(false)

            fun handleReplyBytes(bytes: ByteArray?) {
                if (bytes == null || bytes.isEmpty() || !commandAttempted.get()) return
                when (val reply = decodeBleReply(bytes)) {
                    is BleReply.Hotspot -> {
                        if (reply.ssid.isNotBlank()) {
                            resultDeferred.complete(
                                BleProximityResult.NearbyHotspot(
                                    ssid = reply.ssid,
                                    password = reply.password,
                                    url = reply.url,
                                    rssi = match.rssi
                                )
                            )
                        } else {
                            resultDeferred.complete(
                                BleProximityResult.NearbyButHotspotFailed(
                                    reason = "Kredensial hotspot dari pengirim kosong.",
                                    rssi = match.rssi
                                )
                            )
                        }
                    }
                    is BleReply.Lan -> {
                        resultDeferred.complete(
                            BleProximityResult.NearbyLan(url = reply.url, rssi = match.rssi)
                        )
                    }
                    is BleReply.Error -> {
                        resultDeferred.complete(
                            BleProximityResult.NearbyButHotspotFailed(
                                reason = reply.message,
                                rssi = match.rssi
                            )
                        )
                    }
                    is BleReply.Busy, is BleReply.Unknown -> {
                        // Keep polling/waiting for final hotspot credentials
                    }
                }
            }

            fun sendHotspotCommand(gatt: BluetoothGatt, char: BluetoothGattCharacteristic) {
                if (!commandAttempted.compareAndSet(false, true)) return
                val cmdBytes = buildBleCommand(VERB_REQ_HOTSPOT, sessionId)
                opInFlight.set(true)
                val dispatched = runCatching {
                    writeCharacteristicCompat(gatt, char, cmdBytes)
                }.getOrDefault(false)
                if (!dispatched) {
                    opInFlight.set(false)
                    resultDeferred.complete(
                        BleProximityResult.NearbyButHotspotFailed(
                            reason = "Gagal mengirim permintaan hotspot via GATT.",
                            rssi = match.rssi
                        )
                    )
                }
            }

            val gattCallback = object : BluetoothGattCallback() {
                override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
                    if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                        val mtuRequested = runCatching { gatt.requestMtu(REQUESTED_MTU) }.getOrDefault(false)
                        if (!mtuRequested && discoveryStarted.compareAndSet(false, true)) {
                            if (!runCatching { gatt.discoverServices() }.getOrDefault(false)) {
                                resultDeferred.complete(
                                    BleProximityResult.NearbyButHotspotFailed(
                                        reason = "Gagal memulai discovery layanan GATT.",
                                        rssi = match.rssi
                                    )
                                )
                            }
                        }
                    } else if (newState == BluetoothProfile.STATE_DISCONNECTED || status != BluetoothGatt.GATT_SUCCESS) {
                        if (!resultDeferred.isCompleted) {
                            resultDeferred.complete(
                                BleProximityResult.NearbyButHotspotFailed(
                                    reason = "Koneksi BLE GATT terputus (status $status).",
                                    rssi = match.rssi
                                )
                            )
                        }
                    }
                }

                override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
                    if (discoveryStarted.compareAndSet(false, true)) {
                        if (!runCatching { gatt.discoverServices() }.getOrDefault(false)) {
                            resultDeferred.complete(
                                BleProximityResult.NearbyButHotspotFailed(
                                    reason = "Gagal menemukan layanan GATT.",
                                    rssi = match.rssi
                                )
                            )
                        }
                    }
                }

                override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
                    if (status != BluetoothGatt.GATT_SUCCESS) {
                        resultDeferred.complete(
                            BleProximityResult.NearbyButHotspotFailed(
                                reason = "Discovery layanan BLE gagal (status $status).",
                                rssi = match.rssi
                            )
                        )
                        return
                    }
                    val char = gatt.getService(SERVICE_UUID)?.getCharacteristic(CONTROL_CHAR_UUID)
                    if (char == null) {
                        resultDeferred.complete(
                            BleProximityResult.NearbyButHotspotFailed(
                                reason = "Karakteristik kontrol FerroDrop tidak tersedia.",
                                rssi = match.rssi
                            )
                        )
                        return
                    }
                    controlCharRef.set(char)
                    runCatching { gatt.setCharacteristicNotification(char, true) }
                    val cccd = char.getDescriptor(CCCD_UUID)
                    if (cccd != null) {
                        opInFlight.set(true)
                        val wroteDesc = runCatching {
                            writeDescriptorCompat(
                                gatt,
                                cccd,
                                BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                            )
                        }.getOrDefault(false)
                        if (!wroteDesc) {
                            opInFlight.set(false)
                            sendHotspotCommand(gatt, char)
                        }
                    } else {
                        sendHotspotCommand(gatt, char)
                    }
                }

                override fun onDescriptorWrite(
                    gatt: BluetoothGatt,
                    descriptor: BluetoothGattDescriptor,
                    status: Int
                ) {
                    opInFlight.set(false)
                    controlCharRef.get()?.let { char ->
                        sendHotspotCommand(gatt, char)
                    }
                }

                override fun onCharacteristicWrite(
                    gatt: BluetoothGatt,
                    characteristic: BluetoothGattCharacteristic,
                    status: Int
                ) {
                    opInFlight.set(false)
                    if (status != BluetoothGatt.GATT_SUCCESS) {
                        resultDeferred.complete(
                            BleProximityResult.NearbyButHotspotFailed(
                                reason = "Perintah BLE ditolak (status $status).",
                                rssi = match.rssi
                            )
                        )
                    } else {
                        commandAcked.set(true)
                    }
                }

                override fun onCharacteristicChanged(
                    gatt: BluetoothGatt,
                    characteristic: BluetoothGattCharacteristic,
                    value: ByteArray
                ) {
                    handleReplyBytes(value)
                }

                @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
                override fun onCharacteristicChanged(
                    gatt: BluetoothGatt,
                    characteristic: BluetoothGattCharacteristic
                ) {
                    @Suppress("DEPRECATION")
                    handleReplyBytes(characteristic.value)
                }

                override fun onCharacteristicRead(
                    gatt: BluetoothGatt,
                    characteristic: BluetoothGattCharacteristic,
                    value: ByteArray,
                    status: Int
                ) {
                    opInFlight.set(false)
                    if (status == BluetoothGatt.GATT_SUCCESS) {
                        handleReplyBytes(value)
                    }
                }

                @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
                override fun onCharacteristicRead(
                    gatt: BluetoothGatt,
                    characteristic: BluetoothGattCharacteristic,
                    status: Int
                ) {
                    opInFlight.set(false)
                    if (status == BluetoothGatt.GATT_SUCCESS) {
                        @Suppress("DEPRECATION")
                        handleReplyBytes(characteristic.value)
                    }
                }
            }

            return try {
                val gatt = match.device.connectGatt(
                    context,
                    false,
                    gattCallback,
                    BluetoothDevice.TRANSPORT_LE
                )
                if (gatt == null) {
                    return BleProximityResult.NearbyButHotspotFailed(
                        reason = "Tidak dapat memulai koneksi BLE GATT.",
                        rssi = match.rssi
                    )
                }
                gattRef.set(gatt)

                withTimeoutOrNull(gattTimeoutMs) {
                    coroutineScope {
                        val mtuWatchdog = launch(Dispatchers.IO) {
                            delay(1_200L)
                            if (!resultDeferred.isCompleted &&
                                controlCharRef.get() == null &&
                                discoveryStarted.compareAndSet(false, true)
                            ) {
                                runCatching { gatt.discoverServices() }
                            }
                        }
                        val poller = launch(Dispatchers.IO) {
                            while (isActive && !resultDeferred.isCompleted) {
                                if (commandAcked.get()) {
                                    val ch = controlCharRef.get()
                                    if (ch != null && opInFlight.compareAndSet(false, true)) {
                                        val readOk = runCatching {
                                            gatt.readCharacteristic(ch)
                                        }.getOrDefault(false)
                                        if (!readOk) {
                                            opInFlight.set(false)
                                        }
                                    }
                                    delay(GATT_POLL_INTERVAL_MS)
                                } else {
                                    delay(50L)
                                }
                            }
                        }
                        try {
                            resultDeferred.await()
                        } finally {
                            mtuWatchdog.cancel()
                            poller.cancel()
                        }
                    }
                } ?: BleProximityResult.NearbyButHotspotFailed(
                    reason = "Timeout menunggu respons Hotspot via BLE.",
                    rssi = match.rssi
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: SecurityException) {
                BleProximityResult.BluetoothUnavailable("Izin Bluetooth connect ditolak.")
            } catch (t: Throwable) {
                BleProximityResult.NearbyButHotspotFailed(
                    reason = t.localizedMessage ?: "Kegagalan BLE GATT.",
                    rssi = match.rssi
                )
            } finally {
                withContext(NonCancellable) {
                    val g = gattRef.getAndSet(null)
                    if (g != null) {
                        runCatching { g.disconnect() }
                        runCatching { g.close() }
                    }
                }
            }
        }

        @SuppressLint("MissingPermission")
        private fun writeCharacteristicCompat(
            gatt: BluetoothGatt,
            char: BluetoothGattCharacteristic,
            bytes: ByteArray
        ): Boolean {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                gatt.writeCharacteristic(
                    char,
                    bytes,
                    BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                ) == BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                char.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                @Suppress("DEPRECATION")
                char.value = bytes
                @Suppress("DEPRECATION")
                gatt.writeCharacteristic(char)
            }
        }

        @SuppressLint("MissingPermission")
        private fun writeDescriptorCompat(
            gatt: BluetoothGatt,
            descriptor: BluetoothGattDescriptor,
            bytes: ByteArray
        ): Boolean {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                gatt.writeDescriptor(descriptor, bytes) == BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                descriptor.value = bytes
                @Suppress("DEPRECATION")
                gatt.writeDescriptor(descriptor)
            }
        }

        private fun describeAdvertiseError(errorCode: Int): String = when (errorCode) {
            AdvertiseCallback.ADVERTISE_FAILED_DATA_TOO_LARGE ->
                "Data BLE terlalu besar (>31 byte)."
            AdvertiseCallback.ADVERTISE_FAILED_TOO_MANY_ADVERTISERS ->
                "Terlalu banyak iklan BLE aktif di perangkat."
            AdvertiseCallback.ADVERTISE_FAILED_ALREADY_STARTED ->
                "Siaran BLE sudah berjalan."
            AdvertiseCallback.ADVERTISE_FAILED_FEATURE_UNSUPPORTED ->
                "Perangkat tidak mendukung fitur BLE Peripheral."
            else ->
                "Gagal menyiarkan BLE Beacon (kode $errorCode)."
        }
    }
}
