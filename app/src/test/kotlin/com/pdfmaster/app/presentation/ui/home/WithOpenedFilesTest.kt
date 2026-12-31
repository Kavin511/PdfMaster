package com.pdfmaster.app.presentation.ui.home

import com.pdfmaster.app.domain.model.PdfDocument
import org.junit.Assert.assertEquals
import org.junit.Test

class WithOpenedFilesTest {

    private fun doc(uri: String) = PdfDocument(uri = uri, name = uri, size = 1)

    @Test
    fun openedFilesAppearWhenNothingWasScanned() {
        val result = withOpenedFiles(emptyList(), listOf(doc("content://a"), doc("file:///b")))
        assertEquals(listOf("content://a", "file:///b"), result.map { it.uri })
    }

    @Test
    fun fileKnownToBothListsAppearsOnce() {
        val result = withOpenedFiles(listOf(doc("file:///scan")), listOf(doc("file:///scan"), doc("content://a")))
        assertEquals(listOf("file:///scan", "content://a"), result.map { it.uri })
    }

    @Test
    fun repeatedOpenedEntriesAreDeduplicated() {
        val result = withOpenedFiles(emptyList(), listOf(doc("content://a"), doc("content://a")))
        assertEquals(1, result.size)
    }
}
