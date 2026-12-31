package com.pdfmaster.app

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.navigation.compose.rememberNavController
import com.pdfmaster.app.data.local.preferences.UserPreferences
import com.pdfmaster.app.domain.repository.ThemeMode
import com.pdfmaster.app.presentation.navigation.NavGraph
import com.pdfmaster.app.presentation.navigation.Screen
import com.pdfmaster.app.presentation.navigation.routeForSharedFiles
import com.pdfmaster.app.presentation.theme.PdfMasterTheme
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.first
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject
    lateinit var userPreferences: UserPreferences

    private var pendingRoute by mutableStateOf<Screen?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        // Handle intent if app was launched with a PDF
        if (savedInstanceState == null) handleIntent(intent)

        setContent {
            // Collect theme settings from preferences
            val themeMode by userPreferences.getThemeMode().collectAsState(initial = ThemeMode.SYSTEM)
            val dynamicColorEnabled by userPreferences.getDynamicColorEnabled().collectAsState(initial = false)

            // Determine if dark theme based on user preference
            val darkTheme = when (themeMode) {
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
            }

            PdfMasterTheme(
                darkTheme = darkTheme,
                dynamicColor = dynamicColorEnabled
            ) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    val navController = rememberNavController()

                    val startDestination by produceState<Screen?>(initialValue = null) {
                        value = if (userPreferences.isFirstLaunch().first()) Screen.Onboarding else Screen.Home
                    }

                    startDestination?.let { start ->
                        // Navigate to viewer if launched with PDF
                        LaunchedEffect(pendingRoute) {
                            pendingRoute?.let { route ->
                                navController.navigate(route)
                                pendingRoute = null
                            }
                        }

                        NavGraph(
                            navController = navController,
                            startDestination = start
                        )
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        when (intent?.action) {
            Intent.ACTION_VIEW -> {
                intent.data?.let { uri ->
                    pendingRoute = Screen.Viewer(uri = uri.toString(), title = getFileNameFromUri(uri))
                }
            }
            Intent.ACTION_SEND -> {
                intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)?.let { uri ->
                    openSharedFiles(listOf(uri), intent.type)
                }
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)?.takeIf { it.isNotEmpty() }?.let { uris ->
                    openSharedFiles(uris, intent.type)
                }
            }
        }
    }

    private fun openSharedFiles(uris: List<Uri>, intentType: String?) {
        val files = uris.map { uri ->
            val providerType = runCatching { contentResolver.getType(uri) }.getOrNull()
            val type = providerType?.takeUnless { it == "application/octet-stream" } ?: intentType
            uri.toString() to type
        }
        val route = routeForSharedFiles(files)
        val message = when {
            route.screen == null && route.leftOut == 1 ->
                "PDF Master opens PDFs and turns images into a PDF. This file is neither, so it can't be opened here."
            route.screen == null ->
                "PDF Master opens PDFs and turns images into a PDF. None of these ${route.leftOut} files is either, so they can't be opened here."
            route.leftOut == 1 -> "1 shared file was left out because it doesn't fit this tool."
            route.leftOut > 1 -> "${route.leftOut} shared files were left out because they don't fit this tool."
            else -> null
        }
        message?.let { Toast.makeText(this, it, Toast.LENGTH_LONG).show() }
        when (val screen = route.screen) {
            null -> Unit
            is Screen.Viewer -> pendingRoute = screen.copy(title = getFileNameFromUri(Uri.parse(screen.uri)))
            else -> pendingRoute = screen
        }
    }

    private fun getFileNameFromUri(uri: Uri): String? {
        return try {
            contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val nameIndex = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (cursor.moveToFirst() && nameIndex >= 0) {
                    cursor.getString(nameIndex)
                } else null
            }
        } catch (e: Exception) {
            null
        }
    }
}
