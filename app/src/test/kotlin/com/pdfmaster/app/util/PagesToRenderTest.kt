package com.pdfmaster.app.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PagesToRenderTest {

    @Test
    fun visiblePagesComeFirstThenAheadThenBehind() {
        assertEquals(listOf(150, 151, 152, 149, 148), pagesToRender(150, 150, 300, 2))
        assertEquals(listOf(12, 13, 14, 15, 11, 10), pagesToRender(12, 13, 300, 2))
    }

    @Test
    fun staysInsideTheDocument() {
        assertEquals(listOf(0, 1, 2, 3), pagesToRender(0, 1, 300, 2))
        assertEquals(listOf(299, 298, 297), pagesToRender(299, 299, 300, 2))
        assertEquals(listOf(0, 1, 2), pagesToRender(0, 5, 3, 2))
    }

    @Test
    fun emptyDocumentRendersNothing() {
        assertTrue(pagesToRender(0, 0, 0, 2).isEmpty())
    }
}
