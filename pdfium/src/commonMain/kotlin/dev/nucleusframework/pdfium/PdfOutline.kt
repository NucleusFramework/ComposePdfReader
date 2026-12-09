package dev.nucleusframework.pdfium

data class PdfOutlineEntry(val title: String, val pageIndex: Int, val depth: Int)
data class PdfBox(val left: Float, val bottom: Float, val right: Float, val top: Float)
data class PageBoxes(val mediaBox: PdfBox?, val cropBox: PdfBox?)
