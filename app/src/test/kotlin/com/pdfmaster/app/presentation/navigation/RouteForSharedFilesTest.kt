package com.pdfmaster.app.presentation.navigation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RouteForSharedFilesTest {

    @Test
    fun onePdfOpensTheViewer() {
        assertEquals(Screen.Viewer(uri = "content://a"), routeForSharedFiles(listOf("content://a" to "application/pdf")))
    }

    @Test
    fun oneImageOpensImagesToPdf() {
        assertEquals(Screen.ConvertShared(listOf("content://p")), routeForSharedFiles(listOf("content://p" to "image/png")))
    }

    @Test
    fun severalImagesOpenImagesToPdfWithAllOfThem() {
        val route = routeForSharedFiles(listOf("content://p" to "image/jpeg", "content://q" to "image/png"))
        assertEquals(Screen.ConvertShared(listOf("content://p", "content://q")), route)
    }

    @Test
    fun severalPdfsOpenMerge() {
        val route = routeForSharedFiles(listOf("content://a" to "application/pdf", "content://b" to "application/pdf"))
        assertEquals(Screen.MergeShared(listOf("content://a", "content://b")), route)
    }

    @Test
    fun somethingElseIsUnsupported() {
        assertNull(routeForSharedFiles(listOf("content://z" to "text/plain")))
        assertNull(routeForSharedFiles(listOf("content://z" to null)))
    }
}
