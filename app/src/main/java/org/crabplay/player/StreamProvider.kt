package org.crabplay.player

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.ProxyFileDescriptorCallback
import android.os.SystemClock
import android.os.storage.StorageManager
import android.provider.OpenableColumns
import android.system.ErrnoException
import android.system.OsConstants
import androidx.annotation.RequiresApi
import androidx.core.net.toUri
import org.crabplay.BuildConfig
import org.crabplay.api.CrabApi
import java.io.FileNotFoundException
import java.io.IOException
import java.util.UUID

/** A temporary, read-only URI grant. The caller cannot supply a URL or access another file. */
class StreamProvider : ContentProvider() {
    private class Stream(
        val uri: Uri,
        val client: CrabApi,
        val url: String,
        val name: String,
        val mime: String,
        val length: Long,
        val created: Long = SystemClock.elapsedRealtime(),
    )

    override fun onCreate() = true

    private fun resolve(uri: Uri): Stream? {
        return active?.takeIf {
            it.uri == uri && SystemClock.elapsedRealtime() - it.created < OPEN_WINDOW_MS
        }
    }

    override fun getType(uri: Uri) = resolve(uri)?.mime

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? {
        val entry = resolve(uri) ?: return null
        val names = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        return MatrixCursor(names, 1).apply {
            val row = newRow()
            for (name in names) {
                row.add(
                    when (name) {
                        OpenableColumns.DISPLAY_NAME -> entry.name
                        OpenableColumns.SIZE -> entry.length
                        else -> null
                    }
                )
            }
        }
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r" || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) throw FileNotFoundException()
        val entry = resolve(uri) ?: throw FileNotFoundException()
        return open(entry)
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private fun open(entry: Stream): ParcelFileDescriptor {
        val storage = requireNotNull(context).getSystemService(StorageManager::class.java)
        val thread = HandlerThread("CrabPlay stream").apply { start() }
        val callback = object : ProxyFileDescriptorCallback() {
            private val reader = RangeReader(entry.client, entry.url, entry.length)

            override fun onGetSize() = entry.length

            override fun onRead(offset: Long, size: Int, data: ByteArray): Int {
                return try {
                    reader.read(offset, size, data)
                } catch (_: IOException) {
                    throw ErrnoException("read", OsConstants.EIO)
                }
            }

            override fun onRelease() {
                reader.close()
                thread.quitSafely()
            }
        }
        try {
            return storage.openProxyFileDescriptor(
                ParcelFileDescriptor.MODE_READ_ONLY, callback, Handler(thread.looper),
            )
        } catch (failure: Exception) {
            callback.onRelease()
            throw FileNotFoundException().apply { initCause(failure) }
        }
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0

    companion object {
        const val AUTHORITY = BuildConfig.APPLICATION_ID + ".playback"
        private const val OPEN_WINDOW_MS = 15 * 60 * 1000L

        @Volatile
        private var active: Stream? = null

        fun forgetLocalStream() {
            if (active?.client?.baseUrl?.startsWith("http://127.0.0.1:") == true) {
                active = null
            }
        }

        @Suppress("DEPRECATION")
        fun attach(
            context: Context,
            intent: Intent,
            client: CrabApi,
            url: String,
            mime: String,
            length: Long,
        ) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || length <= 0) return
            val media = url.toUri()

            val name = media.lastPathSegment ?: return
            val uri = Uri.Builder().scheme("content").authority(AUTHORITY)
                .appendPath(UUID.randomUUID().toString()).appendPath(name).build()
            val test = Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime)
            val chosen = intent.component
            if (chosen != null) test.setPackage(chosen.packageName)
            val matches = context.packageManager.queryIntentActivities(test, PackageManager.MATCH_DEFAULT_ONLY)
            if (matches.none { chosen == null || it.activityInfo.name == chosen.className }) return

            active = Stream(uri, client, url, name, mime, length)
            Handler(Looper.getMainLooper()).postDelayed({
                if (active?.uri == uri) active = null
            }, OPEN_WINDOW_MS)
            intent.setDataAndType(uri, mime)
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
}
