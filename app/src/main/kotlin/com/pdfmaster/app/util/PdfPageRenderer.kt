package com.pdfmaster.app.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

const val A4_HEIGHT_TO_WIDTH = 1.414f

fun pagesToRender(firstVisible: Int, lastVisible: Int, pageCount: Int, prefetch: Int): List<Int> {
    if (pageCount <= 0) return emptyList()
    val last = pageCount - 1
    val visibleFirst = firstVisible.coerceIn(0, last)
    val visibleLast = maxOf(firstVisible, lastVisible).coerceIn(0, last)
    val visible = (visibleFirst..visibleLast).toList()
    val after = ((visibleLast + 1)..(visibleLast + prefetch).coerceAtMost(last)).toList()
    val before = ((visibleFirst - prefetch).coerceAtLeast(0) until visibleFirst).reversed().toList()
    return visible + after + before
}

class PdfPageRenderer private constructor(
    private val pfd: ParcelFileDescriptor,
    private val renderer: PdfRenderer,
) {
    private val mutex = Mutex()
    private var closed = false

    val pageCount: Int = renderer.pageCount

    suspend fun pageHeightToWidthRatios(pages: IntRange): List<Float> = mutex.withLock {
        withContext(Dispatchers.IO) {
            pages.map { index ->
                if (closed) return@map A4_HEIGHT_TO_WIDTH
                runCatching {
                    renderer.openPage(index).use { it.height.toFloat() / it.width.toFloat() }
                }.getOrDefault(A4_HEIGHT_TO_WIDTH)
            }
        }
    }

    suspend fun render(index: Int, width: Int): Bitmap? = mutex.withLock {
        withContext(Dispatchers.IO) {
            if (closed || index !in 0 until pageCount) return@withContext null
            runCatching {
                renderer.openPage(index).use { page ->
                    val height = (width * page.height.toFloat() / page.width.toFloat()).toInt()
                    Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { bitmap ->
                        bitmap.eraseColor(Color.WHITE)
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    }
                }
            }.getOrNull()
        }
    }

    suspend fun close() = mutex.withLock {
        if (closed) return@withLock
        closed = true
        runCatching { renderer.close() }
        runCatching { pfd.close() }
    }

    companion object {
        suspend fun open(context: Context, uri: Uri): PdfPageRenderer? = withContext(Dispatchers.IO) {
            val pfd = runCatching { context.contentResolver.openFileDescriptor(uri, "r") }.getOrNull()
                ?: return@withContext null
            runCatching { PdfPageRenderer(pfd, PdfRenderer(pfd)) }
                .onFailure { runCatching { pfd.close() } }
                .getOrNull()
        }
    }
}

class PageBitmapCache(
    maxBytes: Int,
    private val onEvicted: (Int) -> Unit,
) : LruCache<Int, Bitmap>(maxBytes) {
    override fun sizeOf(key: Int, value: Bitmap): Int = value.allocationByteCount

    override fun entryRemoved(evicted: Boolean, key: Int, oldValue: Bitmap, newValue: Bitmap?) {
        if (newValue == null) onEvicted(key)
    }
}
