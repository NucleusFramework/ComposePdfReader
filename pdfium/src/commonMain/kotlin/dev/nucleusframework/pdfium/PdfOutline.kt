package dev.nucleusframework.pdfium

data class PdfOutlineEntry(val title: String, val pageIndex: Int, val depth: Int)
data class PdfBox(val left: Float, val bottom: Float, val right: Float, val top: Float)
/**
 * A page's boxes in PDF points. [mediaBox] and [cropBox] are the ones the page itself declares
 * (null when it declares none); [visibleBox] is what pdfium renders: the crop box, inherited
 * from the page tree when the page has none of its own, clipped to the media box.
 */
data class PageBoxes(val mediaBox: PdfBox?, val cropBox: PdfBox?, val visibleBox: PdfBox? = null)
