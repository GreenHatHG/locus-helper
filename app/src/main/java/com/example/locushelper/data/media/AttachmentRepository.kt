package com.example.locushelper.data.media

import android.content.Context
import android.graphics.BitmapFactory
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

class DownloadedImage(val extension: String, val file: File)

private val MAX_IMAGE_BYTES = 10L * 1024 * 1024

class AttachmentRepository internal constructor(
    private val cache: File,
    private val connect: (URI) -> HttpURLConnection,
    private val imageType: (File) -> String?,
) {
    @Inject constructor(@ApplicationContext context: Context) : this(
        File(context.cacheDir, "remote-images"),
        { it.toURL().openConnection() as HttpURLConnection },
        ::supportedImageType,
    )

    private val permits = Semaphore(MAX_CONCURRENT_DOWNLOADS)

    suspend fun downloadOne(url: String): DownloadedImage = withContext(Dispatchers.IO) {
        permits.withPermit {
            try {
                val uri = checkedUri(url)
                cache.mkdirs()
                val file = File(cache, urlKey(url))
                readImage(file)?.let {
                    file.setLastModified(System.currentTimeMillis())
                    return@withPermit it
                }
                file.delete()
                val temp = File.createTempFile("image-", ".part", cache)
                var responseDetails = "response=not received"
                try {
                    responseDetails = fetchWithRetry(uri, temp)
                    val extension = imageType(temp) ?: throw DownloadFailure(
                        "响应不是受支持的图片（$responseDetails, bytes=${temp.length()}）",
                    )
                    coroutineContext.ensureActive()
                    Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                    DownloadedImage(extension, file)
                } catch (e: DownloadFailure) {
                    Log.w(LOG_TAG, "附件下载失败 url=$url reason=${e.message} $responseDetails")
                    throw e
                } finally {
                    temp.delete()
                }
            } catch (e: DownloadFailure) {
                Log.w(LOG_TAG, "附件下载失败 url=$url reason=${e.message}")
                throw e
            } catch (e: IOException) {
                Log.w(LOG_TAG, "附件下载失败 url=$url reason=${e.message ?: e.javaClass.simpleName}", e)
                throw DownloadFailure("无法下载或保存图片")
            }
        }
    }

    private suspend fun fetchWithRetry(uri: URI, destination: File): String {
        var retries = 0
        while (true) {
            try {
                val details = fetch(uri, destination)
                if (destination.length() == 0L) throw DownloadFailure("图片响应为空")
                return details
            } catch (retryable: RetryableDownloadFailure) {
                destination.writeBytes(byteArrayOf())
                if (retries >= MAX_TIMEOUT_RETRIES) {
                    throw DownloadFailure("${retryable.message}（已重试 $retries 次）")
                }
                retries++
            } catch (timeout: java.net.SocketTimeoutException) {
                destination.writeBytes(byteArrayOf())
                if (retries >= MAX_TIMEOUT_RETRIES) {
                    throw DownloadFailure("连接超时（已重试 $retries 次）")
                }
                retries++
            }
        }
    }

    private suspend fun fetch(initial: URI, destination: File): String {
        val started = System.nanoTime()
        fun checkTime() {
            if (System.nanoTime() - started > 25_000_000_000L) throw java.net.SocketTimeoutException()
        }
        var uri = initial
        repeat(4) { hop ->
            coroutineContext.ensureActive()
            checkTime()
            val connection = connect(uri)
            try {
                connection.connectTimeout = 5_000
                connection.readTimeout = 5_000
                connection.instanceFollowRedirects = false
                connection.useCaches = false
                connection.setRequestProperty("Accept", "image/jpeg,image/png,image/gif,image/webp")
                when (val code = connection.responseCode) {
                    301, 302, 303, 307, 308 -> {
                        val next = connection.getHeaderField("Location")
                        if (next == null || hop == 3) throw DownloadFailure("图片重定向无效")
                        uri = checkedUri(runCatching { uri.resolve(next).toString() }.getOrNull().orEmpty())
                    }
                    HttpURLConnection.HTTP_OK -> {
                        val contentType = connection.getHeaderField("Content-Type") ?: "missing"
                        val length = connection.contentLengthLong
                        if (length > MAX_IMAGE_BYTES) throw DownloadFailure("图片超过 10 MB")
                        connection.inputStream.use { input ->
                            destination.outputStream().use { output ->
                                val buffer = ByteArray(16 * 1024)
                                var total = 0L
                                while (true) {
                                    coroutineContext.ensureActive()
                                    checkTime()
                                    val count = input.read(buffer)
                                    if (count < 0) break
                                    total += count
                                    if (total > MAX_IMAGE_BYTES) throw DownloadFailure("图片超过 10 MB")
                                    output.write(buffer, 0, count)
                                }
                                if (length >= 0 && length != total) throw RetryableDownloadFailure("图片下载不完整")
                                if (total == 0L) throw RetryableDownloadFailure("图片响应为空")
                            }
                        }
                        return "status=200 contentType=$contentType contentLength=$length"
                    }
                    else -> {
                        val contentType = connection.getHeaderField("Content-Type") ?: "missing"
                        throw DownloadFailure("服务器返回 HTTP $code (contentType=$contentType)")
                    }
                }
            } finally {
                connection.disconnect()
            }
        }
        throw DownloadFailure("图片重定向次数过多")
    }

    private fun checkedUri(value: String): URI {
        val uri = runCatching { URI(value) }.getOrNull()
        if (uri == null || !uri.scheme.equals("https", true) || uri.host == null || uri.userInfo != null) {
            throw DownloadFailure("仅支持 HTTPS 图片链接")
        }
        return uri
    }

    private fun readImage(file: File): DownloadedImage? {
        if (!file.isFile || file.length() !in 1..MAX_IMAGE_BYTES) return null
        val extension = imageType(file) ?: return null
        return DownloadedImage(extension, file)
    }

    private class DownloadFailure(message: String) : IOException(message)
    private class RetryableDownloadFailure(message: String) : IOException(message)

    private companion object {
        private const val MAX_TIMEOUT_RETRIES = 2
        private const val LOG_TAG = "AttachmentDownload"
        const val MAX_CONCURRENT_DOWNLOADS = 3
    }
}

internal fun urlKey(value: String): String = MessageDigest.getInstance("SHA-256")
    .digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

private fun supportedImageType(file: File): String? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    file.inputStream().use { BitmapFactory.decodeStream(it, null, bounds) }
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0 || bounds.outWidth.toLong() * bounds.outHeight > 40_000_000L) return null
    val extension = when (bounds.outMimeType) {
        "image/jpeg" -> "jpg"
        "image/png" -> "png"
        "image/gif" -> "gif"
        "image/webp" -> "webp"
        else -> return null
    }
    val sample = BitmapFactory.Options().apply {
        inSampleSize = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / inSampleSize > 512) inSampleSize *= 2
    }
    val decoded = file.inputStream().use { BitmapFactory.decodeStream(it, null, sample) } ?: return null
    decoded.recycle()
    return extension
}
