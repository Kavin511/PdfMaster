package com.pdfmaster.app.presentation.ui.scanner

import android.content.IntentSender
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import com.pdfmaster.app.presentation.theme.*
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import androidx.lifecycle.withResumed
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private const val SCANNER_START_TIMEOUT_MS = 10_000L
private const val SCANNER_AUTO_RETRIES = 2
private const val SCANNER_RETRY_DELAY_MS = 3_000L

private suspend fun startScanIntent(
    scanner: com.google.mlkit.vision.documentscanner.GmsDocumentScanner,
    activity: android.app.Activity
): IntentSender = suspendCancellableCoroutine { cont ->
    scanner.getStartScanIntent(activity)
        .addOnSuccessListener { if (cont.isActive) cont.resume(it) }
        .addOnFailureListener { if (cont.isActive) cont.resumeWithException(it) }
}

/** Walks the ContextWrapper chain to find the hosting Activity (LocalContext may be wrapped). */
private tailrec fun android.content.Context.findActivity(): android.app.Activity? = when (this) {
    is android.app.Activity -> this
    is android.content.ContextWrapper -> baseContext.findActivity()
    else -> null
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScannerScreen(
    onNavigateBack: () -> Unit,
    onScanComplete: (String) -> Unit,
    onNavigateToConvert: () -> Unit,
    viewModel: ScannerViewModel = hiltViewModel()
) {
    val context = LocalContext.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    var startRequest by remember { mutableIntStateOf(0) }
    var startFailed by remember { mutableStateOf(false) }
    var awaitingResult by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }
    val leave: (() -> Unit) -> Unit = { navigate ->
        leaving = true
        navigate()
    }

    // ML Kit Document Scanner
    val scannerOptions = remember {
        GmsDocumentScannerOptions.Builder()
            .setGalleryImportAllowed(true)
            .setPageLimit(20)
            .setResultFormats(
                GmsDocumentScannerOptions.RESULT_FORMAT_PDF,
                GmsDocumentScannerOptions.RESULT_FORMAT_JPEG
            )
            .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL)
            .build()
    }

    val scanner = remember { GmsDocumentScanning.getClient(scannerOptions) }

    val scannerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        awaitingResult = false
        val pdf = if (result.resultCode == android.app.Activity.RESULT_OK) {
            GmsDocumentScanningResult.fromActivityResultIntent(result.data)?.pdf
        } else null
        if (pdf != null) {
            viewModel.onScanComplete(context, pdf.uri)
        } else {
            leave(onNavigateBack)
        }
    }

    LaunchedEffect(uiState.savedUri) {
        uiState.savedUri?.let { saved ->
            viewModel.onSavedScanOpened()
            leave { onScanComplete(saved.toString()) }
        }
    }

    LaunchedEffect(startRequest) {
        if (awaitingResult || uiState.isProcessing || uiState.savedUri != null) return@LaunchedEffect
        val activity = context.findActivity()
        if (activity == null) {
            startFailed = true
            return@LaunchedEffect
        }
        startFailed = false
        for (attempt in 0..SCANNER_AUTO_RETRIES) {
            try {
                val intentSender = withTimeout(SCANNER_START_TIMEOUT_MS) { startScanIntent(scanner, activity) }
                lifecycle.withResumed {
                    if (!leaving) {
                        awaitingResult = true
                        scannerLauncher.launch(
                            androidx.activity.result.IntentSenderRequest.Builder(intentSender).build()
                        )
                    }
                }
                return@LaunchedEffect
            } catch (e: TimeoutCancellationException) {
                startFailed = true
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                startFailed = true
            }
            if (attempt < SCANNER_AUTO_RETRIES) delay(SCANNER_RETRY_DELAY_MS)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Scan Document") },
                navigationIcon = {
                    IconButton(onClick = { leave(onNavigateBack) }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { paddingValues ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues),
            contentAlignment = Alignment.Center
        ) {
            if (uiState.error != null) {
                Column(
                    modifier = Modifier.padding(32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = uiState.error!!,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(24.dp))
                    Button(onClick = { leave(onNavigateBack) }) {
                        Text("Back")
                    }
                }
            } else if (uiState.isProcessing) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    CircularProgressIndicator()
                    Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        text = "Saving scan...",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else if (startFailed) {
                ScannerUnavailable(
                    onRetry = { startRequest++ },
                    onUseImages = { leave(onNavigateToConvert) }
                )
            } else {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    CircularProgressIndicator()
                    Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        text = "Opening scanner...",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun ScannerUnavailable(
    onRetry: () -> Unit,
    onUseImages: () -> Unit
) {
    Column(
        modifier = Modifier.padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(80.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Outlined.CameraAlt,
                contentDescription = null,
                modifier = Modifier.size(40.dp),
                tint = MaterialTheme.colorScheme.primary
            )
        }

        Spacer(modifier = Modifier.height(24.dp))

        Text(
            text = "The scanner isn't ready",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold
        )

        Spacer(modifier = Modifier.height(8.dp))

        Text(
            text = "The scanner is part of Google Play services, which downloads it once and needs an internet connection for that. Try again in a moment. If it still doesn't start, this phone may not support it: you can make a PDF from photos instead.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Spacer(modifier = Modifier.height(24.dp))

        Button(onClick = onRetry) {
            Text("Try again")
        }

        Spacer(modifier = Modifier.height(8.dp))

        OutlinedButton(onClick = onUseImages) {
            Text("Images to PDF")
        }
    }
}
