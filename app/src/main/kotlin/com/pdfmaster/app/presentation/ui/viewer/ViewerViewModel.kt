package com.pdfmaster.app.presentation.ui.viewer

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.print.PrintAttributes
import android.print.PrintManager
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pdfmaster.app.analytics.Analytics
import com.pdfmaster.app.analytics.AnalyticsEvent
import com.pdfmaster.app.data.local.database.PdfDao
import com.pdfmaster.app.data.local.entity.RecentFileEntity
import com.pdfmaster.app.data.local.preferences.UserPreferences
import com.pdfmaster.app.domain.repository.PdfReadingMode
import com.pdfmaster.app.util.ExtractedTextBlock
import com.pdfmaster.app.util.A4_HEIGHT_TO_WIDTH
import com.pdfmaster.app.util.FileUtils
import com.pdfmaster.app.util.PageBitmapCache
import com.pdfmaster.app.util.PdfPageRenderer
import com.pdfmaster.app.util.pagesToRender
import com.pdfmaster.app.util.PdfOpenResult
import com.pdfmaster.app.util.PdfUtils
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject

data class ViewerUiState(
    val uri: Uri? = null,
    val fileName: String = "",
    val pageCount: Int = 0,
    val currentPage: Int = 0,
    val pages: List<Bitmap?> = emptyList(),
    val pageHeightToWidthRatios: List<Float> = emptyList(),
    val isLoading: Boolean = true,
    val error: String? = null,
    val showControls: Boolean = true,
    val zoom: Float = 1f,
    val isPasswordProtected: Boolean = false,
    val accessLost: Boolean = false,
    val isUnlocked: Boolean = false,
    val passwordError: Boolean = false,
    val searchQuery: String = "",
    val searchResults: List<SearchResultItem> = emptyList(),
    val readingMode: PdfReadingMode = PdfReadingMode.NORMAL
)

private val recentCopiesMutex = Mutex()

private const val PAGE_PREFETCH = 2
private const val PAGE_CACHE_SHARE_OF_HEAP = 5
private const val PAGES_ALWAYS_CACHED = 2 * PAGE_PREFETCH + 3
private const val MAX_RENDER_WIDTH_PX = 1080
private const val PAGE_SIZE_CHUNK = 50

private const val ACCESS_LOST_MESSAGE =
    "PDF Master can no longer open this file. It may have been moved or deleted, or the app you opened it from only gave access for that visit. Open it again from that app, or find it on your phone."

data class SearchResultItem(
    val pageNumber: Int,
    val text: String,
    val context: String
)

@HiltViewModel
class ViewerViewModel @Inject constructor(
    private val pdfDao: PdfDao,
    private val userPreferences: UserPreferences,
    private val analytics: Analytics,
) : ViewModel() {

    private val _uiState = MutableStateFlow(ViewerUiState())
    val uiState: StateFlow<ViewerUiState> = _uiState.asStateFlow()

    private var pageRenderer: PdfPageRenderer? = null
    private var pageCache: PageBitmapCache? = null
    private var renderJob: Job? = null
    private var loadJob: Job? = null
    private val visiblePages = MutableStateFlow(0..0)

    // In-PDF search: extracted text cache (per page) + the active search job and a guard.
    private var extractedTextByPage: Map<Int, List<ExtractedTextBlock>>? = null
    private var searchJob: Job? = null
    private val searchMutex = Mutex()

    init {
        loadReadingModePreference()
    }

    private fun loadReadingModePreference() {
        viewModelScope.launch {
            userPreferences.getPdfReadingMode().collect { mode ->
                _uiState.update { it.copy(readingMode = mode) }
            }
        }
    }

    fun setReadingMode(mode: PdfReadingMode) {
        viewModelScope.launch {
            userPreferences.setPdfReadingMode(mode)
        }
    }

    fun cycleReadingMode() {
        val currentMode = _uiState.value.readingMode
        val modes = PdfReadingMode.entries
        val nextIndex = (modes.indexOf(currentMode) + 1) % modes.size
        setReadingMode(modes[nextIndex])
    }

    fun loadPdf(context: Context, uri: Uri, title: String?, recentUri: Uri = uri) {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            // Drop references and clear the UI's page list in the SAME update so Compose
            // stops drawing the old bitmaps. We deliberately do NOT recycle() here: the old
            // bitmaps may still be bound to a frame in flight, and recycling them crashed
            // with "trying to use a recycled bitmap". GC reclaims them once unreferenced.
            releasePages()
            // Invalidate the search-text cache for the new document.
            searchJob?.cancel()
            extractedTextByPage = null

            _uiState.update {
                it.copy(isLoading = true, error = null, accessLost = false, isPasswordProtected = false, isUnlocked = false, pages = emptyList())
            }

            try {
                val fileName = title ?: FileUtils.getFileName(context, uri)
                val pageCount = when (val result = PdfUtils.openPdf(context, uri)) {
                    is PdfOpenResult.Opened -> result.pageCount
                    PdfOpenResult.PasswordProtected -> {
                        _uiState.update { it.copy(isLoading = false, isPasswordProtected = true) }
                        return@launch
                    }
                    PdfOpenResult.AccessLost -> {
                        _uiState.update { it.copy(isLoading = false, accessLost = true, error = ACCESS_LOST_MESSAGE) }
                        return@launch
                    }
                    PdfOpenResult.Empty -> {
                        _uiState.update {
                            it.copy(isLoading = false, error = "This PDF is empty (0 bytes). It may not have finished saving or downloading.")
                        }
                        return@launch
                    }
                    PdfOpenResult.Unreadable -> {
                        _uiState.update {
                            it.copy(isLoading = false, error = "Could not open this PDF. The file may be corrupted or in an unsupported format.")
                        }
                        return@launch
                    }
                }

                val renderer = PdfPageRenderer.open(context, uri)
                if (renderer == null) {
                    _uiState.update {
                        it.copy(isLoading = false, error = "Could not open this PDF. The file may be corrupted or in an unsupported format.")
                    }
                    return@launch
                }
                pageRenderer = renderer

                _uiState.update {
                    it.copy(
                        uri = uri,
                        fileName = fileName,
                        pageCount = pageCount,
                        pages = List(pageCount) { null },
                        pageHeightToWidthRatios = List(pageCount) { A4_HEIGHT_TO_WIDTH },
                        isLoading = false
                    )
                }

                startRenderingVisiblePages(context, renderer)

                // Add to recent files
                addToRecent(context, recentUri, fileName, pageCount)

            } catch (e: SecurityException) {
                _uiState.update { it.copy(isLoading = false, accessLost = true, error = ACCESS_LOST_MESSAGE) }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        error = "Failed to open PDF: ${e.message}"
                    )
                }
            }
        }
    }

    fun onVisiblePagesChanged(first: Int, last: Int) {
        visiblePages.value = first..last
    }

    private fun startRenderingVisiblePages(context: Context, renderer: PdfPageRenderer) {
        val metrics = context.resources.displayMetrics
        val width = minOf(metrics.widthPixels, metrics.heightPixels, MAX_RENDER_WIDTH_PX)
        val cache = PageBitmapCache(pageCacheBytes(context, width)) { index -> setPage(index, null) }
        pageCache = cache
        renderJob = viewModelScope.launch {
            launch {
                for (start in 0 until renderer.pageCount step PAGE_SIZE_CHUNK) {
                    val chunk = start until minOf(start + PAGE_SIZE_CHUNK, renderer.pageCount)
                    val ratios = renderer.pageHeightToWidthRatios(chunk)
                    _uiState.update { state ->
                        if (state.pageHeightToWidthRatios.size != renderer.pageCount) return@update state
                        state.copy(
                            pageHeightToWidthRatios = state.pageHeightToWidthRatios.toMutableList().also { list ->
                                chunk.forEachIndexed { i, index -> list[index] = ratios[i] }
                            }
                        )
                    }
                }
            }
            visiblePages.collectLatest { visible ->
                for (index in pagesToRender(visible.first, visible.last, renderer.pageCount, PAGE_PREFETCH)) {
                    if (cache.get(index) != null) continue
                    withContext(NonCancellable) {
                        val bitmap = renderer.render(index, width) ?: return@withContext
                        cache.put(index, bitmap)
                        if (cache.get(index) === bitmap) setPage(index, bitmap)
                    }
                }
            }
        }
    }

    private fun setPage(index: Int, bitmap: Bitmap?) {
        _uiState.update { state ->
            if (index !in state.pages.indices) return@update state
            state.copy(pages = state.pages.toMutableList().also { it[index] = bitmap })
        }
    }

    private fun pageCacheBytes(context: Context, width: Int): Int {
        val memoryClassMb = (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).memoryClass
        val a4PageBytes = (width * width * A4_HEIGHT_TO_WIDTH * 4).toInt()
        return maxOf(memoryClassMb * 1024 * 1024 / PAGE_CACHE_SHARE_OF_HEAP, a4PageBytes * PAGES_ALWAYS_CACHED)
    }

    private fun releasePages() {
        renderJob?.cancel()
        renderJob = null
        val cache = pageCache
        pageCache = null
        cache?.evictAll()
        pageRenderer?.let { renderer -> viewModelScope.launch { renderer.close() } }
        pageRenderer = null
        visiblePages.value = 0..0
    }

    fun unlockPdf(context: Context, uri: Uri, password: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(passwordError = false) }

            // Validate the password against the encrypted PDF before unlocking.
            val correct = runCatching {
                PdfUtils.verifyPassword(context, uri, password)
            }.getOrDefault(false)

            if (!correct) {
                _uiState.update { it.copy(passwordError = true, isUnlocked = false) }
                return@launch
            }

            // Decrypt to a temp copy so rendering works without re-prompting for the password.
            val outputFile = File(context.cacheDir, "unlocked_${System.currentTimeMillis()}.pdf")
            val decrypted = runCatching {
                PdfUtils.decryptPdf(context, uri, password, outputFile)
            }.getOrDefault(false)

            _uiState.update {
                it.copy(isUnlocked = true, passwordError = false, isPasswordProtected = false)
            }
            // Prefer the decrypted copy; fall back to the original if decryption failed.
            if (decrypted && outputFile.exists() && outputFile.length() > 0) {
                loadPdf(context, Uri.fromFile(outputFile), FileUtils.getFileName(context, uri), recentUri = uri)
            } else {
                loadPdf(context, uri, null)
            }
        }
    }

    fun setCurrentPage(page: Int) {
        _uiState.update { it.copy(currentPage = page) }
    }

    fun setZoom(zoom: Float) {
        _uiState.update { it.copy(zoom = zoom.coerceIn(1f, 5f)) }
    }

    fun toggleControls() {
        _uiState.update { it.copy(showControls = !it.showControls) }
    }

    fun search(context: Context, query: String) {
        _uiState.update { it.copy(searchQuery = query) }

        val q = query.trim()
        if (q.length < 2) {
            searchJob?.cancel()
            _uiState.update { it.copy(searchResults = emptyList()) }
            return
        }

        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            val uri = _uiState.value.uri ?: return@launch
            val pages = ensureTextExtracted(context, uri)

            val results = pages.entries
                .sortedBy { it.key }
                .flatMap { (pageIndex, blocks) ->
                    blocks
                        .filter { it.text.contains(q, ignoreCase = true) }
                        .map { block ->
                            SearchResultItem(
                                pageNumber = pageIndex + 1,
                                text = q,
                                context = block.text.trim().take(160),
                            )
                        }
                }

            analytics.track(AnalyticsEvent.SearchPerformed(queryLength = q.length, resultCount = results.size))
            _uiState.update { it.copy(searchResults = results) }
        }
    }

    /**
     * Extracts text for every page once (via PdfUtils) and caches it, so subsequent
     * keystrokes filter in-memory. Guarded by a mutex against concurrent extraction.
     */
    private suspend fun ensureTextExtracted(
        context: Context,
        uri: Uri,
    ): Map<Int, List<ExtractedTextBlock>> {
        extractedTextByPage?.let { return it }
        return searchMutex.withLock {
            extractedTextByPage?.let { return it }
            val count = _uiState.value.pageCount
            val map = LinkedHashMap<Int, List<ExtractedTextBlock>>(count)
            for (page in 0 until count) {
                if (!currentCoroutineContext().isActive) break
                map[page] = runCatching {
                    PdfUtils.extractTextBlocks(context, uri, page)
                }.getOrDefault(emptyList())
            }
            extractedTextByPage = map
            map
        }
    }

    fun shareFile(context: Context) {
        _uiState.value.uri?.let { uri ->
            try {
                // For content URIs, we need to copy to a temp file first for reliable sharing
                val shareUri = if (uri.scheme == "content") {
                    // Copy to cache for sharing
                    val fileName = _uiState.value.fileName.ifEmpty { "document.pdf" }
                    val cacheFile = java.io.File(context.cacheDir, "share_$fileName")
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        cacheFile.outputStream().use { output ->
                            input.copyTo(output)
                        }
                    }
                    androidx.core.content.FileProvider.getUriForFile(
                        context,
                        "${context.packageName}.fileprovider",
                        cacheFile
                    )
                } else if (uri.scheme == "file") {
                    val file = java.io.File(uri.path!!)
                    androidx.core.content.FileProvider.getUriForFile(
                        context,
                        "${context.packageName}.fileprovider",
                        file
                    )
                } else {
                    uri
                }

                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "application/pdf"
                    putExtra(Intent.EXTRA_STREAM, shareUri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(Intent.createChooser(intent, "Share PDF"))
            } catch (e: Exception) {
                e.printStackTrace()
                _uiState.update { it.copy(error = "Failed to share: ${e.message}") }
            }
        } ?: run {
            _uiState.update { it.copy(error = "No file to share") }
        }
    }

    fun printFile(context: Context) {
        _uiState.value.uri?.let { uri ->
            val printManager = context.getSystemService(Context.PRINT_SERVICE) as PrintManager
            val jobName = "${context.packageName} - ${_uiState.value.fileName}"

            try {
                val printAdapter = PdfPrintAdapter(context, uri, _uiState.value.fileName)
                printManager.print(
                    jobName,
                    printAdapter,
                    PrintAttributes.Builder()
                        .setMediaSize(PrintAttributes.MediaSize.ISO_A4)
                        .build()
                )
            } catch (e: Exception) {
                // Handle print error
            }
        }
    }

    private suspend fun addToRecent(context: Context, uri: Uri, fileName: String, pageCount: Int) = recentCopiesMutex.withLock {
        val recentUri = withContext(Dispatchers.IO) { FileUtils.stableUriForRecent(context, uri) }
        val fileSize = FileUtils.getFileSize(context, recentUri)

        val recentFile = RecentFileEntity(
            id = recentUri.hashCode().toLong(),
            uri = recentUri.toString(),
            name = fileName,
            size = fileSize,
            lastOpenedAt = System.currentTimeMillis()
        )

        pdfDao.insertRecentFile(recentFile)
        pdfDao.trimRecentFiles(50)
        val keptUris = pdfDao.getRecentFiles(50).first().map { it.uri } +
            pdfDao.getAllDocuments().first().map { it.uri }
        withContext(Dispatchers.IO) { FileUtils.deleteUnusedOpenedCopies(context, keptUris.toSet()) }
    }

    override fun onCleared() {
        super.onCleared()
        renderJob?.cancel()
        pageCache?.evictAll()
        pageRenderer?.let { renderer -> CoroutineScope(Dispatchers.IO).launch { renderer.close() } }
    }
}

// Print adapter for PDF files
class PdfPrintAdapter(
    private val context: Context,
    private val uri: Uri,
    private val fileName: String
) : android.print.PrintDocumentAdapter() {

    override fun onLayout(
        oldAttributes: PrintAttributes?,
        newAttributes: PrintAttributes,
        cancellationSignal: android.os.CancellationSignal?,
        callback: LayoutResultCallback,
        extras: android.os.Bundle?
    ) {
        if (cancellationSignal?.isCanceled == true) {
            callback.onLayoutCancelled()
            return
        }

        val info = android.print.PrintDocumentInfo.Builder(fileName)
            .setContentType(android.print.PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
            .build()

        callback.onLayoutFinished(info, true)
    }

    override fun onWrite(
        pages: Array<out android.print.PageRange>?,
        destination: android.os.ParcelFileDescriptor,
        cancellationSignal: android.os.CancellationSignal?,
        callback: WriteResultCallback
    ) {
        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                android.os.ParcelFileDescriptor.AutoCloseOutputStream(destination).use { output ->
                    input.copyTo(output)
                }
            }
            callback.onWriteFinished(arrayOf(android.print.PageRange.ALL_PAGES))
        } catch (e: Exception) {
            callback.onWriteFailed(e.message)
        }
    }
}
