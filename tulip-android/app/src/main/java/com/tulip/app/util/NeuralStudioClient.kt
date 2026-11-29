package com.tulip.app.util

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.util.Log
import com.tulip.app.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException
import java.net.URL
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Zero-dependency HTTP + UDP client for Tulip's local PC Studio (`tulip_studio_server.py`).
 */
object NeuralStudioClient {

    const val DEFAULT_HTTP_PORT = 8765
    const val DEFAULT_UDP_PORT = 8766
    const val STUDIO_MAX_LONG_EDGE = 1024
    const val STUDIO_DIM_MULTIPLE = 32
    const val DISCOVERY_REQUEST_PAYLOAD = "TULIP_STUDIO_DISCOVER"
    private const val DISCOVERY_ACK_PREFIX = "TULIP_STUDIO_ACK|"
    private const val DISCOVERY_BEACON_PREFIX = "TULIP_STUDIO_BEACON|"
    private const val TAG = "NeuralStudioClient"

    /**
     * Computes aspect-preserving target dimensions for PC Studio (`1024 px` long edge,
     * rounded to multiples of 32, clamped to `[256, maxLongEdge]`).
     */
    fun computeStudioTargetDimensions(
        srcWidth: Int,
        srcHeight: Int,
        maxLongEdge: Int = STUDIO_MAX_LONG_EDGE,
        multiple: Int = STUDIO_DIM_MULTIPLE
    ): Pair<Int, Int> {
        if (srcWidth <= 0 || srcHeight <= 0) {
            return maxLongEdge to maxLongEdge
        }
        val longEdge = max(srcWidth, srcHeight)
        val scale = maxLongEdge.toFloat() / longEdge.toFloat()
        val rawW = max(256f, srcWidth * scale)
        val rawH = max(256f, srcHeight * scale)

        fun roundMult(v: Float): Int {
            val rounded = (v / multiple.toFloat()).roundToInt() * multiple
            return rounded.coerceIn(256, maxLongEdge)
        }
        return roundMult(rawW) to roundMult(rawH)
    }

    /**
     * Parses `"TULIP_STUDIO_ACK|8765"` or `"TULIP_STUDIO_BEACON|8765"` and returns the HTTP port,
     * or `null` if the payload is unrecognized or out of range.
     */
    fun parseDiscoveryPacket(payload: String): Int? {
        val trimmed = payload.trim()
        val rawPort = when {
            trimmed.startsWith(DISCOVERY_ACK_PREFIX) ->
                trimmed.removePrefix(DISCOVERY_ACK_PREFIX)
            trimmed.startsWith(DISCOVERY_BEACON_PREFIX) ->
                trimmed.removePrefix(DISCOVERY_BEACON_PREFIX)
            else -> return null
        }
        val port = rawPort.toIntOrNull() ?: return null
        return if (port in 1..65535) port else null
    }

    data class StudioStyleTile(
        val id: String,
        val name: String,
        val shortCode: String
    )

    data class StudioHealthInfo(
        val isOk: Boolean,
        val styleCatalog: List<StudioStyleTile>? = null,
        val activeStyle: String? = null,
        val queuedStyles: List<String> = emptyList()
    )

    fun parseStyleCatalogJson(jsonArrayStr: String): List<StudioStyleTile> {
        return try {
            val arr = JSONArray(jsonArrayStr)
            val list = ArrayList<StudioStyleTile>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("id", "").trim()
                val name = obj.optString("name", "").trim()
                val shortCode = obj.optString("short_code", "").trim()
                if (id.isNotEmpty() && name.isNotEmpty()) {
                    list.add(
                        StudioStyleTile(
                            id = id,
                            name = name,
                            shortCode = shortCode.ifEmpty { id.take(2).uppercase() }
                        )
                    )
                }
            }
            list
        } catch (_: Throwable) {
            emptyList()
        }
    }

    fun serializeStyleCatalogJson(tiles: List<StudioStyleTile>): String {
        val arr = JSONArray()
        for (t in tiles) {
            val obj = JSONObject()
            obj.put("id", t.id)
            obj.put("name", t.name)
            obj.put("short_code", t.shortCode)
            arr.put(obj)
        }
        return arr.toString()
    }

    /**
     * Parses a host string like `"192.168.1.5:8765"`, `"192.168.1.5"`, or `"http://192.168.1.5:8765/"`
     * into `(host, port)`. Returns `null` if blank or invalid.
     */
    fun parseHostAndPort(raw: String, defaultPort: Int = DEFAULT_HTTP_PORT): Pair<String, Int>? {
        val cleaned = raw.trim()
            .removePrefix("http://")
            .removePrefix("https://")
            .substringBefore("/")
            .trim()
        if (cleaned.isEmpty()) return null

        val colonIdx = cleaned.lastIndexOf(':')
        return if (colonIdx in 1 until cleaned.lastIndex) {
            val host = cleaned.substring(0, colonIdx).trim()
            val portStr = cleaned.substring(colonIdx + 1).trim()
            val port = portStr.toIntOrNull()
            if (host.isNotEmpty() && port != null && port in 1..65535) {
                host to port
            } else {
                null
            }
        } else if (colonIdx == -1) {
            cleaned to defaultPort
        } else {
            null
        }
    }

    fun formatHostAndPort(host: String, port: Int): String {
        return if (port == DEFAULT_HTTP_PORT) host else "$host:$port"
    }

    /**
     * Fetches `http://[host]:[port]/styles` and returns the parsed style catalog, or `null` on failure.
     */
    suspend fun fetchStyleCatalog(
        host: String,
        port: Int = DEFAULT_HTTP_PORT,
        timeoutMs: Int = 2500
    ): List<StudioStyleTile>? = withContext(Dispatchers.IO) {
        if (host.isBlank()) return@withContext null
        var conn: HttpURLConnection? = null
        try {
            val url = URL("http://$host:$port/styles")
            conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                useCaches = false
            }
            if (conn.responseCode != HttpURLConnection.HTTP_OK) {
                return@withContext null
            }
            val body = conn.inputStream.bufferedReader().use { it.readText() }.trim()
            if (body.startsWith("[")) {
                parseStyleCatalogJson(body)
            } else {
                val obj = runCatching { JSONObject(body) }.getOrNull() ?: return@withContext null
                val arr = obj.optJSONArray("styles") ?: obj.optJSONArray("style_catalog")
                arr?.let { parseStyleCatalogJson(it.toString()) }
            }
        } catch (_: Throwable) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    /**
     * Sends `POST /theme` with JSON `{"theme_id": "<themeId>"}` to PC Studio.
     */
    suspend fun syncTheme(
        baseUrl: String,
        themeId: String,
        timeoutMs: Int = 1500
    ): Boolean = withContext(Dispatchers.IO) {
        val cleanBase = baseUrl.trim().trimEnd('/')
        if (cleanBase.isBlank() || themeId.isBlank()) return@withContext false
        var conn: HttpURLConnection? = null
        try {
            val url = URL("$cleanBase/theme")
            conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                useCaches = false
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
            }
            val payload = JSONObject().put("theme_id", themeId).toString().toByteArray(Charsets.UTF_8)
            conn.outputStream.use { it.write(payload) }
            conn.responseCode in 200..299
        } catch (_: Throwable) {
            false
        } finally {
            conn?.disconnect()
        }
    }

    suspend fun syncTheme(
        host: String,
        port: Int = DEFAULT_HTTP_PORT,
        themeId: String,
        timeoutMs: Int = 1500
    ): Boolean {
        if (host.isBlank()) return false
        return syncTheme("http://$host:$port", themeId, timeoutMs)
    }

    /**
     * Probes `http://[host]:[port]/health` with [timeoutMs].
     */
    suspend fun probeHealth(
        host: String,
        port: Int = DEFAULT_HTTP_PORT,
        timeoutMs: Int = 1500
    ): Boolean = fetchHealthInfo(host, port, timeoutMs).isOk

    /**
     * Fetches `http://[host]:[port]/health` and parses `style_catalog` if present.
     */
    suspend fun fetchHealthInfo(
        host: String,
        port: Int = DEFAULT_HTTP_PORT,
        timeoutMs: Int = 1500
    ): StudioHealthInfo = withContext(Dispatchers.IO) {
        if (host.isBlank()) return@withContext StudioHealthInfo(false, null)
        var conn: HttpURLConnection? = null
        try {
            val url = URL("http://$host:$port/health")
            conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                useCaches = false
            }
            if (conn.responseCode != HttpURLConnection.HTTP_OK) {
                return@withContext StudioHealthInfo(false, null)
            }
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            if (!body.contains("\"ok\"")) {
                return@withContext StudioHealthInfo(false, null)
            }
            val obj = runCatching { JSONObject(body) }.getOrNull()
            val catalog = obj?.optJSONArray("style_catalog")?.let { parseStyleCatalogJson(it.toString()) }
            val activeStyle = obj?.optString("active_style", "")?.trim()
                ?.takeIf { it.isNotEmpty() && it != "null" }
            val queuedStyles = buildList {
                val arr = obj?.optJSONArray("queued_styles")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val s = arr.optString(i, "").trim()
                        if (s.isNotEmpty()) add(s)
                    }
                }
            }
            StudioHealthInfo(
                isOk = true,
                styleCatalog = catalog,
                activeStyle = activeStyle,
                queuedStyles = queuedStyles
            )
        } catch (_: Throwable) {
            StudioHealthInfo(false, null)
        } finally {
            conn?.disconnect()
        }
    }

    /**
     * Resolves a reachable PC Studio `(host, port)` target respecting [autoDiscover] and [manualHost]:
     * - When [autoDiscover] is `true`:
     *   1. `127.0.0.1:8765` (600 ms, instant for `adb reverse`)
     *   2. [manualHost] (1500 ms, if configured)
     *   3. [lastSavedHost] (1500 ms)
     *   4. Multi-interface UDP `8766` discovery (`TULIP_STUDIO_DISCOVER` + beacon listen for 1200 ms)
     * - When [autoDiscover] is `false`:
     *   1. [manualHost] (1500 ms, if configured)
     *   2. `127.0.0.1:8765` (600 ms, only if [manualHost] is blank)
     */
    suspend fun resolveStudioTarget(
        lastSavedHost: String?,
        autoDiscover: Boolean = true,
        manualHost: String = ""
    ): Pair<String, Int>? = withContext(Dispatchers.IO) {
        val parsedManual = parseHostAndPort(manualHost)
        if (!autoDiscover) {
            if (parsedManual != null) {
                if (probeHealth(parsedManual.first, parsedManual.second, timeoutMs = 1500)) {
                    return@withContext parsedManual
                }
                return@withContext null
            }
            if (probeHealth("127.0.0.1", DEFAULT_HTTP_PORT, timeoutMs = 600)) {
                return@withContext "127.0.0.1" to DEFAULT_HTTP_PORT
            }
            return@withContext null
        }

        if (probeHealth("127.0.0.1", DEFAULT_HTTP_PORT, timeoutMs = 600)) {
            return@withContext "127.0.0.1" to DEFAULT_HTTP_PORT
        }
        if (parsedManual != null && parsedManual != ("127.0.0.1" to DEFAULT_HTTP_PORT)) {
            if (probeHealth(parsedManual.first, parsedManual.second, timeoutMs = 1500)) {
                return@withContext parsedManual
            }
        }
        val parsedSaved = lastSavedHost?.let { parseHostAndPort(it) }
        if (parsedSaved != null &&
            parsedSaved != ("127.0.0.1" to DEFAULT_HTTP_PORT) &&
            parsedSaved != parsedManual
        ) {
            if (probeHealth(parsedSaved.first, parsedSaved.second, timeoutMs = 1500)) {
                return@withContext parsedSaved
            }
        }
        discoverViaUdp()?.let { it to DEFAULT_HTTP_PORT }
    }

    /**
     * Resolves a reachable PC Studio host.
     */
    suspend fun resolveStudioHost(lastSavedHost: String?): String? =
        resolveStudioTarget(lastSavedHost = lastSavedHost)?.first

    private suspend fun discoverViaUdp(): String? {
        var socket: DatagramSocket? = null
        try {
            socket = try {
                DatagramSocket(null).apply {
                    reuseAddress = true
                    broadcast = true
                    bind(InetSocketAddress(DEFAULT_UDP_PORT))
                }
            } catch (_: Throwable) {
                DatagramSocket().apply {
                    reuseAddress = true
                    broadcast = true
                }
            }

            val reqBytes = DISCOVERY_REQUEST_PAYLOAD.toByteArray(Charsets.UTF_8)
            val targets = collectBroadcastTargets()
            for (addr in targets) {
                try {
                    socket.send(DatagramPacket(reqBytes, reqBytes.size, addr, DEFAULT_UDP_PORT))
                } catch (_: Throwable) {
                }
            }

            val deadline = System.currentTimeMillis() + 1200L
            val buf = ByteArray(512)
            while (true) {
                currentCoroutineContext().ensureActive()
                val remaining = (deadline - System.currentTimeMillis()).toInt()
                if (remaining <= 0) break
                socket.soTimeout = remaining.coerceAtMost(400)
                try {
                    val packet = DatagramPacket(buf, buf.size)
                    socket.receive(packet)
                    val msg = String(packet.data, 0, packet.length, Charsets.UTF_8)
                    val port = parseDiscoveryPacket(msg) ?: continue
                    val candidateHost = packet.address?.hostAddress ?: continue
                    if (probeHealth(candidateHost, port, timeoutMs = 800)) {
                        return candidateHost
                    }
                } catch (_: SocketTimeoutException) {
                    // Continue until deadline
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            if (BuildConfig.DEBUG) {
                Log.w(TAG, "UDP discovery failed", t)
            }
        } finally {
            try {
                socket?.close()
            } catch (_: Throwable) {
            }
        }
        return null
    }

    private fun collectBroadcastTargets(): List<InetAddress> {
        val out = LinkedHashSet<InetAddress>()
        try {
            val ifaces = NetworkInterface.getNetworkInterfaces()
            if (ifaces != null) {
                while (ifaces.hasMoreElements()) {
                    val nif = ifaces.nextElement()
                    if (!nif.isUp || nif.isLoopback) continue
                    for (ia in nif.interfaceAddresses) {
                        val addr = ia.address
                        if (addr is Inet4Address && !addr.isLoopbackAddress) {
                            ia.broadcast?.let { out.add(it) }
                        }
                    }
                }
            }
        } catch (_: Throwable) {
        }
        runCatching { out.add(InetAddress.getByName("255.255.255.255")) }
        return out.toList()
    }

    /**
     * Composites [sourceBitmap] onto pure white if needed, encodes PNG bytes, and POSTs to
     * `http://[host]:[port]/render`. Supports cooperative coroutine cancellation and fires a
     * best-effort `POST /cancel` if cancelled mid-render.
     */
    suspend fun renderContourPng(
        host: String,
        sourceBitmap: Bitmap,
        styleId: String,
        port: Int = DEFAULT_HTTP_PORT
    ): ByteArray = withContext(Dispatchers.IO) {
        val pngBytes = encodeWhiteCompositedPng(sourceBitmap)
        val activeConn = AtomicReference<HttpURLConnection?>(null)
        val job = currentCoroutineContext()[kotlinx.coroutines.Job]
        val cancelHandle = job?.invokeOnCompletion { cause ->
            if (cause is CancellationException) {
                activeConn.get()?.disconnect()
                Thread {
                    try {
                        val cancelUrl = URL("http://$host:$port/cancel")
                        (cancelUrl.openConnection() as HttpURLConnection).apply {
                            requestMethod = "POST"
                            connectTimeout = 1500
                            readTimeout = 1500
                            doOutput = false
                            responseCode
                            disconnect()
                        }
                    } catch (_: Throwable) {
                    }
                }.start()
            }
        }

        try {
            currentCoroutineContext().ensureActive()
            val encodedStyle = java.net.URLEncoder.encode(styleId, "UTF-8")
            val url = URL("http://$host:$port/render?w=${sourceBitmap.width}&h=${sourceBitmap.height}&style=$encodedStyle")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 10_000
                readTimeout = 600_000
                doOutput = true
                useCaches = false
                setRequestProperty("Content-Type", "image/png")
                setFixedLengthStreamingMode(pngBytes.size)
            }
            activeConn.set(conn)

            conn.outputStream.use { os ->
                os.write(pngBytes)
                os.flush()
            }

            currentCoroutineContext().ensureActive()
            val code = conn.responseCode
            if (code != HttpURLConnection.HTTP_OK) {
                val errBody = runCatching {
                    conn.errorStream?.bufferedReader()?.use { it.readText() }
                }.getOrNull()
                throw IllegalStateException("Studio HTTP $code: ${errBody ?: "unknown"}")
            }

            conn.inputStream.use { input ->
                val out = ByteArrayOutputStream(max(65536, conn.contentLength.coerceAtLeast(0)))
                val buf = ByteArray(16 * 1024)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                }
                out.toByteArray()
            }
        } finally {
            cancelHandle?.dispose()
            activeConn.getAndSet(null)?.disconnect()
        }
    }

    private fun encodeWhiteCompositedPng(source: Bitmap): ByteArray {
        val uploadBmp = if (source.hasAlpha()) {
            Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888).also { dst ->
                val canvas = Canvas(dst)
                canvas.drawColor(Color.WHITE)
                canvas.drawBitmap(source, 0f, 0f, null)
            }
        } else {
            source
        }
        return try {
            ByteArrayOutputStream().use { out ->
                uploadBmp.compress(Bitmap.CompressFormat.PNG, 100, out)
                out.toByteArray()
            }
        } finally {
            if (uploadBmp !== source && !uploadBmp.isRecycled) {
                uploadBmp.recycle()
            }
        }
    }
}
