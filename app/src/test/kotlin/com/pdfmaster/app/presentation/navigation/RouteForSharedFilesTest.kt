package com.pdfmaster.app.presentation.navigation

import org.junit.Assert.assertEquals
import org.junit.Test

class RouteForSharedFilesTest {

    @Test
    fun onePdfOpensTheViewer() {
        assertEquals(
            SharedFilesRoute(Screen.Viewer(uri = "content://a"), 0),
            routeForSharedFiles(listOf("content://a" to "application/pdf"))
        )
    }

    @Test
    fun oneImageOpensImagesToPdf() {
        assertEquals(
            SharedFilesRoute(Screen.ConvertShared(listOf("content://p")), 0),
            routeForSharedFiles(listOf("content://p" to "image/png"))
        )
    }

    @Test
    fun severalImagesOpenImagesToPdfWithAllOfThem() {
        val route = routeForSharedFiles(listOf("content://p" to "image/jpeg", "content://q" to "image/png"))
        assertEquals(SharedFilesRoute(Screen.ConvertShared(listOf("content://p", "content://q")), 0), route)
    }

    @Test
    fun severalPdfsOpenMerge() {
        val route = routeForSharedFiles(listOf("content://a" to "application/pdf", "content://b" to "application/pdf"))
        assertEquals(SharedFilesRoute(Screen.MergeShared(listOf("content://a", "content://b")), 0), route)
    }

    @Test
    fun mixedSharesCountWhatWasLeftOut() {
        val pdfAndImages = routeForSharedFiles(
            listOf("content://a" to "application/pdf", "content://p" to "image/png", "content://q" to "image/png")
        )
        assertEquals(SharedFilesRoute(Screen.ConvertShared(listOf("content://p", "content://q")), 1), pdfAndImages)

        val pdfsAndVideo = routeForSharedFiles(
            listOf("content://a" to "application/pdf", "content://b" to "application/pdf", "content://v" to "video/mp4")
        )
        assertEquals(SharedFilesRoute(Screen.MergeShared(listOf("content://a", "content://b")), 1), pdfsAndVideo)
    }

    @Test
    fun somethingElseIsUnsupported() {
        assertEquals(SharedFilesRoute(null, 1), routeForSharedFiles(listOf("content://z" to "text/plain")))
        assertEquals(SharedFilesRoute(null, 2), routeForSharedFiles(listOf("content://z" to null, "content://y" to "video/mp4")))
    }
}
