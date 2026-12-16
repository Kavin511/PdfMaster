package com.pdfmaster.app.data.repository

import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.GenerativeBackend
import com.google.firebase.ai.type.content
import com.pdfmaster.app.domain.repository.AiChatMessage
import com.pdfmaster.app.domain.repository.AiRepository
import com.pdfmaster.app.domain.repository.AiRole
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.mapNotNull
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Gemini-backed [AiRepository] via Firebase AI Logic on the free Gemini Developer API backend
 * (no Blaze billing, no API key in the app — App Check gates the endpoint instead).
 *
 * The model id is a single constant so it can be rotated when a model is retired (Gemini 2.x is
 * already shutting down); a later move to Remote Config would let us change it without a release.
 */
@Singleton
class FirebaseAiRepository @Inject constructor() : AiRepository {

    private fun model(systemInstruction: String? = null): GenerativeModel =
        Firebase.ai(backend = GenerativeBackend.googleAI())
            .generativeModel(
                modelName = MODEL_ID,
                systemInstruction = systemInstruction?.let { content { text(it) } },
            )

    override fun summarize(documentText: String): Flow<String> {
        val prompt = "$SUMMARIZE_INSTRUCTION\n\n=== DOCUMENT ===\n${documentText.capped()}"
        return model().generateContentStream(prompt).mapNotNull { it.text }
    }

    override fun chat(
        documentText: String,
        history: List<AiChatMessage>,
        question: String,
    ): Flow<String> {
        val system = "$CHAT_INSTRUCTION\n\n=== DOCUMENT ===\n${documentText.capped()}"
        val chat = model(system).startChat(
            history = history.map { msg ->
                content(role = if (msg.role == AiRole.USER) "user" else "model") { text(msg.text) }
            },
        )
        return chat.sendMessageStream(question).mapNotNull { it.text }
    }

    override fun translate(documentText: String, targetLanguage: String): Flow<String> {
        val prompt = "Translate the document below into $targetLanguage. Preserve headings, " +
            "paragraphs, and line breaks. Output only the translation, no preamble.\n\n" +
            "=== DOCUMENT ===\n${documentText.capped()}"
        return model().generateContentStream(prompt).mapNotNull { it.text }
    }

    /** Guard against oversized prompts; Flash tolerates far more, but this caps token cost. */
    private fun String.capped(): String = if (length <= MAX_CONTEXT_CHARS) this else take(MAX_CONTEXT_CHARS)

    companion object {
        const val MODEL_ID = "gemini-3.7-flash"

        /** ~30k tokens of context — comfortably within Flash's window, bounded for cost. */
        const val MAX_CONTEXT_CHARS = 120_000

        private const val SUMMARIZE_INSTRUCTION =
            "Summarize the document below for a busy reader. Start with a one-sentence TL;DR, " +
                "then 3-6 bullet points of the key takeaways. Be faithful to the source; do not invent facts."

        private const val CHAT_INSTRUCTION =
            "You are a helpful assistant answering questions strictly about the document below. " +
                "If the answer is not in the document, say so plainly. Keep answers concise and cite " +
                "the relevant part when useful."
    }
}
