package dev.nucleusframework.pdfium

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking

class OutlineAndBoxesTest {
    @Test fun outlineIsFlattenedDepthFirst() = runBlocking {
        val doc = openPdfDocument(fixture(), null)
        try { assertEquals(listOf(PdfOutlineEntry("Part", 0, 0), PdfOutlineEntry("Chapter", 1, 1)), doc.outline()) }
        finally { doc.close() }
    }
    @Test fun pageBoxesReadMediaAndCrop() = runBlocking {
        val doc = openPdfDocument(fixture(), null)
        try {
            val media = PdfBox(0f, 0f, 612f, 792f)
            val crop = PdfBox(25f, 30f, 587f, 762f)
            assertEquals(PageBoxes(media, null, media), doc.pageBoxes(0))
            assertEquals(PageBoxes(media, crop, crop), doc.pageBoxes(1))
        } finally { doc.close() }
    }
    // Scanners and imposition tools often put the boxes on the page tree, not on each page.
    @Test fun boxesInheritedFromThePageTreeAreVisible() = runBlocking {
        val doc = openPdfDocument(inheritedBoxesFixture(), null)
        try { assertEquals(PageBoxes(null, null, PdfBox(25f, 30f, 587f, 762f)), doc.pageBoxes(0)) }
        finally { doc.close() }
    }
    @Test fun aDocumentWithoutOutlineHasNone() = runBlocking {
        val doc = openPdfDocument(emptyOutlineFixture(), null)
        try { assertEquals(emptyList(), doc.outline()) } finally { doc.close() }
    }
    @Test fun pageBoxesOutOfRangeIsNull() = runBlocking {
        val state = PdfReaderState()
        try { state.open(fixture()); assertNull(state.pageBoxes(5)) } finally { state.dispose() }
    }
}

private fun fixture(): ByteArray = java.util.Base64.getDecoder().decode(
    "JVBERi0xLjMKJeLjz9MKMSAwIG9iago8PAovUHJvZHVjZXIgKHB5cGRmKQo+PgplbmRvYmoKMiAwIG9iago8PAovVHlwZSAvUGFn" +
    "ZXMKL0NvdW50IDIKL0tpZHMgWyA0IDAgUiA1IDAgUiBdCj4+CmVuZG9iagozIDAgb2JqCjw8Ci9UeXBlIC9DYXRhbG9nCi9QYWdl" +
    "cyAyIDAgUgovT3V0bGluZXMgOCAwIFIKPj4KZW5kb2JqCjQgMCBvYmoKPDwKL1R5cGUgL1BhZ2UKL1Jlc291cmNlcyA8PAo+Pgov" +
    "TWVkaWFCb3ggWyAwLjAgMC4wIDYxMiA3OTIgXQovUGFyZW50IDIgMCBSCj4+CmVuZG9iago1IDAgb2JqCjw8Ci9UeXBlIC9QYWdl" +
    "Ci9SZXNvdXJjZXMgPDwKPj4KL01lZGlhQm94IFsgMC4wIDAuMCA2MTIgNzkyIF0KL1BhcmVudCAyIDAgUgovQ3JvcEJveCBbIDI1" +
    "IDMwIDU4NyA3NjIgXQo+PgplbmRvYmoKNiAwIG9iago8PAovRCBbIDQgMCBSIC9GaXQgXQovUyAvR29Ubwo+PgplbmRvYmoKNyAw" +
    "IG9iago8PAovQSA2IDAgUgovVGl0bGUgKFBhcnQpCi9QYXJlbnQgOCAwIFIKL0NvdW50IDEKL0ZpcnN0IDEwIDAgUgovTGFzdCAx" +
    "MCAwIFIKPj4KZW5kb2JqCjggMCBvYmoKPDwKL0ZpcnN0IDcgMCBSCi9Db3VudCAyCi9MYXN0IDcgMCBSCj4+CmVuZG9iago5IDAg" +
    "b2JqCjw8Ci9EIFsgNSAwIFIgL0ZpdCBdCi9TIC9Hb1RvCj4+CmVuZG9iagoxMCAwIG9iago8PAovQSA5IDAgUgovVGl0bGUgKENo" +
    "YXB0ZXIpCi9QYXJlbnQgNyAwIFIKL0NvdW50IDAKPj4KZW5kb2JqCnhyZWYKMCAxMQowMDAwMDAwMDAwIDY1NTM1IGYgCjAwMDAw" +
    "MDAwMTUgMDAwMDAgbiAKMDAwMDAwMDA1NCAwMDAwMCBuIAowMDAwMDAwMTE5IDAwMDAwIG4gCjAwMDAwMDAxODQgMDAwMDAgbiAK" +
    "MDAwMDAwMDI3OCAwMDAwMCBuIAowMDAwMDAwMzk5IDAwMDAwIG4gCjAwMDAwMDA0NDcgMDAwMDAgbiAKMDAwMDAwMDU0MSAwMDAw" +
    "MCBuIAowMDAwMDAwNTk2IDAwMDAwIG4gCjAwMDAwMDA2NDQgMDAwMDAgbiAKdHJhaWxlcgo8PAovU2l6ZSAxMQovUm9vdCAzIDAg" +
    "UgovSW5mbyAxIDAgUgo+PgpzdGFydHhyZWYKNzE1CiUlRU9GCg=="
)

private fun emptyOutlineFixture(): ByteArray = java.util.Base64.getDecoder().decode("JVBERi0xLjMKJeLjz9MKMSAwIG9iago8PAovUHJvZHVjZXIgKHB5cGRmKQo+PgplbmRvYmoKMiAwIG9iago8PAovVHlwZSAvUGFnZXMKL0NvdW50IDEKL0tpZHMgWyA0IDAgUiBdCj4+CmVuZG9iagozIDAgb2JqCjw8Ci9UeXBlIC9DYXRhbG9nCi9QYWdlcyAyIDAgUgo+PgplbmRvYmoKNCAwIG9iago8PAovVHlwZSAvUGFnZQovUmVzb3VyY2VzIDw8Cj4+Ci9NZWRpYUJveCBbIDAuMCAwLjAgNjEyIDc5MiBdCi9QYXJlbnQgMiAwIFIKPj4KZW5kb2JqCnhyZWYKMCA1CjAwMDAwMDAwMDAgNjU1MzUgZiAKMDAwMDAwMDAxNSAwMDAwMCBuIAowMDAwMDAwMDU0IDAwMDAwIG4gCjAwMDAwMDAxMTMgMDAwMDAgbiAKMDAwMDAwMDE2MiAwMDAwMCBuIAp0cmFpbGVyCjw8Ci9TaXplIDUKL1Jvb3QgMyAwIFIKL0luZm8gMSAwIFIKPj4Kc3RhcnR4cmVmCjI1NgolJUVPRgo=")

/** One page whose MediaBox and CropBox both come from its parent /Pages node. */
private fun inheritedBoxesFixture(): ByteArray {
    val objects = listOf(
        "<< /Type /Catalog /Pages 2 0 R >>",
        "<< /Type /Pages /Kids [3 0 R] /Count 1 /MediaBox [0 0 612 792] /CropBox [25 30 587 762] >>",
        "<< /Type /Page /Parent 2 0 R /Resources << >> >>",
    )
    val pdf = StringBuilder("%PDF-1.4\n")
    val offsets = objects.mapIndexed { index, body ->
        pdf.length.also { pdf.append("${index + 1} 0 obj\n$body\nendobj\n") }
    }
    val xref = pdf.length
    pdf.append("xref\n0 ${objects.size + 1}\n0000000000 65535 f \n")
    offsets.forEach { pdf.append(it.toString().padStart(10, '0')).append(" 00000 n \n") }
    pdf.append("trailer\n<< /Size ${objects.size + 1} /Root 1 0 R >>\nstartxref\n$xref\n%%EOF\n")
    return pdf.toString().encodeToByteArray()
}
