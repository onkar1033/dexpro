package com.dexpro.app.server

import android.content.Context
import android.os.Build
import android.os.Environment
import android.util.Log
import com.dexpro.app.model.StreamConfig
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Zero-dependency embedded HTTP + WebSocket server supporting ALL devices effortlessly:
 *
 * 1. `/ws` (default)      — WebCodecs H.264/HEVC (<15 ms on USB `127.0.0.1` / HTTPS / flag)
 * 2. `/ws?mode=mse`       — Universal fMP4 MSE 1080p60 (plain HTTP LAN — NO adb, NO flags!
 *                           Works on Chrome, Edge, Firefox, Safari, iPad, Smart TVs & Projectors)
 * 3. `/live.mp4`          — Direct HTTP fMP4 stream (VLC, mpv, Kodi, Smart TV/projector URL player)
 * 4. `/tv`                — Remote-friendly, zero-chrome fullscreen TV / Projector receiver
 * 5. `/`                  — Auto-negotiating receiver (picks WebCodecs or MSE automatically)
 */
class DexWebServer(
    private val context: Context,
    private var config: StreamConfig,
    private val onClientCountChanged: (Int) -> Unit,
    private val onClientJoined: () -> ByteArray?,
    private val onMseInitSegment: () -> ByteArray?,
    private val onMseLastKeyframe: () -> ByteArray?,
    private val onRequestKeyframe: () -> Unit,
    private val onControlMessage: (JSONObject, ClientSession) -> Unit,
    private val onFrameDropped: () -> Unit,
    private val onRttMeasured: (Long) -> Unit,
    private val getAppsJson: () -> JSONArray,
    private val getStatusJson: () -> JSONObject,
    private val onLog: (String, String, Boolean) -> Unit
) {
    private val running = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null
    private val wsClients = CopyOnWriteArrayList<ClientSession>()
    private val httpMp4Clients = CopyOnWriteArrayList<HttpMp4Client>()
    private val sessionIdGen = AtomicLong(1)

    @Volatile
    private var cachedWidth = config.targetWidth

    @Volatile
    private var cachedHeight = config.targetHeight

    fun updateConfig(newConfig: StreamConfig) {
        this.config = newConfig
    }

    fun updateStreamSize(width: Int, height: Int) {
        this.cachedWidth = width
        this.cachedHeight = height
    }

    fun start(): Boolean {
        if (!running.compareAndSet(false, true)) return true
        return try {
            val socket = ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress("0.0.0.0", config.serverPort))
            }
            serverSocket = socket
            acceptThread = Thread({ acceptLoop(socket) }, "DexPro-HttpAccept").apply { start() }
            onLog("Server", "Listening on port ${config.serverPort} (WebCodecs + MSE + /live.mp4 + /tv)", false)
            true
        } catch (e: Exception) {
            running.set(false)
            Log.e(TAG, "Failed to bind server on port ${config.serverPort}", e)
            onLog("Server", "Bind failed on port ${config.serverPort}: ${e.message}", true)
            false
        }
    }

    fun stop() {
        if (!running.compareAndSet(true, false)) return
        wsClients.forEach { it.close() }
        wsClients.clear()
        httpMp4Clients.forEach { it.close() }
        httpMp4Clients.clear()
        onClientCountChanged(0)
        try {
            serverSocket?.close()
        } catch (_: Exception) {
        }
        serverSocket = null
        try {
            acceptThread?.join(500)
        } catch (_: Exception) {
        }
        acceptThread = null
    }

    fun broadcastVideo(packet: ByteArray, isKeyframe: Boolean, isConfig: Boolean) {
        if (wsClients.isEmpty()) return
        for (client in wsClients) {
            if (!client.isMse) {
                client.enqueueVideo(packet, isKeyframe, isConfig)
            }
        }
    }

    fun broadcastFmp4Init(initSegment: ByteArray) {
        for (client in wsClients) {
            if (client.isMse) {
                client.enqueueVideo(initSegment, isKeyframe = false, isConfig = true)
            }
        }
        for (mp4 in httpMp4Clients) {
            mp4.enqueue(initSegment, isKeyframe = false, isInit = true)
        }
    }

    fun broadcastFmp4Segment(segment: ByteArray, isKeyframe: Boolean) {
        for (client in wsClients) {
            if (client.isMse) {
                client.enqueueVideo(segment, isKeyframe = isKeyframe, isConfig = false)
            }
        }
        for (mp4 in httpMp4Clients) {
            mp4.enqueue(segment, isKeyframe = isKeyframe, isInit = false)
        }
    }

    fun broadcastAudio(packet: ByteArray) {
        if (wsClients.isEmpty()) return
        for (client in wsClients) {
            if (!client.isMse) {
                client.enqueueAudio(packet)
            }
        }
    }

    fun broadcastControl(json: JSONObject) {
        if (wsClients.isEmpty()) return
        val bytes = json.toString().toByteArray(Charsets.UTF_8)
        for (client in wsClients) {
            client.enqueueControl(bytes)
        }
    }

    fun getClientCount(): Int = wsClients.size + httpMp4Clients.size

    private fun notifyClientCount() {
        onClientCountChanged(wsClients.size + httpMp4Clients.size)
    }

    private fun acceptLoop(server: ServerSocket) {
        while (running.get()) {
            val socket = try {
                server.accept()
            } catch (_: Exception) {
                break
            }
            try {
                socket.tcpNoDelay = true
                socket.sendBufferSize = 256 * 1024
                socket.receiveBufferSize = 64 * 1024
                socket.soTimeout = 15_000
            } catch (_: Exception) {
            }
            Thread({ handleConnection(socket) }, "DexPro-Conn-${sessionIdGen.getAndIncrement()}").start()
        }
    }

    private fun handleConnection(socket: Socket) {
        try {
            val input = BufferedInputStream(socket.getInputStream(), 16 * 1024)
            val output = socket.getOutputStream()

            val headerLine = readAsciiLine(input) ?: run {
                socket.close()
                return
            }
            val parts = headerLine.split(" ")
            if (parts.size < 2) {
                socket.close()
                return
            }
            val method = parts[0].uppercase()
            val rawTarget = parts[1]
            val path = rawTarget.substringBefore("?")
            val queryString = rawTarget.substringAfter("?", "")
            val query = parseQuery(queryString)

            val headers = mutableMapOf<String, String>()
            while (true) {
                val line = readAsciiLine(input) ?: break
                if (line.isEmpty()) break
                val colon = line.indexOf(':')
                if (colon > 0) {
                    headers[line.substring(0, colon).trim().lowercase()] =
                        line.substring(colon + 1).trim()
                }
            }

            if (headers["upgrade"]?.equals("websocket", ignoreCase = true) == true && path == "/ws") {
                handleWebSocketUpgrade(socket, input, output, headers, query)
                return
            }

            if (path == "/live.mp4") {
                handleHttpMp4Stream(socket, output, query)
                return
            }

            when {
                method == "OPTIONS" -> sendCorsPreflight(output)
                path == "/health" -> sendJson(output, JSONObject().apply {
                    put("ok", true)
                    put("app", "DexPro")
                    put("model", Build.MODEL)
                    put("width", cachedWidth)
                    put("height", cachedHeight)
                    put("clients", getClientCount())
                })
                path == "/api/info" -> sendJson(output, getStatusJson())
                path == "/api/apps" -> sendJson(output, JSONObject().put("apps", getAppsJson()))
                path == "/api/files" -> sendJson(output, listUploadedFiles())
                method == "POST" && path == "/api/upload" -> handleFileUpload(input, output, headers, query)
                path == "/" || path == "/index.html" -> serveAsset(output, "receiver/index.html", "text/html; charset=utf-8")
                path == "/tv" || path == "/tv.html" -> serveAsset(output, "receiver/tv.html", "text/html; charset=utf-8")
                path == "/receiver.js" -> serveAsset(output, "receiver/receiver.js", "application/javascript; charset=utf-8")
                path == "/receiver.css" -> serveAsset(output, "receiver/receiver.css", "text/css; charset=utf-8")
                path == "/favicon.ico" -> sendSimpleResponse(output, 204, "No Content", "text/plain", ByteArray(0))
                else -> sendSimpleResponse(output, 404, "Not Found", "text/plain; charset=utf-8", "Not Found".toByteArray())
            }
            socket.close()
        } catch (_: Exception) {
            try {
                socket.close()
            } catch (_: Exception) {
            }
        }
    }

    private fun handleHttpMp4Stream(socket: Socket, output: OutputStream, query: Map<String, String>) {
        val remoteIp = socket.inetAddress?.hostAddress ?: ""
        val isLocalhost = remoteIp == "127.0.0.1" || remoteIp == "::1"
        if (config.requirePin && !isLocalhost && query["pin"].orEmpty() != config.sessionPin) {
            sendSimpleResponse(
                output,
                401,
                "Unauthorized",
                "text/plain",
                "Missing or invalid DexPro PIN (?pin=XXXXXX)".toByteArray()
            )
            socket.close()
            return
        }

        val header = buildString {
            append("HTTP/1.1 200 OK\r\n")
            append("Content-Type: video/mp4\r\n")
            append("Cache-Control: no-store, no-cache\r\n")
            append("Access-Control-Allow-Origin: *\r\n")
            append("Connection: close\r\n\r\n")
        }
        output.write(header.toByteArray(Charsets.US_ASCII))
        output.flush()
        socket.soTimeout = 0

        val client = HttpMp4Client(
            id = sessionIdGen.getAndIncrement(),
            socket = socket,
            output = output,
            onNeedKeyframe = onRequestKeyframe,
            onFrameDropped = onFrameDropped
        )
        httpMp4Clients.add(client)
        notifyClientCount()
        onLog("Cast", "/live.mp4 player connected from $remoteIp (total=${getClientCount()})", false)

        onMseInitSegment()?.let { init ->
            client.enqueue(init, isKeyframe = false, isInit = true)
        }
        onMseLastKeyframe()?.let { idr ->
            client.enqueue(idr, isKeyframe = true, isInit = false)
        }
        onRequestKeyframe()

        try {
            client.runLoop()
        } finally {
            httpMp4Clients.remove(client)
            client.close()
            notifyClientCount()
            onLog("Cast", "/live.mp4 player disconnected ($remoteIp)", false)
        }
    }

    private fun handleWebSocketUpgrade(
        socket: Socket,
        input: InputStream,
        output: OutputStream,
        headers: Map<String, String>,
        query: Map<String, String>
    ) {
        val remoteIp = socket.inetAddress?.hostAddress ?: ""
        val isLocalhost = remoteIp == "127.0.0.1" || remoteIp == "::1"
        if (config.requirePin && !isLocalhost) {
            val providedPin = query["pin"].orEmpty()
            if (providedPin != config.sessionPin) {
                sendSimpleResponse(
                    output,
                    401,
                    "Unauthorized",
                    "application/json",
                    JSONObject().put("error", "Invalid or missing 6-digit DexPro PIN").toString().toByteArray()
                )
                socket.close()
                onLog("Auth", "Rejected client $remoteIp (invalid PIN)", true)
                return
            }
        }

        val key = headers["sec-websocket-key"] ?: run {
            socket.close()
            return
        }
        val isMse = query["mode"].equals("mse", ignoreCase = true)
        val accept = WebSocketProtocol.computeAcceptKey(key)
        val response = buildString {
            append("HTTP/1.1 101 Switching Protocols\r\n")
            append("Upgrade: websocket\r\n")
            append("Connection: Upgrade\r\n")
            append("Sec-WebSocket-Accept: ").append(accept).append("\r\n\r\n")
        }
        output.write(response.toByteArray(Charsets.US_ASCII))
        output.flush()

        socket.soTimeout = 0
        val session = ClientSession(
            id = sessionIdGen.getAndIncrement(),
            remoteAddress = if (isLocalhost) "USB / Localhost" else remoteIp,
            isMse = isMse,
            socket = socket,
            output = output,
            onFrameDropped = onFrameDropped,
            onNeedKeyframe = onRequestKeyframe
        )
        wsClients.add(session)
        notifyClientCount()
        val modeLabel = if (isMse) "Universal MSE" else "WebCodecs"
        onLog("Client", "$modeLabel connected from ${session.remoteAddress} (total=${getClientCount()})", false)
        session.startWriter()

        session.sendJson(getStatusJson().put("type", "hello").put("mode", if (isMse) "mse" else "webcodecs"))
        if (isMse) {
            onMseInitSegment()?.let { initSeg ->
                session.enqueueVideo(initSeg, isKeyframe = false, isConfig = true)
            }
            onMseLastKeyframe()?.let { idrSeg ->
                session.enqueueVideo(idrSeg, isKeyframe = true, isConfig = false)
            }
        } else {
            onClientJoined()?.let { cfgPacket ->
                session.enqueueVideo(cfgPacket, isKeyframe = false, isConfig = true)
            }
        }
        onRequestKeyframe()

        try {
            while (running.get() && session.isOpen()) {
                val frame = WebSocketProtocol.readFrame(input) ?: break
                when (frame.opcode) {
                    WebSocketProtocol.OPCODE_TEXT -> {
                        val text = String(frame.payload, Charsets.UTF_8)
                        try {
                            val json = JSONObject(text)
                            when (json.optString("type")) {
                                "ping" -> {
                                    val ts = json.optLong("ts", 0L)
                                    session.sendJson(JSONObject().apply {
                                        put("type", "pong")
                                        put("ts", ts)
                                        put("serverTs", System.currentTimeMillis())
                                    })
                                    val rtt = json.optLong("rtt", -1L)
                                    if (rtt >= 0L) onRttMeasured(rtt)
                                }
                                "request_init" -> {
                                    if (isMse) {
                                        onMseInitSegment()?.let { session.enqueueVideo(it, false, true) }
                                        onMseLastKeyframe()?.let { session.enqueueVideo(it, true, false) }
                                    } else {
                                        onClientJoined()?.let { session.enqueueVideo(it, false, true) }
                                    }
                                    onRequestKeyframe()
                                }
                                else -> onControlMessage(json, session)
                            }
                        } catch (e: Exception) {
                            Log.w(TAG, "Malformed control JSON: ${e.message}")
                        }
                    }
                    WebSocketProtocol.OPCODE_PING -> session.enqueuePong(frame.payload)
                    WebSocketProtocol.OPCODE_CLOSE -> break
                }
            }
        } catch (_: Exception) {
        } finally {
            wsClients.remove(session)
            session.close()
            notifyClientCount()
            onLog("Client", "Receiver disconnected (${session.remoteAddress}, remaining=${getClientCount()})", false)
        }
    }

    private fun handleFileUpload(
        input: InputStream,
        output: OutputStream,
        headers: Map<String, String>,
        query: Map<String, String>
    ) {
        val rawName = query["name"] ?: headers["x-file-name"] ?: "upload_${System.currentTimeMillis()}"
        val safeName = File(URLDecoder.decode(rawName, "UTF-8")).name
            .replace(Regex("[^a-zA-Z0-9._\\- ]"), "_")
            .ifBlank { "upload_${System.currentTimeMillis()}" }
        val contentLength = headers["content-length"]?.toLongOrNull() ?: 0L
        if (contentLength <= 0L || contentLength > 500L * 1024 * 1024) {
            sendJson(output, JSONObject().put("ok", false).put("error", "Invalid file size (max 500MB)"), 400)
            return
        }

        val dir = getDexUploadDir()
        if (!dir.exists()) dir.mkdirs()
        val dest = File(dir, safeName)
        try {
            FileOutputStream(dest).use { fos ->
                val buf = ByteArray(16 * 1024)
                var remaining = contentLength
                while (remaining > 0) {
                    val toRead = minOf(buf.size.toLong(), remaining).toInt()
                    val n = input.read(buf, 0, toRead)
                    if (n < 0) break
                    fos.write(buf, 0, n)
                    remaining -= n
                }
            }
            onLog("Files", "Received $safeName (${dest.length() / 1024} KB) → Downloads/DexPro", false)
            sendJson(output, JSONObject().put("ok", true).put("name", safeName).put("bytes", dest.length()))
        } catch (e: Exception) {
            sendJson(output, JSONObject().put("ok", false).put("error", e.message ?: "Write error"), 500)
        }
    }

    private fun listUploadedFiles(): JSONObject {
        val arr = JSONArray()
        val dir = getDexUploadDir()
        if (dir.exists()) {
            dir.listFiles()?.sortedByDescending { it.lastModified() }?.take(40)?.forEach { f ->
                arr.put(JSONObject().apply {
                    put("name", f.name)
                    put("bytes", f.length())
                    put("modified", f.lastModified())
                })
            }
        }
        return JSONObject().put("path", "Downloads/DexPro").put("files", arr)
    }

    private fun getDexUploadDir(): File {
        val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        return File(downloads, "DexPro").takeIf {
            try {
                it.exists() || it.mkdirs()
            } catch (_: Exception) {
                false
            }
        } ?: File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "DexPro")
    }

    private fun serveAsset(output: OutputStream, assetPath: String, contentType: String) {
        try {
            val bytes = context.assets.open(assetPath).use { it.readBytes() }
            sendSimpleResponse(output, 200, "OK", contentType, bytes)
        } catch (_: Exception) {
            sendSimpleResponse(output, 404, "Not Found", "text/plain", "Asset missing: $assetPath".toByteArray())
        }
    }

    private fun sendJson(output: OutputStream, json: JSONObject, status: Int = 200) {
        val label = when (status) {
            200 -> "OK"
            400 -> "Bad Request"
            401 -> "Unauthorized"
            else -> "Error"
        }
        sendSimpleResponse(
            output,
            status,
            label,
            "application/json; charset=utf-8",
            json.toString().toByteArray(Charsets.UTF_8)
        )
    }

    private fun sendCorsPreflight(output: OutputStream) {
        val resp = "HTTP/1.1 204 No Content\r\n" +
            "Access-Control-Allow-Origin: *\r\n" +
            "Access-Control-Allow-Methods: GET, POST, OPTIONS\r\n" +
            "Access-Control-Allow-Headers: Content-Type, X-File-Name\r\n" +
            "Connection: close\r\n\r\n"
        output.write(resp.toByteArray(Charsets.US_ASCII))
        output.flush()
    }

    private fun sendSimpleResponse(
        output: OutputStream,
        status: Int,
        reason: String,
        contentType: String,
        body: ByteArray
    ) {
        val header = buildString {
            append("HTTP/1.1 ").append(status).append(' ').append(reason).append("\r\n")
            append("Content-Type: ").append(contentType).append("\r\n")
            append("Content-Length: ").append(body.size).append("\r\n")
            append("Cache-Control: no-store\r\n")
            append("Access-Control-Allow-Origin: *\r\n")
            append("Connection: close\r\n\r\n")
        }
        output.write(header.toByteArray(Charsets.US_ASCII))
        if (body.isNotEmpty()) output.write(body)
        output.flush()
    }

    private fun readAsciiLine(input: InputStream): String? {
        val baos = ByteArrayOutputStream(128)
        while (true) {
            val b = input.read()
            if (b == -1) return if (baos.size() == 0) null else baos.toString("US-ASCII")
            if (b == '\n'.code) break
            if (b != '\r'.code) baos.write(b)
            if (baos.size() > 8192) break
        }
        return baos.toString("US-ASCII")
    }

    private fun parseQuery(qs: String): Map<String, String> {
        if (qs.isBlank()) return emptyMap()
        return qs.split("&").mapNotNull { pair ->
            val idx = pair.indexOf('=')
            if (idx <= 0) null else {
                URLDecoder.decode(pair.substring(0, idx), "UTF-8") to
                    URLDecoder.decode(pair.substring(idx + 1), "UTF-8")
            }
        }.toMap()
    }

    private class HttpMp4Client(
        val id: Long,
        private val socket: Socket,
        private val output: OutputStream,
        private val onNeedKeyframe: () -> Unit,
        private val onFrameDropped: () -> Unit
    ) {
        private data class Seg(val data: ByteArray, val isInit: Boolean, val isKeyframe: Boolean)

        private val open = AtomicBoolean(true)
        private val queue = LinkedBlockingQueue<Seg>(40)
        @Volatile
        private var awaitingKeyframe = true

        fun enqueue(data: ByteArray, isKeyframe: Boolean, isInit: Boolean) {
            if (!open.get()) return
            if (isInit) {
                queue.offer(Seg(data, isInit = true, isKeyframe = false))
                return
            }
            if (isKeyframe) {
                awaitingKeyframe = false
            } else if (awaitingKeyframe) {
                return
            }
            if (queue.size >= 18) {
                queue.removeIf { !it.isInit && !it.isKeyframe }
                onFrameDropped()
                if (!isKeyframe) {
                    awaitingKeyframe = true
                    onNeedKeyframe()
                    return
                }
            }
            if (!queue.offer(Seg(data, isInit = false, isKeyframe = isKeyframe))) {
                onFrameDropped()
                awaitingKeyframe = true
                onNeedKeyframe()
            }
        }

        fun runLoop() {
            try {
                while (open.get()) {
                    val seg = queue.poll(500, TimeUnit.MILLISECONDS) ?: continue
                    output.write(seg.data)
                    output.flush()
                }
            } catch (_: Exception) {
                close()
            }
        }

        fun close() {
            if (!open.compareAndSet(true, false)) return
            queue.clear()
            try {
                socket.close()
            } catch (_: Exception) {
            }
        }
    }

    class ClientSession(
        val id: Long,
        val remoteAddress: String,
        val isMse: Boolean,
        private val socket: Socket,
        private val output: OutputStream,
        private val onFrameDropped: () -> Unit,
        private val onNeedKeyframe: () -> Unit
    ) {
        private data class Outbound(val opcode: Int, val payload: ByteArray, val isVideoPFrame: Boolean = false)

        private val open = AtomicBoolean(true)
        private val queue = LinkedBlockingQueue<Outbound>(MAX_QUEUE_ITEMS)
        private var writerThread: Thread? = null
        @Volatile
        private var awaitingKeyframe = isMse // MSE starts cleanly on IDR keyframe right after init
        @Volatile
        private var seenFirstKeyframe = !isMse

        fun isOpen(): Boolean = open.get() && !socket.isClosed

        fun startWriter() {
            writerThread = Thread({
                try {
                    while (open.get()) {
                        val item = queue.poll(500, TimeUnit.MILLISECONDS) ?: continue
                        WebSocketProtocol.writeServerFrame(output, item.opcode, item.payload)
                    }
                } catch (_: Exception) {
                    close()
                }
            }, "DexPro-WsWriter-$id").apply {
                priority = Thread.MAX_PRIORITY
                start()
            }
        }

        fun enqueueVideo(packet: ByteArray, isKeyframe: Boolean, isConfig: Boolean) {
            if (!open.get()) return
            if (isKeyframe) {
                awaitingKeyframe = false
                seenFirstKeyframe = true
            } else if (!isConfig && awaitingKeyframe) {
                if (seenFirstKeyframe) onFrameDropped()
                return
            }

            if (queue.size >= DROP_THRESHOLD && !isConfig) {
                queue.removeIf { it.isVideoPFrame }
                onFrameDropped()
                if (!isKeyframe) {
                    awaitingKeyframe = true
                    onNeedKeyframe()
                    return
                }
            }
            if (!queue.offer(Outbound(WebSocketProtocol.OPCODE_BINARY, packet, isVideoPFrame = !isKeyframe && !isConfig))) {
                onFrameDropped()
                if (!isKeyframe && !isConfig) {
                    awaitingKeyframe = true
                    onNeedKeyframe()
                }
            }
        }

        fun enqueueAudio(packet: ByteArray) {
            if (!open.get()) return
            if (queue.size > DROP_THRESHOLD) return
            queue.offer(Outbound(WebSocketProtocol.OPCODE_BINARY, packet))
        }

        fun enqueueControl(utf8Bytes: ByteArray) {
            if (!open.get()) return
            queue.offer(Outbound(WebSocketProtocol.OPCODE_TEXT, utf8Bytes))
        }

        fun enqueuePong(payload: ByteArray) {
            if (!open.get()) return
            queue.offer(Outbound(WebSocketProtocol.OPCODE_PONG, payload))
        }

        fun sendJson(json: JSONObject) {
            enqueueControl(json.toString().toByteArray(Charsets.UTF_8))
        }

        fun close() {
            if (!open.compareAndSet(true, false)) return
            queue.clear()
            try {
                socket.close()
            } catch (_: Exception) {
            }
        }

        companion object {
            private const val MAX_QUEUE_ITEMS = 48
            private const val DROP_THRESHOLD = 20
        }
    }

    companion object {
        private const val TAG = "DexProWebServer"
    }
}
