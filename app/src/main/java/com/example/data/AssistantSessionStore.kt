package com.example.data

import android.graphics.Bitmap
import android.util.Log
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.content
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.UUID

private const val TAG = "AssistantSessionStore"

data class ChatMessage(
    val id: String = UUID.randomUUID().toString(),
    val isUser: Boolean,
    val text: String,
    val thumbnail: Bitmap? = null,
    val attachmentLabel: String? = null,
    val fileName: String? = null,
    val fileMimeType: String? = null,
    val fileSizeBytes: Long? = null,
    val timestampMs: Long = System.currentTimeMillis(),
)

data class AssistantSessionState(
    val messages: List<ChatMessage> = emptyList(),
    val streamingText: String = "",
    val isGenerating: Boolean = false,
    val errorMessage: String? = null,
    val smartSuggestions: List<String> = DEFAULT_STARTER_SUGGESTIONS,
    val pendingAttachment: Bitmap? = null,
    val pendingAttachmentLabel: String? = null,
    val pendingFile: FileAttachment? = null,
    val isOverlayRunning: Boolean = false,
    val isScreenCaptureActive: Boolean = false,
    val captureNotice: String? = null,
    val lastFailedPrompt: String? = null,
)

val DEFAULT_STARTER_SUGGESTIONS = listOf(
    "Summarize what's on my screen",
    "Draft a clear, friendly reply",
    "Explain this in simple terms",
    "List key action items",
)

object AssistantSessionStore {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val repository = GeminiAssistantRepository()
    private val modelHistory = mutableListOf<Content>()
    private var activeJob: Job? = null

    private var lastFailedBitmap: Bitmap? = null
    private var lastFailedLabel: String? = null
    private var lastFailedFile: FileAttachment? = null
    private var appContext: android.content.Context? = null

    private val _state = MutableStateFlow(AssistantSessionState())
    val state: StateFlow<AssistantSessionState> = _state.asStateFlow()

    fun bindContext(context: android.content.Context) {
        val ctx = context.applicationContext
        appContext = ctx
        ensureFirebaseInitialized(ctx)
    }

    fun setOverlayRunning(running: Boolean) {
        _state.value = _state.value.copy(isOverlayRunning = running)
    }

    fun setScreenCaptureActive(active: Boolean) {
        _state.value = _state.value.copy(isScreenCaptureActive = active)
    }

    fun setCaptureNotice(notice: String?) {
        _state.value = _state.value.copy(captureNotice = notice)
    }

    fun attachImage(bitmap: Bitmap, label: String) {
        _state.value = _state.value.copy(
            pendingAttachment = bitmap,
            pendingAttachmentLabel = label,
            captureNotice = null,
            errorMessage = null,
        )
    }

    fun attachFile(file: FileAttachment) {
        _state.value = _state.value.copy(
            pendingFile = file,
            captureNotice = null,
            errorMessage = null,
        )
    }

    fun clearAttachment() {
        _state.value = _state.value.copy(
            pendingAttachment = null,
            pendingAttachmentLabel = null,
        )
    }

    fun clearFile() {
        _state.value = _state.value.copy(pendingFile = null)
    }

    fun dismissError() {
        _state.value = _state.value.copy(errorMessage = null, captureNotice = null)
    }

    fun clearConversation() {
        activeJob?.cancel()
        activeJob = null
        modelHistory.clear()
        lastFailedBitmap = null
        lastFailedLabel = null
        lastFailedFile = null
        _state.value = _state.value.copy(
            messages = emptyList(),
            streamingText = "",
            isGenerating = false,
            errorMessage = null,
            smartSuggestions = DEFAULT_STARTER_SUGGESTIONS,
            pendingAttachment = null,
            pendingAttachmentLabel = null,
            pendingFile = null,
            captureNotice = null,
            lastFailedPrompt = null,
        )
    }

    fun sendMessage(
        rawPrompt: String,
        overrideImage: Bitmap? = null,
        overrideLabel: String? = null,
        overrideFile: FileAttachment? = null,
        generateSuggestions: Boolean = true,
    ) {
        val current = _state.value
        val image = overrideImage ?: current.pendingAttachment
        val label = overrideLabel ?: current.pendingAttachmentLabel
        val file = overrideFile ?: current.pendingFile
        val prompt = rawPrompt.trim().ifEmpty {
            when {
                file != null && image != null -> "Analyze the attached file and screen context, then summarize key takeaways."
                file != null -> "Analyze \"${file.displayName}\" and summarize the key points."
                image != null -> "Analyze what is shown on this screen and give helpful context."
                else -> return
            }
        }

        activeJob?.cancel()

        val thumbnail = image?.let { GeminiAssistantRepository.createThumbnail(it, 240) }
        val userMessage = ChatMessage(
            isUser = true,
            text = prompt,
            thumbnail = thumbnail,
            attachmentLabel = label,
            fileName = file?.displayName,
            fileMimeType = file?.mimeType,
            fileSizeBytes = file?.sizeBytes,
        )

        lastFailedBitmap = image
        lastFailedLabel = label
        lastFailedFile = file

        _state.value = current.copy(
            messages = current.messages + userMessage,
            streamingText = "",
            isGenerating = true,
            errorMessage = null,
            pendingAttachment = null,
            pendingAttachmentLabel = null,
            pendingFile = null,
            captureNotice = null,
            lastFailedPrompt = null,
        )

        val historySnapshot = modelHistory.toList()

        activeJob = scope.launch {
            try {
                val ctx = appContext
                if (ctx != null && !ensureFirebaseInitialized(ctx)) {
                    _state.value = _state.value.copy(
                        isGenerating = false,
                        streamingText = "",
                        errorMessage = "Firebase is not configured in this APK build. Make sure app/google-services.json is included when building the APK.",
                        lastFailedPrompt = prompt,
                    )
                    return@launch
                }

                val reply = repository.streamReply(
                    history = historySnapshot,
                    userPrompt = prompt,
                    attachedImage = image,
                    attachedFile = file,
                    onChunk = { accumulated ->
                        _state.value = _state.value.copy(
                            streamingText = accumulated,
                            isGenerating = true,
                        )
                    },
                )

                if (reply.isBlank()) {
                    _state.value = _state.value.copy(
                        isGenerating = false,
                        streamingText = "",
                        errorMessage = "Gemini returned an empty response. Please try again.",
                        lastFailedPrompt = prompt,
                    )
                    return@launch
                }

                // Store compact markers for media/file turns so history stays fast and reliable
                val marker = buildString {
                    if (label != null) append("[$label attached] ")
                    if (file != null) append("[File attached: ${file.displayName}] ")
                }
                modelHistory.add(content("user") { text(marker + prompt) })
                modelHistory.add(content("model") { text(reply) })
                if (modelHistory.size > 24) {
                    repeat(2) { modelHistory.removeAt(0) }
                }

                val assistantMsg = ChatMessage(isUser = false, text = reply)
                _state.value = _state.value.copy(
                    messages = _state.value.messages + assistantMsg,
                    streamingText = "",
                    isGenerating = false,
                    errorMessage = null,
                    lastFailedPrompt = null,
                )

                if (generateSuggestions) {
                    val suggestions = repository.generateSmartSuggestions(
                        userPrompt = marker + prompt,
                        assistantReply = reply,
                        hadImage = image != null || file != null,
                    )
                    if (suggestions.isNotEmpty()) {
                        _state.value = _state.value.copy(smartSuggestions = suggestions)
                    }
                }
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Gemini request timed out", e)
                _state.value = _state.value.copy(
                    isGenerating = false,
                    streamingText = "",
                    errorMessage = "Request timed out. Check your connection and try again.",
                    lastFailedPrompt = prompt,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Gemini request failed", e)
                val baseMessage = e.localizedMessage?.takeIf { it.isNotBlank() }
                    ?: "Could not reach Gemini right now. Please try again."
                val friendlyMessage = if ("app check" in baseMessage.lowercase()) {
                    "$baseMessage\n[${appCheckDiagnostics.value.toSummaryTag()}]"
                } else {
                    baseMessage
                }
                _state.value = _state.value.copy(
                    isGenerating = false,
                    streamingText = "",
                    errorMessage = friendlyMessage,
                    lastFailedPrompt = prompt,
                )
            }
        }
    }

    fun retryLastFailed(generateSuggestions: Boolean = true) {
        val prompt = _state.value.lastFailedPrompt ?: return
        sendMessage(
            rawPrompt = prompt,
            overrideImage = lastFailedBitmap,
            overrideLabel = lastFailedLabel,
            overrideFile = lastFailedFile,
            generateSuggestions = generateSuggestions,
        )
    }
}
