package com.pdfmaster.app.domain.repository

import kotlinx.coroutines.flow.Flow

/**
 * Gen-AI operations over a document's extracted text.
 *
 * Provider-agnostic on purpose: the only implementation today is Gemini via Firebase AI Logic
 * ([com.pdfmaster.app.data.repository.FirebaseAiRepository]), but keeping the UI behind this
 * interface means a later swap to a Claude proxy or a self-hosted IndicTrans2 translator touches
 * exactly one class.
 *
 * Every function STREAMS: each emission is an incremental text delta, so the UI can render a
 * typing effect. Collectors append deltas; they are not cumulative. Exceptions from the backend
 * propagate through the flow for the caller to catch.
 */
interface AiRepository {

    /** One-shot summary (TL;DR + key points) of [documentText]. */
    fun summarize(documentText: String): Flow<String>

    /** Multi-turn Q&A grounded in [documentText]; [history] is the prior conversation. */
    fun chat(documentText: String, history: List<AiChatMessage>, question: String): Flow<String>

    /** Translate [documentText] into [targetLanguage] (a human-readable name, e.g. "Hindi"). */
    fun translate(documentText: String, targetLanguage: String): Flow<String>
}

enum class AiRole { USER, ASSISTANT }

data class AiChatMessage(
    val role: AiRole,
    val text: String,
)
