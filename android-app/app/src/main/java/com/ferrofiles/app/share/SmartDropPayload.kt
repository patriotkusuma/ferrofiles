package com.ferrofiles.app.share

import java.net.URI
import java.security.SecureRandom
import java.util.Locale

const val SMART_DROP_QR_PREFIX = "FERRODROP1:"

data class SmartDropPayload(
    val version: Int = 1,
    val sessionId: String,
    val deviceName: String,
    val pin: String? = null,
    val lanUrls: List<String> = emptyList(),
    val hotspotSsid: String? = null,
    val hotspotPassword: String? = null,
    val hotspotUrl: String? = null,
    val tunnelUrl: String? = null,
    val bleActive: Boolean = false
)

sealed class SmartDropParseResult {
    data class SmartPayload(val payload: SmartDropPayload) : SmartDropParseResult()
    data class WebUrl(val url: String, val pin: String?) : SmartDropParseResult()
    data class WifiCredentials(val ssid: String, val password: String) : SmartDropParseResult()
    data class Unsupported(val raw: String) : SmartDropParseResult()
}

private val sessionRandom = SecureRandom()

/**
 * Generates an 8-character lowercase hex session ID (8 UTF-8 bytes),
 * fitting cleanly inside legacy 31-byte BLE ServiceData packets.
 */
fun generateSmartSessionId(): String {
    val bytes = ByteArray(4)
    sessionRandom.nextBytes(bytes)
    return bytes.joinToString("") { "%02x".format(Locale.US, it.toInt() and 0xFF) }
}

/**
 * Encodes a [SmartDropPayload] as `"FERRODROP1:<compact-json>"`, omitting null fields cleanly.
 */
fun encodeSmartDropQr(payload: SmartDropPayload): String {
    val sb = StringBuilder(256)
    sb.append(SMART_DROP_QR_PREFIX)
    sb.append('{')
    sb.append("\"version\":").append(payload.version)
    sb.append(",\"sessionId\":\"").append(FerroJson.escapeString(payload.sessionId)).append('"')
    sb.append(",\"deviceName\":\"").append(FerroJson.escapeString(payload.deviceName)).append('"')
    if (payload.pin != null) {
        sb.append(",\"pin\":\"").append(FerroJson.escapeString(payload.pin)).append('"')
    }
    val cleanLanUrls = payload.lanUrls.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    sb.append(",\"lanUrls\":[")
    cleanLanUrls.forEachIndexed { idx, url ->
        if (idx > 0) sb.append(',')
        sb.append('"').append(FerroJson.escapeString(url)).append('"')
    }
    sb.append(']')
    if (payload.hotspotSsid != null) {
        sb.append(",\"hotspotSsid\":\"").append(FerroJson.escapeString(payload.hotspotSsid)).append('"')
    }
    if (payload.hotspotPassword != null) {
        sb.append(",\"hotspotPassword\":\"").append(FerroJson.escapeString(payload.hotspotPassword)).append('"')
    }
    if (payload.hotspotUrl != null) {
        sb.append(",\"hotspotUrl\":\"").append(FerroJson.escapeString(payload.hotspotUrl)).append('"')
    }
    if (payload.tunnelUrl != null) {
        sb.append(",\"tunnelUrl\":\"").append(FerroJson.escapeString(payload.tunnelUrl)).append('"')
    }
    sb.append(",\"bleActive\":").append(payload.bleActive)
    sb.append('}')
    return sb.toString()
}

/**
 * Decodes `FERRODROP1:...`, `http(s)://...` (separating `?pin=` from the base URL),
 * and standard `WIFI:...` QR payloads on pure JVM without Android framework dependencies.
 */
fun decodeSmartDropQr(raw: String): SmartDropParseResult {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return SmartDropParseResult.Unsupported(raw)

    if (trimmed.startsWith(SMART_DROP_QR_PREFIX)) {
        return decodeFerroDropPayload(trimmed.substring(SMART_DROP_QR_PREFIX.length), raw)
    }

    if (trimmed.startsWith("WIFI:", ignoreCase = true)) {
        return decodeWifiQr(trimmed, raw)
    }

    if (trimmed.startsWith("http://", ignoreCase = true) ||
        trimmed.startsWith("https://", ignoreCase = true)
    ) {
        return decodeWebUrl(trimmed, raw)
    }

    return SmartDropParseResult.Unsupported(raw)
}

private fun decodeFerroDropPayload(jsonText: String, raw: String): SmartDropParseResult {
    val obj = FerroJson.parseObjectOrNull(jsonText) ?: return SmartDropParseResult.Unsupported(raw)
    val sessionId = (obj["sessionId"] as? String)?.trim()
    if (sessionId.isNullOrEmpty()) return SmartDropParseResult.Unsupported(raw)

    val version = (obj["version"] as? Number)?.toInt() ?: 1
    val deviceName = (obj["deviceName"] as? String) ?: ""
    val pin = obj["pin"] as? String
    val lanUrls = (obj["lanUrls"] as? List<*>)
        ?.mapNotNull { (it as? String)?.trim()?.takeIf { s -> s.isNotEmpty() } }
        ?.distinct()
        ?: emptyList()
    val hotspotSsid = obj["hotspotSsid"] as? String
    val hotspotPassword = obj["hotspotPassword"] as? String
    val hotspotUrl = obj["hotspotUrl"] as? String
    val tunnelUrl = obj["tunnelUrl"] as? String
    val bleActive = (obj["bleActive"] as? Boolean) ?: false

    return SmartDropParseResult.SmartPayload(
        SmartDropPayload(
            version = version,
            sessionId = sessionId,
            deviceName = deviceName,
            pin = pin,
            lanUrls = lanUrls,
            hotspotSsid = hotspotSsid,
            hotspotPassword = hotspotPassword,
            hotspotUrl = hotspotUrl,
            tunnelUrl = tunnelUrl,
            bleActive = bleActive
        )
    )
}

private fun decodeWebUrl(trimmed: String, raw: String): SmartDropParseResult {
    // Support multi-line "Salin Link + PIN" text: "<url>\nPIN: 1234"
    val lines = trimmed.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
    val urlLine = lines.firstOrNull() ?: return SmartDropParseResult.Unsupported(raw)
    if (urlLine.any { it.isWhitespace() }) return SmartDropParseResult.Unsupported(raw)

    var linePin: String? = null
    if (lines.size >= 2) {
        val pinMatch = Regex("^PIN\\s*[:=]\\s*(\\S+)$", RegexOption.IGNORE_CASE).matchEntire(lines[1])
        if (pinMatch != null) {
            linePin = pinMatch.groupValues[1].trim()
        } else {
            return SmartDropParseResult.Unsupported(raw)
        }
    }

    val uri = runCatching { URI(urlLine) }.getOrNull()
        ?: return SmartDropParseResult.Unsupported(raw)
    val scheme = uri.scheme?.lowercase(Locale.US)
    if (scheme != "http" && scheme != "https") return SmartDropParseResult.Unsupported(raw)
    if (uri.host.isNullOrBlank()) return SmartDropParseResult.Unsupported(raw)

    val rawQuery = uri.rawQuery
    var queryPin: String? = null
    val keptParams = mutableListOf<String>()
    if (!rawQuery.isNullOrEmpty()) {
        for (pair in rawQuery.split('&')) {
            if (pair.isEmpty()) continue
            val eq = pair.indexOf('=')
            val rawKey = if (eq >= 0) pair.substring(0, eq) else pair
            val decodedKey = percentDecodeUtf8(rawKey)
            if (decodedKey.equals("pin", ignoreCase = true)) {
                val rawVal = if (eq >= 0) pair.substring(eq + 1) else ""
                queryPin = percentDecodeUtf8(rawVal).takeIf { it.isNotEmpty() }
            } else {
                keptParams.add(pair)
            }
        }
    }

    val authority = uri.rawAuthority ?: return SmartDropParseResult.Unsupported(raw)
    val rawPath = uri.rawPath.orEmpty().let { path ->
        if (path == "/") "" else path
    }
    val rebuiltQuery = if (keptParams.isEmpty()) "" else "?" + keptParams.joinToString("&")
    val rebuiltFragment = uri.rawFragment?.let { "#$it" }.orEmpty()
    val cleanBaseUrl = "$scheme://$authority$rawPath$rebuiltQuery$rebuiltFragment"

    return SmartDropParseResult.WebUrl(
        url = cleanBaseUrl,
        pin = queryPin ?: linePin
    )
}

private fun decodeWifiQr(trimmed: String, raw: String): SmartDropParseResult {
    val body = trimmed.substring(5)
    val segments = splitUnescapedSemicolons(body)
    var ssid: String? = null
    var password = ""
    var authType = ""

    for (segment in segments) {
        if (segment.isEmpty()) continue
        val colonIdx = findFirstUnescapedColon(segment)
        if (colonIdx <= 0) continue
        val key = segment.substring(0, colonIdx).trim().uppercase(Locale.US)
        val rawVal = segment.substring(colonIdx + 1)
        when (key) {
            "S" -> ssid = unescapeWifiQrField(rawVal)
            "P" -> password = unescapeWifiQrField(rawVal)
            "T" -> authType = unescapeWifiQrField(rawVal).lowercase(Locale.US)
        }
    }

    val finalSsid = ssid?.takeIf { it.isNotBlank() } ?: return SmartDropParseResult.Unsupported(raw)
    val finalPass = if (authType == "nopass") "" else password
    return SmartDropParseResult.WifiCredentials(
        ssid = finalSsid,
        password = finalPass
    )
}

private fun splitUnescapedSemicolons(input: String): List<String> {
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
        if (ch == ';') {
            parts.add(current.toString())
            current.setLength(0)
        } else {
            current.append(ch)
        }
        i++
    }
    if (current.isNotEmpty()) {
        parts.add(current.toString())
    }
    return parts
}

private fun findFirstUnescapedColon(segment: String): Int {
    var i = 0
    while (i < segment.length) {
        val ch = segment[i]
        if (ch == '\\' && i + 1 < segment.length) {
            i += 2
            continue
        }
        if (ch == ':') return i
        i++
    }
    return -1
}

/**
 * Unescapes ZXing `WIFI:` fields (`\\`, `\;`, `\,`, `\:`, `\"`) in a single pass.
 */
fun unescapeWifiQrField(value: String): String {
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

/**
 * Minimal RFC 8259 pure-Kotlin JSON parser and string escaper so QR and Manifest codecs
 * execute cleanly on both JVM unit tests and Android without `org.json` stub issues.
 */
internal object FerroJson {

    private const val MAX_DEPTH = 32

    fun escapeString(s: String): String {
        val sb = StringBuilder(s.length + 8)
        for (ch in s) {
            when (ch) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (ch.code < 0x20) {
                    sb.append(String.format(Locale.US, "\\u%04x", ch.code))
                } else {
                    sb.append(ch)
                }
            }
        }
        return sb.toString()
    }

    fun parseObjectOrNull(json: String): Map<String, Any?>? {
        return runCatching {
            val parser = Parser(json)
            val root = parser.parseValue(0)
            parser.skipWhitespace()
            if (!parser.isAtEnd()) return null
            @Suppress("UNCHECKED_CAST")
            root as? Map<String, Any?>
        }.getOrNull()
    }

    private class Parser(private val src: String) {
        private var pos = 0

        fun isAtEnd(): Boolean = pos >= src.length

        fun skipWhitespace() {
            while (pos < src.length) {
                when (src[pos]) {
                    ' ', '\t', '\r', '\n' -> pos++
                    else -> return
                }
            }
        }

        fun parseValue(depth: Int): Any? {
            if (depth > MAX_DEPTH) throw IllegalArgumentException("JSON too deep")
            skipWhitespace()
            if (pos >= src.length) throw IllegalArgumentException("Unexpected EOF")
            return when (val ch = src[pos]) {
                '{' -> parseObject(depth + 1)
                '[' -> parseArray(depth + 1)
                '"' -> parseString()
                't' -> parseLiteral("true", true)
                'f' -> parseLiteral("false", false)
                'n' -> parseLiteral("null", null)
                '-', in '0'..'9' -> parseNumber()
                else -> throw IllegalArgumentException("Unexpected char '$ch' at $pos")
            }
        }

        private fun parseObject(depth: Int): Map<String, Any?> {
            pos++ // '{'
            skipWhitespace()
            val map = LinkedHashMap<String, Any?>()
            if (pos < src.length && src[pos] == '}') {
                pos++
                return map
            }
            while (true) {
                skipWhitespace()
                if (pos >= src.length || src[pos] != '"') {
                    throw IllegalArgumentException("Expected object key at $pos")
                }
                val key = parseString()
                skipWhitespace()
                if (pos >= src.length || src[pos] != ':') {
                    throw IllegalArgumentException("Expected ':' at $pos")
                }
                pos++
                val value = parseValue(depth)
                map[key] = value
                skipWhitespace()
                if (pos >= src.length) throw IllegalArgumentException("Unterminated object")
                when (src[pos]) {
                    ',' -> pos++
                    '}' -> {
                        pos++
                        return map
                    }
                    else -> throw IllegalArgumentException("Expected ',' or '}' at $pos")
                }
            }
        }

        private fun parseArray(depth: Int): List<Any?> {
            pos++ // '['
            skipWhitespace()
            val list = ArrayList<Any?>()
            if (pos < src.length && src[pos] == ']') {
                pos++
                return list
            }
            while (true) {
                list.add(parseValue(depth))
                skipWhitespace()
                if (pos >= src.length) throw IllegalArgumentException("Unterminated array")
                when (src[pos]) {
                    ',' -> pos++
                    ']' -> {
                        pos++
                        return list
                    }
                    else -> throw IllegalArgumentException("Expected ',' or ']' at $pos")
                }
            }
        }

        private fun parseString(): String {
            pos++ // opening '"'
            val sb = StringBuilder()
            while (pos < src.length) {
                val ch = src[pos++]
                when {
                    ch == '"' -> return sb.toString()
                    ch == '\\' -> {
                        if (pos >= src.length) throw IllegalArgumentException("Incomplete escape")
                        when (val esc = src[pos++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > src.length) throw IllegalArgumentException("Incomplete unicode escape")
                                val hex = src.substring(pos, pos + 4)
                                pos += 4
                                sb.append(hex.toInt(16).toChar())
                            }
                            else -> throw IllegalArgumentException("Invalid escape \\$esc")
                        }
                    }
                    ch.code < 0x20 -> throw IllegalArgumentException("Unescaped control char")
                    else -> sb.append(ch)
                }
            }
            throw IllegalArgumentException("Unterminated string")
        }

        private fun parseLiteral(literal: String, result: Any?): Any? {
            if (!src.startsWith(literal, pos)) {
                throw IllegalArgumentException("Expected '$literal' at $pos")
            }
            pos += literal.length
            return result
        }

        private fun parseNumber(): Number {
            val start = pos
            if (src[pos] == '-') pos++
            if (pos >= src.length || src[pos] !in '0'..'9') {
                throw IllegalArgumentException("Invalid number at $start")
            }
            if (src[pos] == '0') {
                pos++
            } else {
                while (pos < src.length && src[pos] in '0'..'9') pos++
            }
            var isFloat = false
            if (pos < src.length && src[pos] == '.') {
                isFloat = true
                pos++
                if (pos >= src.length || src[pos] !in '0'..'9') {
                    throw IllegalArgumentException("Invalid fraction at $pos")
                }
                while (pos < src.length && src[pos] in '0'..'9') pos++
            }
            if (pos < src.length && (src[pos] == 'e' || src[pos] == 'E')) {
                isFloat = true
                pos++
                if (pos < src.length && (src[pos] == '+' || src[pos] == '-')) pos++
                if (pos >= src.length || src[pos] !in '0'..'9') {
                    throw IllegalArgumentException("Invalid exponent at $pos")
                }
                while (pos < src.length && src[pos] in '0'..'9') pos++
            }
            val token = src.substring(start, pos)
            return if (isFloat) token.toDouble() else token.toLong()
        }
    }
}
