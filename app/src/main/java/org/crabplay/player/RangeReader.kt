package org.crabplay.player

import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.ResponseBody
import org.crabplay.api.CrabApi
import java.io.Closeable
import java.io.EOFException
import java.io.IOException
import java.util.concurrent.TimeUnit

/** One descriptor's callbacks run serially on its HandlerThread. */
internal class RangeReader(
    private val client: CrabApi,
    private val url: String,
    private val length: Long,
) : Closeable {
    private var window: Window? = null
    private var closed = false

    @Throws(IOException::class)
    fun read(offset: Long, size: Int, data: ByteArray): Int {
        if (closed) throw IOException("Stream closed")
        if (offset < 0 || size !in 0..data.size || length < 0) {
            throw IOException("Invalid read bounds")
        }

        if (window?.position != offset) discard()
        if (offset >= length || size == 0) return 0
        val expected = minOf(size.toLong(), length - offset).toInt()
        var written = 0

        try {
            // A short read can look like EOF to the caller, including at a window boundary.
            while (written < expected) {
                val current = window ?: open(offset + written).also { window = it }
                val count = minOf(expected - written, (current.end - current.position).toInt())
                val received = current.body.source().read(data, written, count)
                if (received <= 0) throw EOFException("Incomplete media range")
                written += received
                current.position += received
                if (current.position == current.end) discard()
            }
        } catch (error: IOException) {
            discard()
            throw error
        }
        return written
    }

    private fun open(start: Long): Window {
        val end = start + minOf(WINDOW_SIZE, length - start)
        val interval = "$start-${end - 1}"
        val request = try {
            val headers = client.mediaHeaders(url)
            val builder = Request.Builder()
                .url(url)
                .header("Range", "bytes=$interval")
                .header("Accept-Encoding", "identity")
            for ((name, value) in headers) {
                builder.header(name, value)
            }
            builder.build()
        } catch (_: IllegalArgumentException) {
            throw IOException("Invalid media URL")
        }

        val call = http.newCall(request)
        val response = call.execute()
        val body = response.body ?: throw IOException("Missing media response body")
        val range = response.headers("Content-Range").singleOrNull()
        val encoding = response.headers("Content-Encoding")
        val size = body.contentLength()
        if (response.code != 206 ||
            !range.equals("bytes $interval/$length", ignoreCase = true) ||
            encoding.any { !it.equals("identity", ignoreCase = true) } ||
            (size != -1L && size != end - start)
        ) {
            call.cancel()
            body.close()
            throw IOException("Invalid media range (HTTP ${response.code})")
        }
        return Window(call, body, start, end)
    }

    private fun discard() {
        val current = window ?: return
        window = null
        // Cancel a seek immediately instead of draining the old torrent range.
        if (current.position < current.end) current.call.cancel()
        current.body.close()
    }

    override fun close() {
        closed = true
        discard()
    }

    private class Window(
        val call: Call,
        val body: ResponseBody,
        var position: Long,
        val end: Long,
    )

    private companion object {
        const val WINDOW_SIZE = 2L * 1024 * 1024
        val http = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }
}
