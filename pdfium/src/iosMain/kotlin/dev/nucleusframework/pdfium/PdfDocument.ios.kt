package dev.nucleusframework.pdfium

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import dev.nucleusframework.pdfium.native.FPDFBitmap_BGRA
import dev.nucleusframework.pdfium.native.FPDFBitmap_CreateEx
import dev.nucleusframework.pdfium.native.FPDFBitmap_Destroy
import dev.nucleusframework.pdfium.native.FPDFBitmap_FillRect
import dev.nucleusframework.pdfium.native.FPDFText_ClosePage
import dev.nucleusframework.pdfium.native.FPDFText_CountChars
import dev.nucleusframework.pdfium.native.FPDFText_CountRects
import dev.nucleusframework.pdfium.native.FPDFText_GetBoundedText
import dev.nucleusframework.pdfium.native.FPDFText_GetCharBox
import dev.nucleusframework.pdfium.native.FPDFText_GetRect
import dev.nucleusframework.pdfium.native.FPDFText_GetText
import dev.nucleusframework.pdfium.native.FPDFText_GetUnicode
import dev.nucleusframework.pdfium.native.FPDFText_LoadPage
import kotlinx.cinterop.FloatVar
import kotlinx.cinterop.DoubleVar
import kotlinx.cinterop.value
import dev.nucleusframework.pdfium.native.FORM_OnAfterLoadPage
import dev.nucleusframework.pdfium.native.FORM_OnBeforeClosePage
import dev.nucleusframework.pdfium.native.FPDFDOC_ExitFormFillEnvironment
import dev.nucleusframework.pdfium.native.FPDFDOC_InitFormFillEnvironment
import dev.nucleusframework.pdfium.native.FPDF_ANNOT
import dev.nucleusframework.pdfium.native.FPDF_CloseDocument
import dev.nucleusframework.pdfium.native.FPDF_ClosePage
import dev.nucleusframework.pdfium.native.FPDF_FFLDraw
import dev.nucleusframework.pdfium.native.FPDF_FORMFILLINFO
import dev.nucleusframework.pdfium.native.FPDF_GetLastError
import dev.nucleusframework.pdfium.native.FPDF_GetMetaText
import dev.nucleusframework.pdfium.native.FPDF_GetPageCount
import dev.nucleusframework.pdfium.native.FPDF_GetPageHeightF
import dev.nucleusframework.pdfium.native.FPDF_GetPageWidthF
import dev.nucleusframework.pdfium.native.FPDF_InitLibraryWithConfig
import dev.nucleusframework.pdfium.native.FPDF_LIBRARY_CONFIG
import dev.nucleusframework.pdfium.native.FPDF_LoadMemDocument64
import dev.nucleusframework.pdfium.native.FPDFBookmark_GetFirstChild
import dev.nucleusframework.pdfium.native.FPDFBookmark_GetNextSibling
import dev.nucleusframework.pdfium.native.FPDFBookmark_GetTitle
import dev.nucleusframework.pdfium.native.FPDFBookmark_GetDest
import dev.nucleusframework.pdfium.native.FPDFPage_GetMediaBox
import dev.nucleusframework.pdfium.native.FPDF_GetPageBoundingBox
import dev.nucleusframework.pdfium.native.FPDFPage_GetCropBox
import dev.nucleusframework.pdfium.native.FPDF_LoadPage
import dev.nucleusframework.pdfium.native.FPDF_RenderPageBitmap
import cnames.structs.fpdf_document_t__
import cnames.structs.fpdf_form_handle_t__
import cnames.structs.fpdf_link_t__
import dev.nucleusframework.pdfium.native.FPDFAction_GetDest
import dev.nucleusframework.pdfium.native.FPDFAction_GetType
import dev.nucleusframework.pdfium.native.FPDFAction_GetURIPath
import dev.nucleusframework.pdfium.native.FPDFDest_GetDestPageIndex
import dev.nucleusframework.pdfium.native.FPDFLink_CloseWebLinks
import dev.nucleusframework.pdfium.native.FPDFLink_CountRects
import dev.nucleusframework.pdfium.native.FPDFLink_CountWebLinks
import dev.nucleusframework.pdfium.native.FPDFLink_Enumerate
import dev.nucleusframework.pdfium.native.FPDFLink_GetAction
import dev.nucleusframework.pdfium.native.FPDFLink_GetAnnotRect
import dev.nucleusframework.pdfium.native.FPDFLink_GetDest
import dev.nucleusframework.pdfium.native.FPDFLink_GetRect
import dev.nucleusframework.pdfium.native.FPDFLink_GetURL
import dev.nucleusframework.pdfium.native.FPDFLink_LoadWebLinks
import dev.nucleusframework.pdfium.native.FS_RECTF
import dev.nucleusframework.pdfium.native.PDFACTION_GOTO
import dev.nucleusframework.pdfium.native.PDFACTION_UNSUPPORTED
import dev.nucleusframework.pdfium.native.PDFACTION_URI
import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.nativeHeap
import kotlin.concurrent.AtomicReference
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.Pinned
import kotlinx.cinterop.UShortVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.convert
import kotlinx.cinterop.get
import kotlinx.cinterop.interpretCPointer
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pin
import kotlinx.cinterop.ptr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ImageInfo

// PDFium is not thread-safe. Serialize every call through a single-threaded dispatcher.
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
private val pdfiumDispatcher = Dispatchers.Default.limitedParallelism(1)

@OptIn(ExperimentalForeignApi::class)
private object PdfiumInit {
    private val ready = AtomicReference(false)
    fun ensure() {
        if (ready.value) return
        memScoped {
            val config = alloc<FPDF_LIBRARY_CONFIG>().apply {
                version = 2
                m_pUserFontPaths = null
                m_pIsolate = null
                m_v8EmbedderSlot = 0u
            }
            FPDF_InitLibraryWithConfig(config.ptr)
        }
        ready.value = true
    }
}

@OptIn(ExperimentalForeignApi::class)
internal actual class PdfDocument(
    private val handle: CPointer<fpdf_document_t__>,
    // PDFium keeps a borrowed reference to the source byte buffer for the document's lifetime.
    // The pin must stay alive until close() or PDFium will dereference freed memory on the
    // next FPDF_LoadPage / FPDF_GetMetaText call.
    private val pinnedBuffer: Pinned<ByteArray>,
    // Per-document FPDF_FORMHANDLE used for FPDF_FFLDraw widget overlay (signatures, form
    // fields). May be null if PDFium refused init — render falls back to no overlay.
    private val formHandle: CPointer<fpdf_form_handle_t__>?,
    // The FPDF_FORMFILLINFO backing the form handle. Must out-live the handle; freed in close().
    private val formInfoPtr: CPointer<FPDF_FORMFILLINFO>?,
) {
    actual val pageCount: Int = FPDF_GetPageCount(handle)
    actual val metadata: PdfMetadata = PdfMetadata(
        title = readMetaTag(handle, "Title"),
        author = readMetaTag(handle, "Author"),
        subject = readMetaTag(handle, "Subject"),
        keywords = readMetaTag(handle, "Keywords"),
        creator = readMetaTag(handle, "Creator"),
        producer = readMetaTag(handle, "Producer"),
    )

    actual suspend fun outline(): List<PdfOutlineEntry> = withContext(pdfiumDispatcher) {
        val result = mutableListOf<PdfOutlineEntry>()
        val visited = mutableSetOf<CPointer<cnames.structs.fpdf_bookmark_t__>>()
        fun walk(parent: CPointer<cnames.structs.fpdf_bookmark_t__>?, depth: Int) {
            var node = FPDFBookmark_GetFirstChild(handle, parent)
            while (node != null) {
                val current = node
                // A malformed bookmark tree may contain cycles.
                if (!visited.add(current)) break
                val title = memScoped {
                    val size = FPDFBookmark_GetTitle(current, null, 0u).toInt()
                    if (size <= 2) "" else {
                        val buffer = allocArray<ByteVar>(size)
                        FPDFBookmark_GetTitle(current, buffer, size.convert())
                        ByteArray(size - 2) { buffer[it] }.decodeUtf16LE()
                    }
                }
                val dest = FPDFBookmark_GetDest(handle, current)
                val page = if (dest == null) -1 else FPDFDest_GetDestPageIndex(handle, dest)
                result.add(PdfOutlineEntry(title, page, depth))
                walk(current, depth + 1)
                node = FPDFBookmark_GetNextSibling(handle, current)
            }
        }
        walk(null, 0)
        result
    }

    actual suspend fun pageBoxes(pageIndex: Int): PageBoxes = withContext(pdfiumDispatcher) {
        val page = FPDF_LoadPage(handle, pageIndex) ?: return@withContext PageBoxes(null, null)
        try {
            memScoped {
                val l = alloc<FloatVar>(); val b = alloc<FloatVar>()
                val r = alloc<FloatVar>(); val t = alloc<FloatVar>()
                val media = if (FPDFPage_GetMediaBox(page, l.ptr, b.ptr, r.ptr, t.ptr) != 0)
                    PdfBox(l.value, b.value, r.value, t.value) else null
                val crop = if (FPDFPage_GetCropBox(page, l.ptr, b.ptr, r.ptr, t.ptr) != 0)
                    PdfBox(l.value, b.value, r.value, t.value) else null
                // The bounding box follows inheritance from the page tree; the two above don't.
                val visible = alloc<FS_RECTF>()
                val shown = if (FPDF_GetPageBoundingBox(page, visible.ptr) != 0)
                    PdfBox(visible.left, visible.bottom, visible.right, visible.top) else null
                PageBoxes(media, crop, shown)
            }
        } finally { FPDF_ClosePage(page) }
    }

    actual suspend fun pageSize(pageIndex: Int): PageSize = withContext(pdfiumDispatcher) {
        val page = FPDF_LoadPage(handle, pageIndex) ?: return@withContext PageSize(0f, 0f)
        try {
            PageSize(
                widthPoints = FPDF_GetPageWidthF(page),
                heightPoints = FPDF_GetPageHeightF(page),
            )
        } finally {
            FPDF_ClosePage(page)
        }
    }

    actual suspend fun renderPage(
        pageIndex: Int,
        widthPx: Int,
        heightPx: Int,
        quality: RenderQuality,
    ): ImageBitmap = withContext(pdfiumDispatcher) {
        val info = ImageInfo.makeN32(widthPx, heightPx, ColorAlphaType.PREMUL)
        val rowBytes = widthPx * 4
        val bitmap = Bitmap().apply { allocPixels(info) }
        val pixmap = bitmap.peekPixels() ?: error("peekPixels returned null")
        val addr = interpretCPointer<ByteVar>(pixmap.addr)
            ?: error("Pixmap address is null")
        val page = FPDF_LoadPage(handle, pageIndex)
            ?: error("PDFium load page failed (err=${FPDF_GetLastError()})")
        try {
            val bmp = FPDFBitmap_CreateEx(widthPx, heightPx, FPDFBitmap_BGRA, addr, rowBytes)
                ?: error("FPDFBitmap_CreateEx returned null")
            FPDFBitmap_FillRect(bmp, 0, 0, widthPx, heightPx, 0xFFFFFFFFu.toULong())
            val flags = when (quality) {
                RenderQuality.PREVIEW -> 0
                RenderQuality.FULL -> FPDF_ANNOT
            }
            FPDF_RenderPageBitmap(bmp, page, 0, 0, widthPx, heightPx, 0, flags)
            // Form widget overlay (signatures, fillable fields). Only at FULL quality —
            // PREVIEW renders are thumbnails and don't need the extra pass.
            if (quality == RenderQuality.FULL && formHandle != null) {
                FORM_OnAfterLoadPage(page, formHandle)
                FPDF_FFLDraw(formHandle, bmp, page, 0, 0, widthPx, heightPx, 0, flags)
                FORM_OnBeforeClosePage(page, formHandle)
            }
            FPDFBitmap_Destroy(bmp)
        } finally {
            FPDF_ClosePage(page)
        }
        bitmap.asComposeImageBitmap()
    }

    actual suspend fun pageText(pageIndex: Int): String = withContext(pdfiumDispatcher) {
        val page = FPDF_LoadPage(handle, pageIndex) ?: return@withContext ""
        try {
            val textPage = FPDFText_LoadPage(page) ?: return@withContext ""
            try {
                val count = FPDFText_CountChars(textPage)
                if (count <= 0) return@withContext ""
                memScoped {
                    val buf = allocArray<UShortVar>(count + 1)
                    FPDFText_GetText(textPage, 0, count, buf)
                    val chars = CharArray(count)
                    for (i in 0 until count) chars[i] = buf[i].toInt().toChar()
                    chars.concatToString().trim('\u0000')
                }
            } finally {
                FPDFText_ClosePage(textPage)
            }
        } finally {
            FPDF_ClosePage(page)
        }
    }

    actual suspend fun pageTextLayout(pageIndex: Int): PageTextLayout = withContext(pdfiumDispatcher) {
        val page = FPDF_LoadPage(handle, pageIndex) ?: return@withContext PageTextLayout.Empty
        try {
            val size = PageSize(
                widthPoints = FPDF_GetPageWidthF(page),
                heightPoints = FPDF_GetPageHeightF(page),
            )
            val textPage = FPDFText_LoadPage(page) ?: return@withContext PageTextLayout(
                pageIndex, size, FloatArray(0), emptyArray(), IntArray(0), FloatArray(0),
            )
            try {
                // Rect level.
                val rectTotal = FPDFText_CountRects(textPage, 0, -1)
                val rectBoxes: FloatArray
                val rectTexts: Array<String>
                if (rectTotal <= 0) {
                    rectBoxes = FloatArray(0)
                    rectTexts = emptyArray()
                } else {
                    rectBoxes = FloatArray(rectTotal * 4)
                    rectTexts = Array(rectTotal) { "" }
                    memScoped {
                        val l = alloc<DoubleVar>()
                        val t = alloc<DoubleVar>()
                        val r = alloc<DoubleVar>()
                        val b = alloc<DoubleVar>()
                        for (i in 0 until rectTotal) {
                            FPDFText_GetRect(textPage, i, l.ptr, t.ptr, r.ptr, b.ptr)
                            rectBoxes[i * 4 + 0] = l.value.toFloat()
                            rectBoxes[i * 4 + 1] = b.value.toFloat()
                            rectBoxes[i * 4 + 2] = r.value.toFloat()
                            rectBoxes[i * 4 + 3] = t.value.toFloat()
                            val needed = FPDFText_GetBoundedText(
                                textPage, l.value, t.value, r.value, b.value, null, 0,
                            )
                            if (needed > 1) {
                                val buf = allocArray<UShortVar>(needed)
                                FPDFText_GetBoundedText(
                                    textPage, l.value, t.value, r.value, b.value, buf, needed,
                                )
                                val chars = CharArray(needed - 1)
                                for (j in 0 until needed - 1) chars[j] = buf[j].toInt().toChar()
                                rectTexts[i] = chars.concatToString().trim('\u0000')
                            }
                        }
                    }
                }
                // Char level.
                val charTotal = FPDFText_CountChars(textPage)
                val charCodepoints: IntArray
                val charBoxes: FloatArray
                if (charTotal <= 0) {
                    charCodepoints = IntArray(0)
                    charBoxes = FloatArray(0)
                } else {
                    charCodepoints = IntArray(charTotal)
                    charBoxes = FloatArray(charTotal * 4)
                    memScoped {
                        val l = alloc<DoubleVar>()
                        val r = alloc<DoubleVar>()
                        val b = alloc<DoubleVar>()
                        val t = alloc<DoubleVar>()
                        for (i in 0 until charTotal) {
                            charCodepoints[i] = FPDFText_GetUnicode(textPage, i).toInt()
                            FPDFText_GetCharBox(textPage, i, l.ptr, r.ptr, b.ptr, t.ptr)
                            charBoxes[i * 4 + 0] = l.value.toFloat()
                            charBoxes[i * 4 + 1] = b.value.toFloat()
                            charBoxes[i * 4 + 2] = r.value.toFloat()
                            charBoxes[i * 4 + 3] = t.value.toFloat()
                        }
                    }
                }
                PageTextLayout(pageIndex, size, rectBoxes, rectTexts, charCodepoints, charBoxes)
            } finally {
                FPDFText_ClosePage(textPage)
            }
        } finally {
            FPDF_ClosePage(page)
        }
    }

    actual suspend fun pageLinks(pageIndex: Int): PageLinks = withContext(pdfiumDispatcher) {
        val page = FPDF_LoadPage(handle, pageIndex) ?: return@withContext PageLinks.Empty
        try {
            val size = PageSize(
                widthPoints = FPDF_GetPageWidthF(page),
                heightPoints = FPDF_GetPageHeightF(page),
            )
            val annotationLinks = ArrayList<PdfLink>()
            val webLinks = ArrayList<PdfLink>()
            memScoped {
                // Link annotations.
                val pos = alloc<IntVar>()
                pos.value = 0
                val linkVar = alloc<CPointerVar<fpdf_link_t__>>()
                while (FPDFLink_Enumerate(page, pos.ptr, linkVar.ptr) != 0) {
                    val link = linkVar.value ?: continue
                    val rect = alloc<FS_RECTF>()
                    if (FPDFLink_GetAnnotRect(link, rect.ptr) == 0) continue
                    val action = FPDFLink_GetAction(link)
                    val type = if (action != null) FPDFAction_GetType(action).toInt() else PDFACTION_UNSUPPORTED
                    var uri: String? = null
                    var destPage = -1
                    if (type == PDFACTION_URI) {
                        // URI path is a NUL-terminated byte string (7-bit ASCII per PDF spec).
                        val len = FPDFAction_GetURIPath(handle, action, null, 0.convert()).toInt()
                        if (len > 1) {
                            val buf = allocArray<ByteVar>(len)
                            FPDFAction_GetURIPath(handle, action, buf, len.convert())
                            val bytes = ByteArray(len - 1)
                            for (i in bytes.indices) bytes[i] = buf[i]
                            uri = bytes.decodeToString().trimEnd('\u0000').ifEmpty { null }
                        }
                    } else {
                        var dest = FPDFLink_GetDest(handle, link)
                        if (dest == null && type == PDFACTION_GOTO && action != null) {
                            dest = FPDFAction_GetDest(handle, action)
                        }
                        if (dest != null) destPage = FPDFDest_GetDestPageIndex(handle, dest)
                    }
                    if (uri == null && destPage < 0) continue // nothing actionable
                    annotationLinks.add(
                        PdfLink(rect.left, rect.bottom, rect.right, rect.top, uri, destPage),
                    )
                }
                // Web links: URLs + e-mails (as mailto:) detected in the page text.
                val textPage = FPDFText_LoadPage(page)
                if (textPage != null) {
                    try {
                        val pageLink = FPDFLink_LoadWebLinks(textPage)
                        if (pageLink != null) {
                            try {
                                val l = alloc<DoubleVar>()
                                val t = alloc<DoubleVar>()
                                val r = alloc<DoubleVar>()
                                val b = alloc<DoubleVar>()
                                val count = FPDFLink_CountWebLinks(pageLink)
                                for (i in 0 until count) {
                                    val len = FPDFLink_GetURL(pageLink, i, null, 0)
                                    if (len <= 1) continue
                                    val buf = allocArray<UShortVar>(len)
                                    FPDFLink_GetURL(pageLink, i, buf, len)
                                    val chars = CharArray(len - 1)
                                    for (j in chars.indices) chars[j] = buf[j].toInt().toChar()
                                    val uri = chars.concatToString().trim('\u0000')
                                    if (uri.isEmpty()) continue
                                    // A URL wrapping across lines yields one rect per line.
                                    val rects = FPDFLink_CountRects(pageLink, i)
                                    for (ri in 0 until rects) {
                                        if (FPDFLink_GetRect(pageLink, i, ri, l.ptr, t.ptr, r.ptr, b.ptr) == 0) continue
                                        webLinks.add(
                                            PdfLink(
                                                left = l.value.toFloat(),
                                                bottom = b.value.toFloat(),
                                                right = r.value.toFloat(),
                                                top = t.value.toFloat(),
                                                uri = uri,
                                            ),
                                        )
                                    }
                                }
                            } finally {
                                FPDFLink_CloseWebLinks(pageLink)
                            }
                        }
                    } finally {
                        FPDFText_ClosePage(textPage)
                    }
                }
            }
            buildPageLinks(pageIndex, size, annotationLinks, webLinks)
        } finally {
            FPDF_ClosePage(page)
        }
    }

    actual fun close() {
        // Form-fill env must be torn down BEFORE the document — PDFium dereferences the
        // document inside FPDFDOC_ExitFormFillEnvironment.
        if (formHandle != null) FPDFDOC_ExitFormFillEnvironment(formHandle)
        if (formInfoPtr != null) nativeHeap.free(formInfoPtr.rawValue)
        FPDF_CloseDocument(handle)
        pinnedBuffer.unpin()
    }
}

@OptIn(ExperimentalForeignApi::class)
private fun readMetaTag(doc: CPointer<fpdf_document_t__>, tag: String): String? = memScoped {
    val size = FPDF_GetMetaText(doc, tag, null, 0u)
    if (size <= 2u) return@memScoped null
    val buf = allocArray<ByteVar>(size.toInt())
    FPDF_GetMetaText(doc, tag, buf, size)
    val bytes = ByteArray(size.toInt() - 2)
    for (i in bytes.indices) bytes[i] = buf[i]
    bytes.decodeUtf16LE().ifEmpty { null }
}

private fun ByteArray.decodeUtf16LE(): String {
    val sb = StringBuilder()
    var i = 0
    while (i + 1 < size) {
        val lo = this[i].toInt() and 0xFF
        val hi = this[i + 1].toInt() and 0xFF
        sb.append(((hi shl 8) or lo).toChar())
        i += 2
    }
    return sb.toString()
}

@OptIn(ExperimentalForeignApi::class)
internal actual suspend fun openPdfDocument(bytes: ByteArray, password: String?): PdfDocument =
    withContext(pdfiumDispatcher) {
        PdfiumInit.ensure()
        val pinned = bytes.pin()
        val handle = FPDF_LoadMemDocument64(pinned.addressOf(0), bytes.size.convert(), password)
        if (handle == null) {
            val err = FPDF_GetLastError()
            pinned.unpin()
            error("PDFium refused to open document (err=$err)")
        }
        // Form-fill env: minimal callbacks (version=2, all null) is enough for static widget
        // rendering. The struct lives in nativeHeap because PDFium retains a borrowed pointer
        // to it for the form handle's lifetime.
        val formInfo = nativeHeap.alloc<FPDF_FORMFILLINFO>().apply { version = 2 }
        val formHandle = FPDFDOC_InitFormFillEnvironment(handle, formInfo.ptr)
        if (formHandle == null) nativeHeap.free(formInfo.rawPtr)
        PdfDocument(handle, pinned, formHandle, if (formHandle != null) formInfo.ptr else null)
    }
