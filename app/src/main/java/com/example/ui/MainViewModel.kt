package com.example.ui

import android.app.Application
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.provider.Settings
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.R
import com.example.data.AssistantSessionState
import com.example.data.AssistantSessionStore
import com.example.data.DockEdge
import com.example.data.FileAttachment
import com.example.data.FloatChatPreferences
import com.example.data.OverlayLaunchMode
import com.example.data.PreferencesRepository
import com.example.ui.theme.ThemePreference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

private const val TAG = "MainViewModel"

data class PermissionStatus(
    val overlayGranted: Boolean = false,
    val notificationsGranted: Boolean = true,
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val preferencesRepository = PreferencesRepository(application.applicationContext)

    val sessionState: StateFlow<AssistantSessionState> = AssistantSessionStore.state

    val preferences: StateFlow<FloatChatPreferences> = preferencesRepository.preferencesFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = FloatChatPreferences(),
        )

    private val _permissions = MutableStateFlow(readPermissions())
    val permissions: StateFlow<PermissionStatus> = _permissions.asStateFlow()

    private fun readPermissions(): PermissionStatus {
        val ctx = getApplication<Application>()
        val overlay = Settings.canDrawOverlays(ctx)
        val notifications = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                ctx,
                android.Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        return PermissionStatus(
            overlayGranted = overlay,
            notificationsGranted = notifications,
        )
    }

    fun refreshPermissions() {
        _permissions.value = readPermissions()
    }

    fun sendMessage(prompt: String) {
        AssistantSessionStore.sendMessage(
            rawPrompt = prompt,
            generateSuggestions = preferences.value.autoSmartSuggestions,
        )
    }

    fun retryLastFailed() {
        AssistantSessionStore.retryLastFailed(
            generateSuggestions = preferences.value.autoSmartSuggestions,
        )
    }

    fun dismissError() {
        AssistantSessionStore.dismissError()
    }

    fun clearAttachment() {
        AssistantSessionStore.clearAttachment()
    }

    fun clearFile() {
        AssistantSessionStore.clearFile()
    }

    fun clearConversation() {
        AssistantSessionStore.clearConversation()
    }

    fun attachPickedImage(uri: Uri) {
        val ctx = getApplication<Application>()
        viewModelScope.launch {
            val bitmap: Bitmap? = withContext(Dispatchers.IO) {
                decodeBitmapFromUri(ctx, uri)
            }
            if (bitmap != null) {
                AssistantSessionStore.attachImage(bitmap, ctx.getString(R.string.chat_image_attached))
            } else {
                AssistantSessionStore.setCaptureNotice(ctx.getString(R.string.chat_file_read_error))
            }
        }
    }

    fun attachPickedFile(uri: Uri) {
        val ctx = getApplication<Application>()
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                readFileFromUri(ctx, uri)
            }
            when (result) {
                is FileReadResult.Image -> {
                    AssistantSessionStore.attachImage(result.bitmap, result.displayName)
                }

                is FileReadResult.Document -> {
                    AssistantSessionStore.attachFile(result.attachment)
                }

                is FileReadResult.Notice -> {
                    AssistantSessionStore.setCaptureNotice(result.message)
                }
            }
        }
    }

    private sealed interface FileReadResult {
        data class Image(val bitmap: Bitmap, val displayName: String) : FileReadResult
        data class Document(val attachment: FileAttachment) : FileReadResult
        data class Notice(val message: String) : FileReadResult
    }

    private fun decodeBitmapFromUri(ctx: Application, uri: Uri): Bitmap? = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val source = ImageDecoder.createSource(ctx.contentResolver, uri)
            ImageDecoder.decodeBitmap(source) { decoder, _, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.isMutableRequired = false
            }
        } else {
            @Suppress("DEPRECATION")
            MediaStore.Images.Media.getBitmap(ctx.contentResolver, uri)
        }
    } catch (e: Exception) {
        Log.e(TAG, "Failed to decode picked image", e)
        null
    }

    private fun readFileFromUri(ctx: Application, uri: Uri): FileReadResult {
        val resolver = ctx.contentResolver
        var displayName = "uploaded_file"
        var reportedSize = -1L

        try {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                        if (nameIdx >= 0) {
                            cursor.getString(nameIdx)?.takeIf { it.isNotBlank() }?.let { displayName = it }
                        }
                        if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                            reportedSize = cursor.getLong(sizeIdx)
                        }
                    }
                }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to query document metadata", e)
        }

        if (reportedSize > FileAttachment.MAX_BYTES) {
            return FileReadResult.Notice(ctx.getString(R.string.chat_file_too_large))
        }

        val mimeType = resolver.getType(uri)?.takeIf { it.isNotBlank() } ?: inferMimeType(displayName)

        // Show crisp inline preview for images selected via the file picker
        if (mimeType.startsWith("image/")) {
            val bitmap = decodeBitmapFromUri(ctx, uri)
            return if (bitmap != null) {
                FileReadResult.Image(bitmap, displayName)
            } else {
                FileReadResult.Notice(ctx.getString(R.string.chat_file_read_error))
            }
        }

        val candidate = FileAttachment(displayName = displayName, mimeType = mimeType, bytes = ByteArray(0))
        if (!candidate.isTextLike && !candidate.isInlineMedia) {
            return FileReadResult.Notice(ctx.getString(R.string.chat_file_unsupported))
        }

        return try {
            val buffer = ByteArray(16 * 1024)
            val output = ByteArrayOutputStream()
            resolver.openInputStream(uri)?.use { stream ->
                var total = 0L
                while (true) {
                    val read = stream.read(buffer)
                    if (read <= 0) break
                    total += read
                    if (total > FileAttachment.MAX_BYTES) {
                        return FileReadResult.Notice(ctx.getString(R.string.chat_file_too_large))
                    }
                    output.write(buffer, 0, read)
                }
            } ?: return FileReadResult.Notice(ctx.getString(R.string.chat_file_read_error))

            val bytes = output.toByteArray()
            if (bytes.isEmpty()) {
                return FileReadResult.Notice(ctx.getString(R.string.chat_file_read_error))
            }
            FileReadResult.Document(
                FileAttachment(
                    displayName = displayName,
                    mimeType = mimeType,
                    bytes = bytes,
                    sizeBytes = bytes.size.toLong(),
                )
            )
        } catch (e: Exception) {
            Log.e(TAG, "Failed to read uploaded file", e)
            FileReadResult.Notice(ctx.getString(R.string.chat_file_read_error))
        }
    }

    private fun inferMimeType(name: String): String {
        val lower = name.lowercase()
        return when {
            lower.endsWith(".pdf") -> "application/pdf"
            lower.endsWith(".json") -> "application/json"
            lower.endsWith(".csv") -> "text/csv"
            lower.endsWith(".md") -> "text/markdown"
            lower.endsWith(".xml") -> "application/xml"
            lower.endsWith(".html") || lower.endsWith(".htm") -> "text/html"
            lower.endsWith(".txt") || lower.endsWith(".log") -> "text/plain"
            else -> "application/octet-stream"
        }
    }

    fun setLaunchMode(mode: OverlayLaunchMode) {
        viewModelScope.launch { preferencesRepository.setLaunchMode(mode) }
    }

    fun setDockEdge(edge: DockEdge) {
        viewModelScope.launch { preferencesRepository.setDockEdge(edge) }
    }

    fun setPanelOpacity(opacity: Float) {
        viewModelScope.launch { preferencesRepository.setPanelOpacity(opacity) }
    }

    fun setAutoSmartSuggestions(enabled: Boolean) {
        viewModelScope.launch { preferencesRepository.setAutoSmartSuggestions(enabled) }
    }

    fun setThemePreference(theme: ThemePreference) {
        viewModelScope.launch { preferencesRepository.setThemePreference(theme) }
    }
}
