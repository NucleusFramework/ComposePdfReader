package dev.nucleusframework.pdfium

import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

class OpenPdfDocumentTest {
    @Test
    fun aPathOpensTheSameDocumentAsItsBytes() = runBlocking {
        val path = java.nio.file.Files.createTempFile("pdfium", ".pdf")
        java.nio.file.Files.write(path, minimalPdf())
        val fromBytes = openPdfDocument(minimalPdf(), null)
        val fromPath = openPdfDocument(path.toString(), null)
        try {
            kotlin.test.assertEquals(fromBytes.pageCount, fromPath.pageCount)
            kotlin.test.assertEquals(fromBytes.pageSize(0), fromPath.pageSize(0))
            kotlin.test.assertEquals(fromBytes.pageText(0), fromPath.pageText(0))
        } finally {
            fromBytes.close()
            fromPath.close()
            java.nio.file.Files.delete(path)
        }
    }

    @Test
    fun aPathWithBengaliCharactersAndSpacesOpens() = runBlocking {
        val dir = java.nio.file.Files.createTempDirectory("pdfium")
        val path = dir.resolve("বই ও নোট.pdf")
        java.nio.file.Files.write(path, minimalPdf())
        val doc = openPdfDocument(path.toString(), null)
        try { kotlin.test.assertEquals(1, doc.pageCount) } finally {
            doc.close()
            java.nio.file.Files.delete(path)
            java.nio.file.Files.delete(dir)
        }
    }

    @Test
    fun aMissingFileFailsAsIllegalStateException() = runBlocking {
        assertFailsWith<IllegalStateException> { openPdfDocument("/no/such.pdf", null) }
        Unit
    }

    @Test
    fun stateOpenFromAMissingPathReportsAnError() = runBlocking {
        val state = PdfReaderState()
        state.open("/no/such.pdf")
        kotlin.test.assertTrue(state.error is PdfError.NativeFailure)
        kotlin.test.assertEquals(0, state.pageCount)
    }

    @Test
    fun reopeningClosesThePreviousFile() = runBlocking {
        val path = java.nio.file.Files.createTempFile("pdfium", ".pdf")
        java.nio.file.Files.write(path, minimalPdf())
        val descriptors = java.nio.file.Paths.get("/proc/self/fd")
        fun descriptorCount(): Long? = if (java.nio.file.Files.isDirectory(descriptors)) {
            java.nio.file.Files.list(descriptors).use { it.count() }
        } else null
        val before = descriptorCount()
        val state = PdfReaderState()
        try {
            repeat(200) { state.open(path.toString()) }
            kotlin.test.assertEquals(1, state.pageCount)
        } finally { state.dispose() }
        val after = descriptorCount()
        if (before != null && after != null) kotlin.test.assertTrue(after <= before + 5)
        java.nio.file.Files.delete(path)
    }

    // Readers keep a document open while the user works with their files; on Windows the
    // file must still be renamable and deletable, as it is on POSIX systems.
    @Test
    fun anOpenFileCanBeRenamedAndDeleted() = runBlocking {
        val dir = java.nio.file.Files.createTempDirectory("pdfium")
        val path = dir.resolve("book.pdf")
        java.nio.file.Files.write(path, minimalPdf())
        val doc = openPdfDocument(path.toString(), null)
        try {
            val renamed = java.nio.file.Files.move(path, dir.resolve("renamed.pdf"))
            java.nio.file.Files.delete(renamed)
            kotlin.test.assertEquals(1, doc.pageCount)
        } finally {
            doc.close()
            java.nio.file.Files.delete(dir)
        }
    }

    // The native open can't be interrupted; a caller cancelled meanwhile must not leave the
    // finished document, and its open file, behind.
    @Test
    fun cancellingAnOpenClosesTheFile() = runBlocking {
        val descriptors = java.nio.file.Paths.get("/proc/self/fd")
        if (!java.nio.file.Files.isDirectory(descriptors)) return@runBlocking
        val path = slowToOpenPdf()
        fun openOnIt(): Long = java.nio.file.Files.list(descriptors).use { list ->
            list.filter { runCatching { java.nio.file.Files.readSymbolicLink(it) == path }.getOrDefault(false) }.count()
        }
        try {
            repeat(5) {
                val job = launch(kotlinx.coroutines.Dispatchers.Default) { openPdfDocument(path.toString(), null) }
                while (openOnIt() == 0L && job.isActive) Thread.onSpinWait()
                job.cancelAndJoin()
                kotlin.test.assertEquals(0L, openOnIt(), "the file is still open after a cancelled open")
            }
        } finally { java.nio.file.Files.delete(path) }
    }

    @Test
    fun aWrongPasswordFailsAndTheRightOneOpens() = runBlocking {
        val path = java.nio.file.Files.createTempFile("encrypted", ".pdf")
        java.nio.file.Files.write(path, encryptedPdf())
        try {
            assertFailsWith<IllegalStateException> { openPdfDocument(path.toString(), "nope") }
            val doc = openPdfDocument(path.toString(), "user")
            try { kotlin.test.assertEquals(1, doc.pageCount) } finally { doc.close() }
        } finally { java.nio.file.Files.delete(path) }
    }

    /**
     * Regression: bytes PDFium refuses must surface as an exception, not kill the
     * process. The open-failure branch used to free the native buffer that the
     * enclosing `catch` frees as well, so a non-PDF body double-freed it and the
     * host aborted — SIGABRT on the JVM, "Scudo ERROR: invalid chunk state when
     * deallocating" on Android. Reaching the assertion at all IS the test.
     */
    @Test
    fun refusedBytesThrowInsteadOfAbortingTheProcess() = runBlocking {
        assertFailsWith<IllegalStateException> {
            openPdfDocument("definitely not a pdf".encodeToByteArray(), null)
        }
        Unit
    }

    @Test
    fun aValidDocumentStillOpens() = runBlocking {
        val doc = openPdfDocument(minimalPdf(), null)
        try {
            kotlin.test.assertEquals(1, doc.pageCount)
        } finally {
            doc.close()
        }
    }
}

/** A minimal, valid one-page PDF (built-in /Helvetica, no embedded font program). */
private fun minimalPdf(): ByteArray = java.util.Base64.getDecoder().decode(
    "JVBERi0xLjQKMSAwIG9iago8PCAvVHlwZSAvQ2F0YWxvZyAvUGFnZXMgMiAwIFIgPj4KZW5kb2Jq" +
        "CjIgMCBvYmoKPDwgL1R5cGUgL1BhZ2VzIC9LaWRzIFszIDAgUl0gL0NvdW50IDEgPj4KZW5kb2Jq" +
        "CjMgMCBvYmoKPDwgL1R5cGUgL1BhZ2UgL1BhcmVudCAyIDAgUiAvTWVkaWFCb3ggWzAgMCA2MTIg" +
        "NzkyXSAvQ29udGVudHMgNCAwIFIgL1Jlc291cmNlcyA8PCAvRm9udCA8PCAvRjEgNSAwIFIgPj4g" +
        "Pj4gPj4KZW5kb2JqCjQgMCBvYmoKPDwgL0xlbmd0aCAzMzEgPj4Kc3RyZWFtCkJUIC9GMSAyNCBU" +
        "ZiA3MiA3MDAgVGQgMjggVEwgKFRoZSBxdWljayBicm93biBmb3gganVtcHMgb3ZlciB0aGUgbGF6" +
        "eSBkb2cuKSBUaiBUKiAoSW52b2ljZSAjMjAyNi0wNzE0ICBBbW91bnQgZHVlOiAkMSwyMzQuNTYp" +
        "IFRqIFQqIChUaGlzIGlzIGEgdGV4dC1vbmx5IFBERiB0byBleGVyY2lzZSBwZGZpdW0gYXN5bmMg" +
        "Z2x5cGggcGFpbnQuKSBUaiBUKiAoTGluZSBmb3VyIHdpdGggbW9yZSB3b3JkcyB0byBmaWxsIHRo" +
        "ZSBwYWdlIGJvZHkgYXJlYSBuaWNlbHkuKSBUaiBUKiAoQ29udGFjdDogY2xhdWRlQG1pa2VwZW56" +
        "LmRldiAgIFJlZjogUFJFVklFVy1SRVBSTykgVGogVCogRVQKZW5kc3RyZWFtCmVuZG9iago1IDAg" +
        "b2JqCjw8IC9UeXBlIC9Gb250IC9TdWJ0eXBlIC9UeXBlMSAvQmFzZUZvbnQgL0hlbHZldGljYSA+" +
        "PgplbmRvYmoKeHJlZgowIDYKMDAwMDAwMDAwMCA2NTUzNSBmIAowMDAwMDAwMDA5IDAwMDAwIG4g" +
        "CjAwMDAwMDAwNTggMDAwMDAgbiAKMDAwMDAwMDExNSAwMDAwMCBuIAowMDAwMDAwMjQxIDAwMDAw" +
        "IG4gCjAwMDAwMDA2MjMgMDAwMDAgbiAKdHJhaWxlcgo8PCAvU2l6ZSA2IC9Sb290IDEgMCBSID4+" +
        "CnN0YXJ0eHJlZgo2OTMKJSVFT0Y="
)

private fun encryptedPdf(): ByteArray = java.util.Base64.getDecoder().decode(
    "JVBERi0xLjMKJeLjz9MKMSAwIG9iago8PAovUHJvZHVjZXIgPDE2Njc3NDBiMWI+Cj4+CmVuZG9iagoyIDAgb2JqCjw8Ci9UeXBl" +
    "IC9QYWdlcwovQ291bnQgMQovS2lkcyBbIDQgMCBSIF0KPj4KZW5kb2JqCjMgMCBvYmoKPDwKL1R5cGUgL0NhdGFsb2cKL1BhZ2Vz" +
    "IDIgMCBSCj4+CmVuZG9iago0IDAgb2JqCjw8Ci9UeXBlIC9QYWdlCi9SZXNvdXJjZXMgPDwKPj4KL01lZGlhQm94IFsgMC4wIDAu" +
    "MCA2MTIgNzkyIF0KL1BhcmVudCAyIDAgUgo+PgplbmRvYmoKNSAwIG9iago8PAovViAyCi9SIDMKL0xlbmd0aCAxMjgKL1AgNDI5" +
    "NDk2NzI5MgovRmlsdGVyIC9TdGFuZGFyZAovTyA8MGJhMzgzNWY4OGY5MDM4OGU3NGU1NDU4NDEyNWNlMTQyYmUwZGUyNGM2YjBk" +
    "Mzc3NDZlMDc1Yjg5MTc1NjY3MT4KL1UgPGM1MWJlMDdjMzcxZjc2MzUxNDA3OWMyNThkMTI3MTRhMjhiZjRlNWU0ZTc1OGE0MTY0" +
    "MDA0ZTU2ZmZmYTAxMDg+Cj4+CmVuZG9iagp4cmVmCjAgNgowMDAwMDAwMDAwIDY1NTM1IGYgCjAwMDAwMDAwMTUgMDAwMDAgbiAK" +
    "MDAwMDAwMDA1OSAwMDAwMCBuIAowMDAwMDAwMTE4IDAwMDAwIG4gCjAwMDAwMDAxNjcgMDAwMDAgbiAKMDAwMDAwMDI2MSAwMDAw" +
    "MCBuIAp0cmFpbGVyCjw8Ci9TaXplIDYKL1Jvb3QgMyAwIFIKL0luZm8gMSAwIFIKL0lEIFsgPDM3ZWYzZGMzZWZiNjhmZjYzZDE1" +
    "NmViNDkxNDBhNDU3PiA8MzdlZjNkYzNlZmI2OGZmNjNkMTU2ZWI0OTE0MGE0NTc+IF0KL0VuY3J5cHQgNSAwIFIKPj4Kc3RhcnR4" +
    "cmVmCjQ3NgolJUVPRgo="
)

/**
 * A one-page PDF followed by 96 MB of zeros and no cross-reference table, so pdfium has to
 * scan the whole file to rebuild it: an open slow enough to cancel while it runs.
 */
private fun slowToOpenPdf(): java.nio.file.Path {
    val path = java.nio.file.Files.createTempFile("slow", ".pdf")
    val head = "%PDF-1.4\n1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n" +
        "2 0 obj\n<< /Type /Pages /Kids [3 0 R] /Count 1 >>\nendobj\n" +
        "3 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] >>\nendobj\n"
    val tail = "\ntrailer\n<< /Root 1 0 R >>\n%%EOF\n"
    java.io.RandomAccessFile(path.toFile(), "rw").use { file ->
        file.write(head.encodeToByteArray())
        file.seek(96L * 1024 * 1024)
        file.write(tail.encodeToByteArray())
    }
    return path
}
