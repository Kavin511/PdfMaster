package com.pdfmaster.app.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PagesToRenderTest {

    @Test
    fun rendersVisiblePagesPlusPrefetchOnly() {
        assertEquals(148..152, pagesToRender(150, 150, 300, 2))
        assertEquals(10..21, pagesToRender(12, 19, 300, 2))
    }

    @Test
    fun staysInsideTheDocument() {
        assertEquals(0..3, pagesToRender(0, 1, 300, 2))
        assertEquals(297..299, pagesToRender(299, 299, 300, 2))
        assertEquals(0..2, pagesToRender(0, 5, 3, 2))
    }

    @Test
    fun emptyDocumentRendersNothing() {
        assertTrue(pagesToRender(0, 0, 0, 2).isEmpty())
    }
}
