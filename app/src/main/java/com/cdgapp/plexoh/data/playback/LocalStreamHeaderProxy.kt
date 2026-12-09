package com.cdgapp.plexoh.data.playback

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.BufferedReader
import java.io.Closeable
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Lightweight local loopback proxy allowing LibVLC to play remote streams requiring
 * Cookie, Authorization, Origin, Referer, and User-Agent headers, including HLS playlists.
 */
class LocalStreamHeaderProxy(
    private val baseHeaders: Map<String, String>
) : Closeable {

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val running = AtomicBoolean(true)
    private val serverSocket = ServerSocket(0, 32, InetAddress.getByName("127.0.0.1"))
    private val port: Int = serverSocket.localPort
    private val executor: ExecutorService = Executors.newCachedThreadPool()
    private val perUrlHeaders = ConcurrentHashMap<String, Map<String, String>>()

    init {
        executor.execute {
            while (running.get() && !serverSocket.isClosed) {
                val clientSocket = runCatching { serverSocket.accept() }.getOrNull() ?: break
                executor.execute { handleClient(clientSocket) }
            }
        }
    }

    fun registerUrl(targetUrl: String, extraHeaders: Map<String, String> = emptyMap()): String {
        if (extraHeaders.isNotEmpty()) {
            perUrlHeaders[targetUrl] = extraHeaders
        }
        val encoded = URLEncoder.encode(targetUrl, "UTF-8")
        return "http://127.0.0.1:$port/proxy?u=$encoded"
    }

    private fun handleClient(socket: Socket) {
        socket.use { clientSock ->
            runCatching {
                clientSock.soTimeout = 30_000
                val reader = BufferedReader(InputStreamReader(BufferedInputStream(clientSock.getInputStream()), Charsets.UTF_8))
                val requestLine = reader.readLine() ?: return
                val parts = requestLine.split(' ')
                if (parts.size < 2) return
                val method = parts[0].uppercase()
                val rawPath = parts[1]

                val incomingHeaders = linkedMapOf<String, String>()
                while (true) {
                    val line = reader.readLine() ?: break
                    if (line.isBlank()) break
                    val idx = line.indexOf(':')
                    if (idx > 0) {
                        val k = line.substring(0, idx).trim()
                        val v = line.substring(idx + 1).trim()
                        incomingHeaders[k] = v
                    }
                }

                val targetUrl = extractTargetUrl(rawPath) ?: return
                val reqBuilder = Request.Builder().url(targetUrl)
                if (method == "HEAD") {
                    reqBuilder.head()
                } else {
                    reqBuilder.get()
                }

                val mergedHeaders = LinkedHashMap<String, String>(baseHeaders)
                perUrlHeaders[targetUrl]?.let { mergedHeaders.putAll(it) }
                mergedHeaders.forEach { (k, v) ->
                    if (k.isNotBlank() && v.isNotBlank() && !k.equals("Host", ignoreCase = true) && !k.equals("Range", ignoreCase = true)) {
                        reqBuilder.header(k, v)
                    }
                }
                incomingHeaders.entries.firstOrNull { it.key.equals("Range", ignoreCase = true) }?.let { (_, rangeVal) ->
                    reqBuilder.header("Range", rangeVal)
                }

                client.newCall(reqBuilder.build()).execute().use { upstream ->
                    val out = BufferedOutputStream(clientSock.getOutputStream())
                    val contentType = upstream.header("Content-Type").orEmpty()
                    val cleanUrlPath = targetUrl.substringBefore('?').substringBefore('#').lowercase()
                    val isM3u8 = method != "HEAD" && (
                        cleanUrlPath.endsWith(".m3u8") ||
                            contentType.contains("mpegurl", ignoreCase = true)
                        )

                    if (upstream.isSuccessful && isM3u8) {
                        val rawPlaylist = upstream.body?.string().orEmpty()
                        val rewritten = rewriteHlsPlaylist(rawPlaylist, upstream.request.url.toString())
                        val bytes = rewritten.toByteArray(Charsets.UTF_8)
                        val statusMsg = upstream.message.ifBlank { "OK" }
                        out.write("HTTP/1.1 ${upstream.code} $statusMsg\r\n".toByteArray(Charsets.US_ASCII))
                        out.write("Content-Type: application/vnd.apple.mpegurl; charset=utf-8\r\n".toByteArray(Charsets.US_ASCII))
                        out.write("Content-Length: ${bytes.size}\r\n".toByteArray(Charsets.US_ASCII))
                        out.write("Connection: close\r\n\r\n".toByteArray(Charsets.US_ASCII))
                        out.write(bytes)
                        out.flush()
                    } else {
                        val statusMsg = upstream.message.ifBlank { "OK" }
                        out.write("HTTP/1.1 ${upstream.code} $statusMsg\r\n".toByteArray(Charsets.US_ASCII))
                        if (contentType.isNotBlank()) {
                            out.write("Content-Type: $contentType\r\n".toByteArray(Charsets.US_ASCII))
                        }
                        upstream.header("Content-Length")?.let {
                            out.write("Content-Length: $it\r\n".toByteArray(Charsets.US_ASCII))
                        }
                        upstream.header("Content-Range")?.let {
                            out.write("Content-Range: $it\r\n".toByteArray(Charsets.US_ASCII))
                        }
                        upstream.header("Accept-Ranges")?.let {
                            out.write("Accept-Ranges: $it\r\n".toByteArray(Charsets.US_ASCII))
                        }
                        out.write("Connection: close\r\n\r\n".toByteArray(Charsets.US_ASCII))

                        if (method != "HEAD") {
                            upstream.body?.byteStream()?.use { bodyStream ->
                                val buffer = ByteArray(16 * 1024)
                                while (running.get()) {
                                    val read = bodyStream.read(buffer)
                                    if (read == -1) break
                                    out.write(buffer, 0, read)
                                }
                            }
                        }
                        out.flush()
                    }
                }
            }
        }
    }

    private fun extractTargetUrl(rawPath: String): String? {
        val query = rawPath.substringAfter('?', "")
        if (query.isBlank()) return null
        val encoded = query.split('&')
            .firstOrNull { it.startsWith("u=") }
            ?.substringAfter('=')
            ?: return null
        return runCatching { URLDecoder.decode(encoded, "UTF-8") }.getOrNull()
    }

    private fun rewriteHlsPlaylist(body: String, playlistUrl: String): String {
        val baseUri = runCatching { URI(playlistUrl) }.getOrNull() ?: return body
        val uriAttrRegex = Regex("""URI="([^"]+)"""")
        return body.lineSequence().joinToString("\n") { line ->
            val trimmed = line.trim()
            when {
                trimmed.isBlank() -> line
                trimmed.startsWith("#") -> {
                    uriAttrRegex.replace(line) { match ->
                        val rawRef = match.groupValues[1]
                        val resolved = runCatching { baseUri.resolve(rawRef).toString() }.getOrNull() ?: rawRef
                        """URI="${registerUrl(resolved)}""""
                    }
                }
                else -> {
                    val resolved = runCatching { baseUri.resolve(trimmed).toString() }.getOrNull() ?: trimmed
                    registerUrl(resolved)
                }
            }
        }
    }

    override fun close() {
        running.set(false)
        runCatching { serverSocket.close() }
        runCatching { executor.shutdownNow() }
    }
}
