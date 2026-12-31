package com.pdfmaster.app.presentation.ui.tools.merge

import android.content.Context
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pdfmaster.app.analytics.Analytics
import com.pdfmaster.app.analytics.AnalyticsEvent
import com.pdfmaster.app.analytics.Param
import com.pdfmaster.app.analytics.Tool
import com.pdfmaster.app.billing.FeatureGate
import com.pdfmaster.app.billing.FreeTierLimits
import com.pdfmaster.app.billing.GateResult
import com.pdfmaster.app.billing.PremiumPrompt
import com.pdfmaster.app.util.FileUtils
import com.pdfmaster.app.util.PdfUtils
import androidx.navigation.toRoute
import com.pdfmaster.app.presentation.navigation.Screen
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import javax.inject.Inject

data class MergeUiState(
    val files: List<MergeFileItem> = emptyList(),
    val isMerging: Boolean = false,
    val progress: Int = 0,
    val error: String? = null,
    val premiumPrompt: PremiumPrompt? = null
)

@HiltViewModel
class MergeViewModel @Inject constructor(
    private val featureGate: FeatureGate,
    private val analytics: Analytics,
    @ApplicationContext context: Context,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        MergeUiState(
            files = runCatching { savedStateHandle.toRoute<Screen.MergeShared>().uris }
                .getOrDefault(emptyList())
                .map(Uri::parse)
                .map { MergeFileItem(it, FileUtils.getFileName(context, it), FileUtils.getFileSize(context, it)) }
        )
    )
    val uiState: StateFlow<MergeUiState> = _uiState.asStateFlow()

    init {
        analytics.track(AnalyticsEvent.ToolOpened(Tool.MERGE))
    }

    fun addFile(file: MergeFileItem) {
        _uiState.update { it.copy(files = it.files + file) }
    }

    fun removeFile(index: Int) {
        _uiState.update {
            it.copy(files = it.files.filterIndexed { i, _ -> i != index })
        }
    }

    fun reorderFiles(fromIndex: Int, toIndex: Int) {
        _uiState.update { state ->
            val files = state.files.toMutableList()
            val item = files.removeAt(fromIndex)
            files.add(toIndex, item)
            state.copy(files = files)
        }
    }

    fun mergePdfs(context: Context, onComplete: (String) -> Unit) {
        viewModelScope.launch {
            _uiState.update { it.copy(isMerging = true, error = null, progress = 0) }

            try {
                if (_uiState.value.files.isEmpty()) {
                    throw IllegalStateException("No files to merge")
                }

                // Free tier: cap the number of files per merge.
                val gate = featureGate.requireCount(
                    count = _uiState.value.files.size,
                    freeLimit = FreeTierLimits.MERGE_MAX_FILES,
                    noun = "files",
                )
                if (gate is GateResult.Blocked) {
                    _uiState.update { it.copy(isMerging = false, premiumPrompt = gate.prompt) }
                    return@launch
                }

                val outputDir = FileUtils.getOutputDirectory(context)
                val outputFile = File(outputDir, FileUtils.generateOutputFileName("Merged"))

                val sourceUris: List<Uri> = _uiState.value.files.map { it.uri }

                val success = PdfUtils.mergePdfs(context, sourceUris, outputFile)

                if (success) {
                    analytics.track(
                        AnalyticsEvent.ToolCompleted(
                            Tool.MERGE,
                            mapOf(Param.FILE_COUNT to sourceUris.size),
                        )
                    )
                    _uiState.update { it.copy(isMerging = false, progress = 100) }
                    onComplete(Uri.fromFile(outputFile).toString())
                } else {
                    throw Exception("Merge operation failed")
                }

            } catch (e: Exception) {
                analytics.track(AnalyticsEvent.ToolFailed(Tool.MERGE, e.message))
                _uiState.update {
                    it.copy(isMerging = false, progress = 0, error = "Failed to merge: ${e.message}")
                }
            }
        }
    }

    fun clearFiles() {
        _uiState.update { it.copy(files = emptyList()) }
    }

    fun clearError() {
        _uiState.update { it.copy(error = null) }
    }

    fun clearPremiumPrompt() {
        _uiState.update { it.copy(premiumPrompt = null) }
    }
}
