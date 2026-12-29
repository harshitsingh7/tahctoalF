package com.example.data

import android.graphics.Bitmap
import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

private const val TAG = "GeminiAssistantRepo"
private const val PRIMARY_MODEL = "gemini-4-hydrogen"
private const val FALLBACK_MODEL = "gemini-3.5-flash-lite"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded",
)

private val SYSTEM_INSTRUCTION = content {
    text(
        "You are FloatChat, a concise, helpful, and transparent AI screen assistant inside an " +
            "Android overlay app. Give clear, accurate answers formatted cleanly for quick reading " +
            "in a compact floating chat window. When a screenshot or image is provided, reference " +
            "the visible context directly and help the user understand, summarize, translate, or " +
            "act on what they are looking at. Keep answers focused and easy to scan."
    )
}

private val SUGGESTIONS_SCHEMA = Schema.obj(
    properties = mapOf(
        "suggestions" to Schema.array(
            items = Schema.string(description = "A concise follow-up prompt, 3 to 7 words long"),
            description = "Exactly 3 helpful, context-aware next prompts for the user",
        )
    )
)

data class FileAttachment(
    val displayName: String,
    val mimeType: String,
    val bytes: ByteArray,
    val sizeBytes: Long = bytes.size.toLong(),
) {
    val isTextLike: Boolean
        get() = mimeType.startsWith("text/") ||
            mimeType in TEXT_MIME_TYPES ||
            TEXT_EXTENSIONS.any { displayName.lowercase().endsWith(it) }

    val isInlineMedia: Boolean
        get() = mimeType == "application/pdf" ||
            mimeType.startsWith("image/") ||
            mimeType.startsWith("audio/") ||
            mimeType.startsWith("video/")

    val formattedSize: String
        get() = formatFileSize(sizeBytes)

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is FileAttachment) return false
        return displayName == other.displayName &&
            mimeType == other.mimeType &&
            sizeBytes == other.sizeBytes &&
            bytes.contentEquals(other.bytes)
    }

    override fun hashCode(): Int {
        var result = displayName.hashCode()
        result = 31 * result + mimeType.hashCode()
        result = 31 * result + sizeBytes.hashCode()
        result = 31 * result + bytes.contentHashCode()
        return result
    }

    companion object {
        const val MAX_BYTES: Long = 18L * 1024L * 1024L // Stay safely under Gemini's 20 MB inline limit
        const val MAX_TEXT_CHARS: Int = 120_000

        private val TEXT_MIME_TYPES = setOf(
            "application/json",
            "application/xml",
            "application/javascript",
            "application/x-javascript",
            "application/typescript",
            "application/x-yaml",
            "application/csv",
            "application/sql",
            "application/x-sh",
            "application/x-python",
        )

        private val TEXT_EXTENSIONS = setOf(
            ".txt", ".md", ".csv", ".tsv", ".json", ".xml", ".yaml", ".yml",
            ".log", ".kt", ".kts", ".java", ".py", ".js", ".ts", ".jsx", ".tsx",
            ".html", ".htm", ".css", ".sql", ".sh", ".gradle", ".properties", ".toml",
            ".c", ".cpp", ".h", ".rs", ".go", ".swift", ".rb", ".php", ".ini",
        )

        fun formatFileSize(bytes: Long): String = when {
            bytes < 1024L -> "$bytes B"
            bytes < 1024L * 1024L -> String.format("%.1f KB", bytes / 1024f)
            else -> String.format("%.1f MB", bytes / (1024f * 1024f))
        }
    }
}

class GeminiAssistantRepository {

    private fun createChatModel(modelName: String, level: ThinkingLevel): GenerativeModel =
        Firebase.ai.generativeModel(
            modelName = modelName,
            systemInstruction = SYSTEM_INSTRUCTION,
            generationConfig = generationConfig {
                thinkingConfig = thinkingConfig {
                    thinkingLevel = level
                }
            }
        )

    private val primaryChatModel by lazy {
        // gemini-4-hydrogen defaults to HIGH and rejects MINIMAL with HTTP 400; LOW keeps latency low safely.
        createChatModel(PRIMARY_MODEL, ThinkingLevel.LOW)
    }

    private val fallbackChatModel by lazy {
        createChatModel(FALLBACK_MODEL, ThinkingLevel.MINIMAL)
    }

    private val suggestionsModel by lazy {
        Firebase.ai.generativeModel(
            modelName = FALLBACK_MODEL,
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = SUGGESTIONS_SCHEMA
                maxOutputTokens = 4096
                thinkingConfig = thinkingConfig {
                    thinkingLevel = ThinkingLevel.MINIMAL
                }
            }
        )
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) {
            return true
        }
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
        }
        return false
    }

    private suspend fun <T> runWithFallback(
        primary: GenerativeModel,
        fallback: GenerativeModel,
        block: suspend (GenerativeModel) -> T,
    ): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primary) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out after ${PRIMARY_TIMEOUT_MS}ms; falling back", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) {
                throw e
            }
            Log.w(TAG, "Primary model hit transient failure; falling back", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallback) }
    }

    suspend fun streamReply(
        history: List<Content>,
        userPrompt: String,
        attachedImage: Bitmap?,
        attachedFile: FileAttachment? = null,
        onChunk: (String) -> Unit,
    ): String {
        val scaledImage = attachedImage?.let { scaleBitmapForAi(it, maxDimension = 1024) }
        val userContent = content("user") {
            if (scaledImage != null) {
                image(scaledImage)
            }
            if (attachedFile != null) {
                if (attachedFile.isTextLike) {
                    val decoded = attachedFile.bytes.toString(Charsets.UTF_8)
                    val trimmed = if (decoded.length > FileAttachment.MAX_TEXT_CHARS) {
                        decoded.take(FileAttachment.MAX_TEXT_CHARS) + "\n\n[Truncated for length]"
                    } else {
                        decoded
                    }
                    text("Attached file: ${attachedFile.displayName} (${attachedFile.mimeType})\n---\n$trimmed\n---")
                } else if (attachedFile.isInlineMedia) {
                    inlineData(attachedFile.bytes, attachedFile.mimeType)
                    text("Attached file: ${attachedFile.displayName}")
                }
            }
            text(userPrompt)
        }

        return runWithFallback(primaryChatModel, fallbackChatModel) { model ->
            val chat = model.startChat(history = history)
            val accumulated = StringBuilder()
            chat.sendMessageStream(userContent).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    accumulated.append(delta)
                    onChunk(accumulated.toString())
                }
            }
            accumulated.toString().trim()
        }
    }

    suspend fun generateSmartSuggestions(
        userPrompt: String,
        assistantReply: String,
        hadImage: Boolean,
    ): List<String> {
        val prompt = buildString {
            appendLine("Suggest 3 short, practical follow-up prompts the user might tap next.")
            appendLine("Each suggestion must be 3 to 7 words, specific to this conversation, with no numbering or punctuation at the end.")
            if (hadImage) {
                appendLine("The user just shared a screenshot for context.")
            }
            appendLine("User asked: $userPrompt")
            appendLine("Assistant replied: ${assistantReply.take(800)}")
        }

        return try {
            val jsonString = withTimeout(15_000L) {
                val buffer = StringBuilder()
                suggestionsModel.generateContentStream(prompt).collect { chunk ->
                    buffer.append(chunk.text.orEmpty())
                }
                buffer.toString()
            }
            if (jsonString.isBlank()) return emptyList()
            val array = JSONObject(jsonString).optJSONArray("suggestions") ?: return emptyList()
            buildList {
                for (i in 0 until minOf(array.length(), 4)) {
                    val item = array.optString(i).trim()
                    if (item.isNotEmpty()) add(item)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Smart suggestion generation skipped: ${e.message}")
            emptyList()
        }
    }

    companion object {
        fun scaleBitmapForAi(source: Bitmap, maxDimension: Int = 1024): Bitmap {
            val width = source.width
            val height = source.height
            if (width <= 0 || height <= 0) return source
            val largest = maxOf(width, height)
            if (largest <= maxDimension) return source
            val scale = maxDimension.toFloat() / largest.toFloat()
            val targetW = (width * scale).toInt().coerceAtLeast(1)
            val targetH = (height * scale).toInt().coerceAtLeast(1)
            return Bitmap.createScaledBitmap(source, targetW, targetH, true)
        }

        fun createThumbnail(source: Bitmap, maxDimension: Int = 240): Bitmap =
            scaleBitmapForAi(source, maxDimension)
    }
}
