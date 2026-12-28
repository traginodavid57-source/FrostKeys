// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.emojikitchen

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

/** On-demand previews from the catalog's image URLs. No network access during ordinary typing. */
internal object EmojiKitchenImageCache {
    private const val MAX_BYTES = 2 * 1024 * 1024
    private const val CACHE_LIMIT = 32L * 1024 * 1024
    private val allowedUrl = Regex(
        "https://www\\.gstatic\\.com/android/keyboard/emojikitchen/\\d{8}/" +
            "u[0-9a-f]+(?:-u[0-9a-f]+)*/u[0-9a-f]+(?:-u[0-9a-f]+)*_u[0-9a-f]+(?:-u[0-9a-f]+)*\\.png"
    )
    private val client by lazy {
        OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .callTimeout(20, TimeUnit.SECONDS)
            .build()
    }

    private fun decode(bytes: ByteArray): Bitmap? {
        if (bytes.isEmpty() || bytes.size > MAX_BYTES) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth !in 1..1024 || bounds.outHeight !in 1..1024) return null
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        if (bitmap.width == 512 && bitmap.height == 512) return bitmap
        return Bitmap.createScaledBitmap(bitmap, 512, 512, true).also {
            if (it !== bitmap) bitmap.recycle()
        }
    }

    suspend fun load(context: Context, combo: EmojiKitchenCombo): Bitmap? = withContext(Dispatchers.IO) {
        if (!allowedUrl.matches(combo.url)) return@withContext null
        val dir = File(context.cacheDir, "emoji_kitchen_previews")
        val key = MessageDigest.getInstance("SHA-256").digest(combo.url.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
        val file = File(dir, "$key.png")
        if (file.isFile && file.length() in 1L..MAX_BYTES.toLong()) {
            runCatching { decode(file.readBytes()) }.getOrNull()?.let {
                file.setLastModified(System.currentTimeMillis())
                return@withContext it
            }
            file.delete()
        }
        val bytes = download(combo.url) ?: return@withContext null
        val bitmap = decode(bytes) ?: return@withContext null
        // Cache failure should not prevent sending a successfully decoded image.
        runCatching { save(dir, file, bytes) }
        bitmap
    }

    @Synchronized
    private fun save(dir: File, file: File, bytes: ByteArray) {
        dir.mkdirs()
        val tmp = File.createTempFile("preview_", ".tmp", dir)
        try {
            tmp.writeBytes(bytes)
            if (!tmp.renameTo(file)) return
            val files = dir.listFiles()?.filter { it.extension == "png" }?.sortedBy { it.lastModified() }.orEmpty()
            var size = files.sumOf { it.length() }
            for (old in files) {
                if (size <= CACHE_LIMIT) break
                val length = old.length()
                if (old.delete()) size -= length
            }
        } finally {
            tmp.delete()
        }
    }

    private suspend fun download(url: String): ByteArray? = suspendCancellableCoroutine { continuation ->
        val call = client.newCall(Request.Builder().url(url).build())
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) continuation.resume(null)
            }

            override fun onResponse(call: Call, response: Response) {
                val bytes = response.use {
                    if (!it.isSuccessful) return@use null
                    val body = it.body ?: return@use null
                    if (body.contentLength() > MAX_BYTES) return@use null
                    try {
                        val output = ByteArrayOutputStream()
                        val buffer = ByteArray(8192)
                        val input = body.byteStream()
                        while (continuation.isActive) {
                            val count = input.read(buffer)
                            if (count == -1) return@use output.toByteArray()
                            if (output.size() + count > MAX_BYTES) return@use null
                            output.write(buffer, 0, count)
                        }
                        null
                    } catch (_: IOException) {
                        null
                    }
                }
                if (continuation.isActive) continuation.resume(bytes)
            }
        })
    }
}
