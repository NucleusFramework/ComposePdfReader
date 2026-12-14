package dev.nucleusframework.pdfium

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import dev.nucleusframework.pdfium.jvm.FPDF_ANNOT
import dev.nucleusframework.pdfium.jvm.Pdfium
import dev.nucleusframework.pdfium.jvm.PdfiumBridge
import java.util.concurrent.ExecutorService
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ImageInfo

/**
 * JVM PDF document backed by a **pool** of PDFium document handles. All handles reference
 * the **same** native byte buffer (one allocation, shared across the pool) but each has its
 * own dispatcher/thread, so renders for different pages run in parallel across CPU cores.
 *
 * Rendering is still zero-copy: PDFium writes BGRA directly into each Skia Bitmap's pixel
 * memory (`peekPixels().addr`).
 */
internal actual class PdfDocument internal constructor(
    private val source: NativeSource,
    private val handles: LongArray,
    // Per-document FPDF_FORMHANDLE (parallel to [handles]). May be 0 if PDFium refused to
    // init the form-fill environment for that handle; render code falls back to no overlay.
    private val formHandles: LongArray,
    private val dispatchers: Array<CoroutineDispatcher>,
    private val executors: Array<ExecutorService>,
) {
    actual val pageCount: Int = PdfiumBridge.nGetPageCount(handles[0])
    actual val metadata: PdfMetadata = PdfMetadata(
        title = PdfiumBridge.nGetMeta(handles[0], "Title"),
        author = PdfiumBridge.nGetMeta(handles[0], "Author"),
        subject = PdfiumBridge.nGetMeta(handles[0], "Subject"),
        keywords = PdfiumBridge.nGetMeta(handles[0], "Keywords"),
        creator = PdfiumBridge.nGetMeta(handles[0], "Creator"),
        producer = PdfiumBridge.nGetMeta(handles[0], "Producer"),
    )

    private val nextSlot = AtomicInteger(0)
    private fun pickSlot(): Int = (nextSlot.getAndIncrement() and Int.MAX_VALUE) % handles.size

    actual suspend fun pageSize(pageIndex: Int): PageSize {
        val slot = pickSlot()
        return withContext(dispatchers[slot]) {
            val handle = handles[slot]
            val page = PdfiumBridge.nLoadPage(handle, pageIndex)
            if (page == 0L) return@withContext PageSize(0f, 0f)
            try {
                PageSize(
                    widthPoints = PdfiumBridge.nGetPageWidth(page),
                    heightPoints = PdfiumBridge.nGetPageHeight(page),
                )
            } finally {
                PdfiumBridge.nClosePage(page)
            }
        }
    }

    actual suspend fun renderPage(
        pageIndex: Int,
        widthPx: Int,
        heightPx: Int,
        quality: RenderQuality,
    ): ImageBitmap {
        val slot = pickSlot()
        return withContext(dispatchers[slot]) {
            val handle = handles[slot]
            val info = ImageInfo.makeN32(widthPx, heightPx, ColorAlphaType.PREMUL)
            val bitmap = Bitmap().apply { allocPixels(info) }
            val pixmap = bitmap.peekPixels()
                ?: error("Skia peekPixels returned null")
            val addr = pixmap.addr
            val page = PdfiumBridge.nLoadPage(handle, pageIndex)
            check(page != 0L) { "PDFium load page $pageIndex failed (err=${PdfiumBridge.nGetLastError()})" }
            try {
                val ok = PdfiumBridge.nRenderPageToAddress(
                    page = page,
                    // PREVIEW skips form-fill to keep thumbnail renders cheap; FULL passes the
                    // form handle so signatures + interactive widgets render correctly.
                    form = if (quality == RenderQuality.FULL) formHandles[slot] else 0L,
                    address = addr,
                    width = widthPx,
                    height = heightPx,
                    flags = quality.toFlags(),
                )
                check(ok) { "PDFium render failed (err=${PdfiumBridge.nGetLastError()})" }
            } finally {
                PdfiumBridge.nClosePage(page)
            }
            bitmap.asComposeImageBitmap()
        }
    }

    actual suspend fun pageText(pageIndex: Int): String {
        val slot = pickSlot()
        return withContext(dispatchers[slot]) {
            val handle = handles[slot]
            val page = PdfiumBridge.nLoadPage(handle, pageIndex)
            if (page == 0L) return@withContext ""
            try {
                PdfiumBridge.nGetPageText(page).orEmpty()
            } finally {
                PdfiumBridge.nClosePage(page)
            }
        }
    }

    actual suspend fun pageTextLayout(pageIndex: Int): PageTextLayout {
        val slot = pickSlot()
        return withContext(dispatchers[slot]) {
            val handle = handles[slot]
            val page = PdfiumBridge.nLoadPage(handle, pageIndex)
            if (page == 0L) return@withContext PageTextLayout.Empty
            try {
                val size = PageSize(
                    widthPoints = PdfiumBridge.nGetPageWidth(page),
                    heightPoints = PdfiumBridge.nGetPageHeight(page),
                )
                // Rect level (line runs + bounded text).
                val rectCount = PdfiumBridge.nCountTextRects(page)
                val rectBoxes: FloatArray
                val rectTexts: Array<String>
                if (rectCount > 0) {
                    val boxes = FloatArray(rectCount * 4)
                    val texts = arrayOfNulls<String>(rectCount)
                    val written = PdfiumBridge.nExtractTextRects(page, boxes, texts)
                    rectTexts = Array(written) { texts[it].orEmpty() }
                    rectBoxes = if (written == rectCount) boxes else boxes.copyOf(written * 4)
                } else {
                    rectBoxes = FloatArray(0)
                    rectTexts = emptyArray()
                }
                // Char level (per-glyph codepoint + box).
                val charCount = PdfiumBridge.nCountPageChars(page)
                val charCodepoints: IntArray
                val charBoxes: FloatArray
                if (charCount > 0) {
                    val cps = IntArray(charCount)
                    val cbs = FloatArray(charCount * 4)
                    val written = PdfiumBridge.nExtractCharBoxes(page, cps, cbs)
                    charCodepoints = if (written == charCount) cps else cps.copyOf(written)
                    charBoxes = if (written == charCount) cbs else cbs.copyOf(written * 4)
                } else {
                    charCodepoints = IntArray(0)
                    charBoxes = FloatArray(0)
                }
                PageTextLayout(pageIndex, size, rectBoxes, rectTexts, charCodepoints, charBoxes)
            } finally {
                PdfiumBridge.nClosePage(page)
            }
        }
    }

    actual suspend fun pageLinks(pageIndex: Int): PageLinks {
        val slot = pickSlot()
        return withContext(dispatchers[slot]) {
            val handle = handles[slot]
            val page = PdfiumBridge.nLoadPage(handle, pageIndex)
            if (page == 0L) return@withContext PageLinks.Empty
            try {
                val size = PageSize(
                    widthPoints = PdfiumBridge.nGetPageWidth(page),
                    heightPoints = PdfiumBridge.nGetPageHeight(page),
                )
                val count = try {
                    PdfiumBridge.nCountPageLinks(handle, page)
                } catch (_: UnsatisfiedLinkError) {
                    // Prebuilt JNI glue for this OS predates the link API — degrade to no links.
                    return@withContext PageLinks(pageIndex, size, emptyList())
                }
                if (count <= 0) return@withContext PageLinks(pageIndex, size, emptyList())
                val boxes = FloatArray(count * 4)
                val uris = arrayOfNulls<String>(count)
                val destPages = IntArray(count)
                val isWeb = BooleanArray(count)
                val written = PdfiumBridge.nExtractPageLinks(handle, page, boxes, uris, destPages, isWeb)
                pageLinksFromArrays(pageIndex, size, boxes, uris, destPages, isWeb, written)
            } finally {
                PdfiumBridge.nClosePage(page)
            }
        }
    }

    actual fun close() {
        runBlocking {
            for (i in handles.indices) {
                withContext(dispatchers[i]) {
                    // Form-fill env must be torn down BEFORE its underlying document —
                    // FPDFDOC_ExitFormFillEnvironment dereferences the FPDF_DOCUMENT.
                    PdfiumBridge.nCloseFormEnv(formHandles[i])
                    PdfiumBridge.nCloseDocument(handles[i])
                }
            }
        }
        when (source) {
            is NativeSource.Buffer -> PdfiumBridge.nFreeBuffer(source.address)
            is NativeSource.File -> PdfiumBridge.nCloseFile(source.address)
        }
        executors.forEach { it.shutdown() }
    }

    private fun RenderQuality.toFlags(): Int = when (this) {
        RenderQuality.PREVIEW -> 0
        RenderQuality.FULL -> FPDF_ANNOT
    }
}

// PDFium internally uses FreeType's `FT_Library`, a global singleton which FreeType explicitly
// documents as "not thread-safe". Two threads rendering any page that touches fonts will
// corrupt FreeType's heap → SIGSEGV in libfreetype. So even with distinct FPDF_DOCUMENT
// handles, we cannot parallelize. POOL_SIZE stays at 1; Chromium works around this by
// running PDFium in a separate process, which we can't do from the JVM without major work.
private const val POOL_SIZE: Int = 1

internal actual suspend fun openPdfDocument(bytes: ByteArray, password: String?): PdfDocument =
    withContext(Pdfium.sharedDispatcher) {
        val bufferAddr = PdfiumBridge.nAllocBuffer(bytes)
        if (bufferAddr == 0L) error("Failed to allocate native PDF buffer")
        try {
            val handles = LongArray(POOL_SIZE)
            for (i in 0 until POOL_SIZE) {
                val h = PdfiumBridge.nOpenDocumentFromMemory(bufferAddr, bytes.size.toLong(), password)
                if (h == 0L) {
                    // Cleanup previously opened handles. The buffer is freed by the catch
                    // below — freeing it here too double-frees it (native abort).
                    for (j in 0 until i) PdfiumBridge.nCloseDocument(handles[j])
                    error("PDFium refused to open document (err=${PdfiumBridge.nGetLastError()})")
                }
                handles[i] = h
            }
            val pairs = Array(POOL_SIZE) { Pdfium.newDispatcher() }
            val dispatchers = Array(POOL_SIZE) { pairs[it].first }
            val executors = Array(POOL_SIZE) { pairs[it].second }
            // Init one form-fill env per document handle. PDFium tolerates docs without forms
            // (the handle still returns non-zero) — FPDF_FFLDraw is a no-op for pages with
            // no widgets, so eager init costs only a small struct allocation per document.
            val formHandles = LongArray(POOL_SIZE) { PdfiumBridge.nInitFormEnv(handles[it]) }
            PdfDocument(NativeSource.Buffer(bufferAddr), handles, formHandles, dispatchers, executors)
        } catch (t: Throwable) {
            PdfiumBridge.nFreeBuffer(bufferAddr)
            throw t
        }
    }

internal sealed interface NativeSource {
    class Buffer(val address: Long) : NativeSource
    class File(val address: Long) : NativeSource
}

internal actual suspend fun openPdfDocument(path: String, password: String?): PdfDocument {
    // The native open can't be interrupted, so a caller cancelled while it runs still gets to the
    // end of it, and withContext then drops the finished document. Close it here, or its file
    // stays open (and locked, on Windows) for the life of the process.
    var opened: PdfDocument? = null
    try {
        return withContext(Pdfium.sharedDispatcher) { openPdfFile(path, password).also { opened = it } }
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        opened?.close()
        throw cancelled
    }
}

private fun openPdfFile(path: String, password: String?): PdfDocument =
    run {
        val source = PdfiumBridge.nOpenFile(path)
        if (source == 0L) error("Unable to open PDF file")
        try {
            val handles = LongArray(POOL_SIZE)
            for (i in handles.indices) {
                val handle = PdfiumBridge.nOpenDocumentFromFile(source, password)
                if (handle == 0L) {
                    for (j in 0 until i) PdfiumBridge.nCloseDocument(handles[j])
                    error("PDFium refused to open document (err=${PdfiumBridge.nGetLastError()})")
                }
                handles[i] = handle
            }
            val pairs = Array(POOL_SIZE) { Pdfium.newDispatcher() }
            val dispatchers = Array(POOL_SIZE) { pairs[it].first }
            val executors = Array(POOL_SIZE) { pairs[it].second }
            val formHandles = LongArray(POOL_SIZE) { PdfiumBridge.nInitFormEnv(handles[it]) }
            PdfDocument(NativeSource.File(source), handles, formHandles, dispatchers, executors)
        } catch (t: Throwable) {
            PdfiumBridge.nCloseFile(source)
            throw t
        }
    }
