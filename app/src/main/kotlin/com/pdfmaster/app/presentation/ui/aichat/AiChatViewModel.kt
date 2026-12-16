package com.pdfmaster.app.presentation.ui.aichat

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pdfmaster.app.billing.DailyLimitedFeature
import com.pdfmaster.app.billing.FeatureGate
import com.pdfmaster.app.billing.GateResult
import com.pdfmaster.app.billing.PremiumPrompt
import com.pdfmaster.app.domain.repository.AiChatMessage
import com.pdfmaster.app.domain.repository.AiRepository
import com.pdfmaster.app.domain.repository.AiRole
import com.pdfmaster.app.util.MuPdfTextExtractor
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class AiChatUiState(
    val fileName: String = "",
    /** Completed turns only; the in-progress reply lives in [streamingText]. */
    val messages: List<AiChatMessage> = emptyList(),
    val streamingText: String? = null,
    val input: String = "",
    val isPreparing: Boolean = true,
    val isStreaming: Boolean = false,
    val docReady: Boolean = false,
    val error: String? = null,
    val premiumPrompt: PremiumPrompt? = null,
)

@HiltViewModel
class AiChatViewModel @Inject constructor(
    private val aiRepository: AiRepository,
    private val featureGate: FeatureGate,
) : ViewModel() {

    private val _uiState = MutableStateFlow(AiChatUiState())
    val uiState: StateFlow<AiChatUiState> = _uiState.asStateFlow()

    /** Extracted once on open; not in UI state because it can be large. */
    private var documentText: String = ""

    val isPremium: StateFlow<Boolean> = featureGate.isPremium

    val remainingToday: StateFlow<Int> =
        featureGate.remainingDaily(DailyLimitedFeature.AI_CHAT)
            .stateIn(
                viewModelScope,
                SharingStarted.WhileSubscribed(5_000),
                DailyLimitedFeature.AI_CHAT.freeDailyLimit,
            )

    fun loadDocument(context: Context, uri: Uri, title: String?) {
        if (_uiState.value.docReady) return
        viewModelScope.launch {
            _uiState.update { it.copy(isPreparing = true, fileName = title ?: it.fileName, error = null) }
            documentText = MuPdfTextExtractor.extractPlainText(context, uri, MAX_DOC_CHARS)
            _uiState.update {
                if (documentText.isBlank()) {
                    it.copy(
                        isPreparing = false,
                        docReady = false,
                        error = "No readable text found in this PDF. Scanned documents need OCR, " +
                            "which isn't wired into chat yet.",
                    )
                } else {
                    it.copy(isPreparing = false, docReady = true)
                }
            }
        }
    }

    fun onInputChange(text: String) {
        _uiState.update { it.copy(input = text) }
    }

    fun send(question: String = _uiState.value.input) {
        val trimmed = question.trim()
        val state = _uiState.value
        if (trimmed.isEmpty() || state.isStreaming || !state.docReady) return

        viewModelScope.launch {
            // Free tier: limited AI messages per day. Consumes one on success.
            val gate = featureGate.consumeDaily(DailyLimitedFeature.AI_CHAT)
            if (gate is GateResult.Blocked) {
                _uiState.update { it.copy(premiumPrompt = gate.prompt) }
                return@launch
            }

            val priorHistory = _uiState.value.messages
            _uiState.update {
                it.copy(
                    messages = it.messages + AiChatMessage(AiRole.USER, trimmed),
                    input = "",
                    isStreaming = true,
                    streamingText = "",
                    error = null,
                )
            }

            aiRepository.chat(documentText, priorHistory, trimmed)
                .catch { e ->
                    _uiState.update {
                        it.copy(
                            isStreaming = false,
                            streamingText = null,
                            error = "AI request failed: ${e.message ?: "unknown error"}",
                        )
                    }
                }
                .onCompletion {
                    _uiState.update { s ->
                        val reply = s.streamingText
                        if (s.isStreaming && !reply.isNullOrBlank()) {
                            s.copy(
                                messages = s.messages + AiChatMessage(AiRole.ASSISTANT, reply),
                                streamingText = null,
                                isStreaming = false,
                            )
                        } else {
                            s.copy(streamingText = null, isStreaming = false)
                        }
                    }
                }
                .collect { delta ->
                    _uiState.update { it.copy(streamingText = (it.streamingText ?: "") + delta) }
                }
        }
    }

    fun clearError() = _uiState.update { it.copy(error = null) }
    fun clearPremiumPrompt() = _uiState.update { it.copy(premiumPrompt = null) }

    companion object {
        /** ~30k tokens; mirrors the repository's context cap so extraction stops early. */
        private const val MAX_DOC_CHARS = 120_000
    }
}
