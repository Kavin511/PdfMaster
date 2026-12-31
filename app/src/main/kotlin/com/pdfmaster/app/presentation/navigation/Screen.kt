package com.pdfmaster.app.presentation.navigation

import kotlinx.serialization.Serializable

sealed interface Screen {

    @Serializable
    data object Onboarding : Screen

    @Serializable
    data object Home : Screen

    @Serializable
    data class Viewer(
        val uri: String,
        val title: String? = null
    ) : Screen

    @Serializable
    data class Editor(
        val uri: String,
        val title: String? = null
    ) : Screen

    @Serializable
    data object Scanner : Screen

    @Serializable
    data class PageManager(
        val uri: String
    ) : Screen

    // Tools
    @Serializable
    data object Merge : Screen

    @Serializable
    data object Split : Screen

    @Serializable
    data class SplitDocument(
        val uri: String
    ) : Screen

    @Serializable
    data object Compress : Screen

    @Serializable
    data object Convert : Screen

    @Serializable
    data class ConvertShared(
        val uris: List<String>
    ) : Screen

    @Serializable
    data class MergeShared(
        val uris: List<String>
    ) : Screen

    // Annotation
    @Serializable
    data class Annotate(
        val uri: String
    ) : Screen

    // Signature
    @Serializable
    data object SignatureManager : Screen

    @Serializable
    data class AddSignature(
        val uri: String
    ) : Screen

    // Security
    @Serializable
    data class ProtectPdf(
        val uri: String
    ) : Screen

    @Serializable
    data class UnlockPdf(
        val uri: String
    ) : Screen

    // Form Filling
    @Serializable
    data class FillForm(
        val uri: String
    ) : Screen

    // Settings & Others
    @Serializable
    data object Settings : Screen

    @Serializable
    data object Premium : Screen

    /** One-time paywall shown right after onboarding on first launch. */
    @Serializable
    data object OnboardingPaywall : Screen
}

data class SharedFilesRoute(val screen: Screen?, val leftOut: Int)

/** Where files shared to the app should open ([SharedFilesRoute.screen] is null when none is a PDF or an image). */
fun routeForSharedFiles(files: List<Pair<String, String?>>): SharedFilesRoute {
    val images = files.filter { it.second?.startsWith("image/") == true }.map { it.first }
    val pdfs = files.filter { it.second == "application/pdf" }.map { it.first }
    val screen = when {
        pdfs.size == 1 && images.isEmpty() -> Screen.Viewer(uri = pdfs.single())
        pdfs.size > 1 -> Screen.MergeShared(uris = pdfs)
        images.isNotEmpty() -> Screen.ConvertShared(uris = images)
        else -> null
    }
    val used = when (screen) {
        is Screen.Viewer -> 1
        is Screen.MergeShared -> pdfs.size
        is Screen.ConvertShared -> images.size
        else -> 0
    }
    return SharedFilesRoute(screen, files.size - used)
}
