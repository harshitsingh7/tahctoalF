package com.example.overlay

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.R
import com.example.data.AssistantSessionState
import com.example.data.AssistantSessionStore
import com.example.data.DockEdge
import com.example.data.FloatChatPreferences
import com.example.data.OverlayLaunchMode
import com.example.data.PreferencesRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.abs

private const val TAG = "FloatChatOverlayService"
private const val CHANNEL_ID = "floatchat_overlay_status"
private const val NOTIFICATION_ID = 4102

private enum class OverlayMode {
    TAB,
    CHAT_BAR,
    CHAT_PANEL,
}

/**
 * Standard, transparent Android foreground service powering the floating FloatChat tab,
 * chat bar, expandable overlay chat page, and optional user-approved MediaProjection reader.
 */
class FloatChatOverlayService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var windowManager: WindowManager
    private lateinit var preferencesRepository: PreferencesRepository
    private lateinit var captureController: ScreenCaptureController

    private var currentMode: OverlayMode = OverlayMode.TAB
    private var currentPrefs: FloatChatPreferences = FloatChatPreferences()
    private var activeView: View? = null

    private var tabViews: OverlayTabViews? = null
    private var barViews: OverlayBarViews? = null
    private var panelViews: OverlayPanelViews? = null

    private var lastTabY: Int = 280
    private var lastPanelY: Int = 140
    private var isCapturingFrame: Boolean = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        AssistantSessionStore.bindContext(applicationContext)
        if (!com.example.data.isAppCheckConfigured()) {
            com.example.data.configureAppCheck(applicationContext, null)
        }
        windowManager = getSystemService(WindowManager::class.java)
        preferencesRepository = PreferencesRepository(applicationContext)
        captureController = ScreenCaptureController(applicationContext) {
            handleCaptureStopped()
        }

        createNotificationChannel()
        startForegroundCompat(isMediaProjection = false)

        serviceScope.launch {
            currentPrefs = preferencesRepository.preferencesFlow.first()
            lastTabY = dp(180)
            lastPanelY = dp(72)

            if (canDrawOverlays()) {
                AssistantSessionStore.setOverlayRunning(true)
                val initialMode = when (currentPrefs.launchMode) {
                    OverlayLaunchMode.TAB -> OverlayMode.TAB
                    OverlayLaunchMode.CHAT_BAR -> OverlayMode.CHAT_BAR
                }
                showMode(initialMode)
            } else {
                Log.i(TAG, "Overlay permission not granted; running without floating window.")
            }

            launch {
                preferencesRepository.preferencesFlow.collect { prefs ->
                    val opacityChanged = abs(prefs.panelOpacity - currentPrefs.panelOpacity) > 0.01f
                    currentPrefs = prefs
                    if (opacityChanged) {
                        rebuildStyledSurfaces()
                    }
                }
            }

            launch {
                AssistantSessionStore.state.collect { state ->
                    renderSessionState(state)
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP_OVERLAY -> {
                captureController.stopSession()
                AssistantSessionStore.setScreenCaptureActive(false)
                stopSelf()
                return START_NOT_STICKY
            }

            ACTION_STOP_CAPTURE -> {
                captureController.stopSession()
                handleCaptureStopped()
            }

            ACTION_OPEN_CHAT_PANEL -> {
                if (canDrawOverlays()) showMode(OverlayMode.CHAT_PANEL)
            }

            ACTION_PROJECTION_GRANTED -> {
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, 0)
                val data = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(EXTRA_RESULT_DATA)
                }
                val captureNow = intent.getBooleanExtra(EXTRA_CAPTURE_IMMEDIATELY, true)

                if (data != null) {
                    // Android 14+ requires foreground service type mediaProjection before calling getMediaProjection.
                    startForegroundCompat(isMediaProjection = true)
                    val started = captureController.startSession(resultCode, data)
                    AssistantSessionStore.setScreenCaptureActive(started)
                    updateNotification()
                    if (started && captureNow) {
                        captureScreenAndAttach()
                    } else if (!started) {
                        startForegroundCompat(isMediaProjection = false)
                        AssistantSessionStore.setCaptureNotice("Could not start screen reading session.")
                    }
                }
            }

            ACTION_CAPTURE_NOW -> {
                if (captureController.isActive) {
                    captureScreenAndAttach()
                } else {
                    requestScreenCaptureConsent(captureImmediately = true)
                }
            }

            else -> {
                if (activeView == null && canDrawOverlays()) {
                    AssistantSessionStore.setOverlayRunning(true)
                    showMode(currentMode)
                }
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        removeActiveView()
        captureController.stopSession()
        AssistantSessionStore.setScreenCaptureActive(false)
        AssistantSessionStore.setOverlayRunning(false)
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun handleCaptureStopped() {
        AssistantSessionStore.setScreenCaptureActive(false)
        startForegroundCompat(isMediaProjection = false)
        updateNotification()
        if (activeView == null) {
            stopSelf()
        } else {
            renderSessionState(AssistantSessionStore.state.value)
        }
    }

    private fun canDrawOverlays(): Boolean = Settings.canDrawOverlays(this)

    private fun overlayWindowType(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

    private fun showMode(mode: OverlayMode) {
        if (!canDrawOverlays()) return
        currentMode = mode
        removeActiveView()

        val displayWidth = resources.displayMetrics.widthPixels
        val displayHeight = resources.displayMetrics.heightPixels

        when (mode) {
            OverlayMode.TAB -> {
                val views = tabViews ?: OverlayViewFactory.createTab(this).also {
                    tabViews = it
                    attachTabInteractions(it)
                }
                val params = WindowManager.LayoutParams(
                    dp(56),
                    dp(56),
                    overlayWindowType(),
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT,
                ).apply {
                    gravity = Gravity.TOP or Gravity.START
                    x = if (currentPrefs.dockEdge == DockEdge.RIGHT) displayWidth - dp(62) else dp(6)
                    y = lastTabY.coerceIn(dp(60), (displayHeight - dp(160)).coerceAtLeast(dp(60)))
                }
                addViewSafely(views.root, params)
                renderSessionState(AssistantSessionStore.state.value)
            }

            OverlayMode.CHAT_BAR -> {
                val views = barViews ?: OverlayViewFactory.createChatBar(this, currentPrefs.panelOpacity).also {
                    barViews = it
                    attachBarInteractions(it)
                }
                val widthPx = (displayWidth - dp(24)).coerceAtMost(dp(440))
                val params = WindowManager.LayoutParams(
                    widthPx,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    overlayWindowType(),
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                    PixelFormat.TRANSLUCENT,
                ).apply {
                    gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                    y = dp(92)
                    softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN
                    applyGlassBlurIfSupported(this, radiusDp = 28)
                }
                addViewSafely(views.root, params)
                views.input.requestFocus()
            }

            OverlayMode.CHAT_PANEL -> {
                val views = panelViews ?: OverlayViewFactory.createChatPanel(this, currentPrefs.panelOpacity).also {
                    panelViews = it
                    attachPanelInteractions(it)
                }
                val widthPx = (displayWidth - dp(20)).coerceAtMost(dp(460))
                val heightPx = (displayHeight * 0.62f).toInt().coerceIn(dp(360), dp(620))
                val params = WindowManager.LayoutParams(
                    widthPx,
                    heightPx,
                    overlayWindowType(),
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                    PixelFormat.TRANSLUCENT,
                ).apply {
                    gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                    y = lastPanelY.coerceIn(dp(36), (displayHeight - heightPx - dp(48)).coerceAtLeast(dp(36)))
                    softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                    applyGlassBlurIfSupported(this, radiusDp = 32)
                }
                addViewSafely(views.root, params)
                renderSessionState(AssistantSessionStore.state.value)
            }
        }
    }

    private fun applyGlassBlurIfSupported(params: WindowManager.LayoutParams, radiusDp: Int) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                if (windowManager.isCrossWindowBlurEnabled) {
                    params.flags = params.flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND
                    params.blurBehindRadius = dp(radiusDp)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Cross-window blur unavailable; using layered glass fallback", e)
            }
        }
    }

    private fun rebuildStyledSurfaces() {
        barViews?.root?.background = geminiGlassRectBg(
            context = this,
            radiusDp = 30,
            glassOpacity = (currentPrefs.panelOpacity * 0.74f).coerceIn(0.48f, 0.86f),
            borderWidthDp = 1.6f,
        )
        panelViews?.root?.background = geminiGlassRectBg(
            context = this,
            radiusDp = 24,
            glassOpacity = (currentPrefs.panelOpacity * 0.88f).coerceIn(0.62f, 0.94f),
            borderWidthDp = 1.5f,
        )
        panelViews?.headerDragArea?.background = roundedBg(
            fillColor = OverlayViewFactory.applyRawAlpha(0xFF282254.toInt(), 0.55f),
            radiusPx = dp(23).toFloat(),
        )
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachTabInteractions(views: OverlayTabViews) {
        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        var initialX = 0
        var initialY = 0
        var touchStartX = 0f
        var touchStartY = 0f
        var isDragging = false

        views.root.setOnTouchListener { view, event ->
            val lp = view.layoutParams as? WindowManager.LayoutParams ?: return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = lp.x
                    initialY = lp.y
                    touchStartX = event.rawX
                    touchStartY = event.rawY
                    isDragging = false
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchStartX).toInt()
                    val dy = (event.rawY - touchStartY).toInt()
                    if (!isDragging && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                        isDragging = true
                    }
                    if (isDragging) {
                        val displayHeight = resources.displayMetrics.heightPixels
                        lp.x = initialX + dx
                        lp.y = (initialY + dy).coerceIn(dp(40), displayHeight - dp(120))
                        lastTabY = lp.y
                        try {
                            windowManager.updateViewLayout(view, lp)
                        } catch (e: Exception) {
                            Log.w(TAG, "updateViewLayout failed", e)
                        }
                    }
                    true
                }

                MotionEvent.ACTION_UP -> {
                    if (!isDragging) {
                        showMode(OverlayMode.CHAT_BAR)
                    } else {
                        // Snap cleanly to nearest edge
                        val displayWidth = resources.displayMetrics.widthPixels
                        val snapRight = lp.x + view.width / 2 >= displayWidth / 2
                        lp.x = if (snapRight) displayWidth - dp(62) else dp(6)
                        try {
                            windowManager.updateViewLayout(view, lp)
                        } catch (e: Exception) {
                            Log.w(TAG, "snap updateViewLayout failed", e)
                        }
                    }
                    true
                }

                else -> false
            }
        }
    }

    private fun attachBarInteractions(views: OverlayBarViews) {
        views.collapseBtn.setOnClickListener {
            hideKeyboard(views.input)
            showMode(OverlayMode.TAB)
        }
        views.expandBtn.setOnClickListener {
            hideKeyboard(views.input)
            showMode(OverlayMode.CHAT_PANEL)
        }
        views.readScreenBtn.setOnClickListener {
            hideKeyboard(views.input)
            onReadScreenClicked()
        }
        val submitAction = {
            val text = views.input.text?.toString().orEmpty().trim()
            hideKeyboard(views.input)
            if (text.isNotEmpty()) {
                views.input.text?.clear()
                AssistantSessionStore.sendMessage(
                    rawPrompt = text,
                    generateSuggestions = currentPrefs.autoSmartSuggestions,
                )
            }
            showMode(OverlayMode.CHAT_PANEL)
        }
        views.sendBtn.setOnClickListener { submitAction() }
        views.input.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND || actionId == EditorInfo.IME_ACTION_SEARCH) {
                submitAction()
                true
            } else {
                false
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachPanelInteractions(views: OverlayPanelViews) {
        views.collapseBtn.setOnClickListener {
            hideKeyboard(views.input)
            showMode(OverlayMode.CHAT_BAR)
        }
        views.closeBtn.setOnClickListener {
            hideKeyboard(views.input)
            captureController.stopSession()
            AssistantSessionStore.setScreenCaptureActive(false)
            stopSelf()
        }
        views.readScreenBtn.setOnClickListener {
            hideKeyboard(views.input)
            onReadScreenClicked()
        }
        views.stopScreenBtn.setOnClickListener {
            captureController.stopSession()
            handleCaptureStopped()
        }
        views.attachmentClearBtn.setOnClickListener {
            AssistantSessionStore.clearAttachment()
            AssistantSessionStore.clearFile()
        }
        views.uploadFileBtn.setOnClickListener {
            hideKeyboard(views.input)
            val pickerIntent = Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(MainActivity.EXTRA_OPEN_FILE_PICKER, true)
            }
            startActivity(pickerIntent)
        }

        val submitAction = {
            val text = views.input.text?.toString().orEmpty().trim()
            val cur = AssistantSessionStore.state.value
            val hasAttachment = cur.pendingAttachment != null || cur.pendingFile != null
            if (text.isNotEmpty() || hasAttachment) {
                views.input.text?.clear()
                hideKeyboard(views.input)
                AssistantSessionStore.sendMessage(
                    rawPrompt = text,
                    generateSuggestions = currentPrefs.autoSmartSuggestions,
                )
            }
        }
        views.sendBtn.setOnClickListener { submitAction() }
        views.input.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                submitAction()
                true
            } else {
                false
            }
        }

        // Draggable panel header
        var initialY = 0
        var startRawY = 0f
        views.headerDragArea.setOnTouchListener { _, event ->
            val root = views.root
            val lp = root.layoutParams as? WindowManager.LayoutParams ?: return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initialY = lp.y
                    startRawY = event.rawY
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dy = (event.rawY - startRawY).toInt()
                    val displayHeight = resources.displayMetrics.heightPixels
                    lp.y = (initialY + dy).coerceIn(dp(24), (displayHeight - dp(220)).coerceAtLeast(dp(24)))
                    lastPanelY = lp.y
                    try {
                        windowManager.updateViewLayout(root, lp)
                    } catch (e: Exception) {
                        Log.w(TAG, "panel drag updateViewLayout failed", e)
                    }
                    true
                }

                else -> false
            }
        }
    }

    private fun onReadScreenClicked() {
        if (captureController.isActive) {
            captureScreenAndAttach()
        } else {
            requestScreenCaptureConsent(captureImmediately = true)
        }
    }

    private fun requestScreenCaptureConsent(captureImmediately: Boolean) {
        startActivity(ScreenCaptureConsentActivity.createIntent(this, captureImmediately))
    }

    private fun captureScreenAndAttach() {
        if (isCapturingFrame) return
        isCapturingFrame = true

        // Temporarily hide our own overlay window so the captured frame shows the underlying app clearly.
        val currentRoot = activeView
        currentRoot?.visibility = View.INVISIBLE

        captureController.captureSingleFrame { result ->
            isCapturingFrame = false
            currentRoot?.visibility = View.VISIBLE

            when (result) {
                is ScreenCaptureResult.Captured -> {
                    AssistantSessionStore.attachImage(result.bitmap, "Live screen")
                    showMode(OverlayMode.CHAT_PANEL)
                }

                ScreenCaptureResult.ProtectedOrBlank -> {
                    AssistantSessionStore.setCaptureNotice(
                        getString(R.string.screen_capture_blocked_notice)
                    )
                    showMode(OverlayMode.CHAT_PANEL)
                }

                is ScreenCaptureResult.Error -> {
                    AssistantSessionStore.setCaptureNotice(result.message)
                    showMode(OverlayMode.CHAT_PANEL)
                }
            }
        }
    }

    private fun renderSessionState(state: AssistantSessionState) {
        tabViews?.liveDot?.visibility = if (state.isScreenCaptureActive) View.VISIBLE else View.GONE

        val panel = panelViews ?: return
        if (state.isScreenCaptureActive) {
            panel.statusDot.background = circleBg(OverlayColors.EMERALD)
            panel.statusPill.text = getString(R.string.overlay_screen_live)
            panel.statusPill.setTextColor(OverlayColors.EMERALD)
            panel.stopScreenBtn.visibility = View.VISIBLE
        } else {
            panel.statusDot.background = circleBg(OverlayColors.TEXT_SECONDARY)
            panel.statusPill.text = getString(R.string.overlay_screen_off)
            panel.statusPill.setTextColor(OverlayColors.TEXT_SECONDARY)
            panel.stopScreenBtn.visibility = View.GONE
        }

        val notice = state.errorMessage ?: state.captureNotice
        if (!notice.isNullOrBlank()) {
            panel.noticeText.text = notice
            panel.noticeText.visibility = View.VISIBLE
        } else {
            panel.noticeText.visibility = View.GONE
        }

        // Attachment / uploaded file preview
        val attachment = state.pendingAttachment
        val pendingFile = state.pendingFile
        when {
            attachment != null -> {
                panel.attachmentPreview.visibility = View.VISIBLE
                panel.attachmentPreview.setImageBitmap(attachment)
                panel.attachmentLabel.text = state.pendingAttachmentLabel
                    ?: getString(R.string.chat_screen_attached)
                panel.attachmentRow.visibility = View.VISIBLE
            }

            pendingFile != null -> {
                panel.attachmentPreview.visibility = View.GONE
                panel.attachmentLabel.text = "File: ${pendingFile.displayName} (${pendingFile.formattedSize})"
                panel.attachmentRow.visibility = View.VISIBLE
            }

            else -> {
                panel.attachmentRow.visibility = View.GONE
            }
        }

        // Messages
        panel.messagesContainer.removeAllViews()
        if (state.messages.isEmpty() && !state.isGenerating) {
            val emptyText = TextView(this).apply {
                text = getString(R.string.overlay_empty_prompt)
                setTextColor(OverlayColors.TEXT_SECONDARY)
                textSize = 13.5f
                gravity = Gravity.CENTER
                setPadding(dp(16), dp(28), dp(16), dp(28))
            }
            panel.messagesContainer.addView(emptyText)
        } else {
            state.messages.forEach { msg ->
                val bubble = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    background = roundedBg(
                        fillColor = if (msg.isUser) OverlayColors.SURFACE_USER_BUBBLE else OverlayColors.SURFACE_AI_BUBBLE,
                        radiusPx = dp(16).toFloat(),
                        strokeColor = if (msg.isUser) OverlayColors.CYAN else OverlayColors.BORDER,
                        strokeWidthPx = dp(1),
                    )
                    setPadding(dp(12), dp(8), dp(12), dp(8))
                }
                if (msg.thumbnail != null) {
                    val img = ImageView(this).apply {
                        setImageBitmap(msg.thumbnail)
                        scaleType = ImageView.ScaleType.CENTER_CROP
                    }
                    bubble.addView(
                        img,
                        LinearLayout.LayoutParams(dp(140), dp(84)).apply { bottomMargin = dp(6) }
                    )
                }
                if (msg.fileName != null) {
                    val fileBadge = TextView(this).apply {
                        text = msg.fileName
                        setTextColor(OverlayColors.TEAL)
                        textSize = 11.5f
                        setTypeface(typeface, Typeface.BOLD)
                        setPadding(0, 0, 0, dp(4))
                    }
                    bubble.addView(fileBadge)
                }
                val textView = TextView(this).apply {
                    text = msg.text
                    setTextColor(OverlayColors.TEXT_PRIMARY)
                    textSize = 13.5f
                    setLineSpacing(dp(2).toFloat(), 1f)
                }
                bubble.addView(textView)

                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply {
                    gravity = if (msg.isUser) Gravity.END else Gravity.START
                    bottomMargin = dp(8)
                    if (msg.isUser) marginStart = dp(40) else marginEnd = dp(24)
                }
                panel.messagesContainer.addView(bubble, lp)
            }

            if (state.isGenerating) {
                val streamingView = TextView(this).apply {
                    text = state.streamingText.ifBlank { getString(R.string.chat_thinking) }
                    setTextColor(if (state.streamingText.isBlank()) OverlayColors.CYAN else OverlayColors.TEXT_PRIMARY)
                    textSize = 13.5f
                    background = roundedBg(
                        fillColor = OverlayColors.SURFACE_AI_BUBBLE,
                        radiusPx = dp(16).toFloat(),
                        strokeColor = OverlayColors.TEAL,
                        strokeWidthPx = dp(1),
                    )
                    setPadding(dp(12), dp(8), dp(12), dp(8))
                }
                panel.messagesContainer.addView(
                    streamingView,
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ).apply {
                        gravity = Gravity.START
                        marginEnd = dp(24)
                        bottomMargin = dp(8)
                    }
                )
            }
        }

        panel.messagesScroll.post {
            panel.messagesScroll.fullScroll(View.FOCUS_DOWN)
        }

        // Smart suggestion chips
        panel.suggestionsContainer.removeAllViews()
        state.smartSuggestions.forEach { suggestion ->
            val chip = TextView(this).apply {
                text = suggestion
                setTextColor(OverlayColors.CYAN)
                textSize = 12f
                setTypeface(typeface, Typeface.BOLD)
                background = roundedBg(
                    fillColor = OverlayColors.SURFACE_ELEVATED,
                    radiusPx = dp(16).toFloat(),
                    strokeColor = OverlayColors.CYAN,
                    strokeWidthPx = dp(1),
                )
                setPadding(dp(12), dp(8), dp(12), dp(8))
                setOnClickListener {
                    AssistantSessionStore.sendMessage(
                        rawPrompt = suggestion,
                        generateSuggestions = currentPrefs.autoSmartSuggestions,
                    )
                }
            }
            panel.suggestionsContainer.addView(
                chip,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { marginEnd = dp(8) }
            )
        }
    }

    private fun addViewSafely(view: View, params: WindowManager.LayoutParams) {
        try {
            windowManager.addView(view, params)
            activeView = view
        } catch (e: Exception) {
            Log.e(TAG, "Failed to add overlay view", e)
            stopSelf()
        }
    }

    private fun removeActiveView() {
        val view = activeView ?: return
        try {
            windowManager.removeView(view)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to remove overlay view", e)
        }
        activeView = null
    }

    private fun hideKeyboard(view: View) {
        val imm = getSystemService(InputMethodManager::class.java)
        imm?.hideSoftInputFromWindow(view.windowToken, 0)
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notif_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = getString(R.string.notif_channel_desc)
                setShowBadge(false)
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager?.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(capturing: Boolean): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            100,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val stopOverlayIntent = PendingIntent.getService(
            this,
            101,
            Intent(this, FloatChatOverlayService::class.java).apply { action = ACTION_STOP_OVERLAY },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(
                getString(if (capturing) R.string.notif_title_capturing else R.string.notif_title_overlay)
            )
            .setContentText(
                getString(if (capturing) R.string.notif_text_capturing else R.string.notif_text_overlay)
            )
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openAppIntent)

        if (capturing) {
            val stopCaptureIntent = PendingIntent.getService(
                this,
                102,
                Intent(this, FloatChatOverlayService::class.java).apply { action = ACTION_STOP_CAPTURE },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            builder.addAction(0, getString(R.string.notif_action_stop_capture), stopCaptureIntent)
        }
        builder.addAction(0, getString(R.string.notif_action_stop_overlay), stopOverlayIntent)

        return builder.build()
    }

    private fun updateNotification() {
        val manager = getSystemService(NotificationManager::class.java)
        manager?.notify(NOTIFICATION_ID, buildNotification(captureController.isActive))
    }

    private fun startForegroundCompat(isMediaProjection: Boolean) {
        val notification = buildNotification(isMediaProjection)
        try {
            when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> {
                    val fgsType = if (isMediaProjection) {
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION or
                            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                    } else {
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                    }
                    startForeground(NOTIFICATION_ID, notification, fgsType)
                }

                Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && isMediaProjection -> {
                    startForeground(
                        NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION,
                    )
                }

                else -> {
                    startForeground(NOTIFICATION_ID, notification)
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to enter foreground state", e)
        }
    }

    companion object {
        const val ACTION_START_OVERLAY = "com.example.action.START_OVERLAY"
        const val ACTION_STOP_OVERLAY = "com.example.action.STOP_OVERLAY"
        const val ACTION_OPEN_CHAT_PANEL = "com.example.action.OPEN_CHAT_PANEL"
        const val ACTION_PROJECTION_GRANTED = "com.example.action.PROJECTION_GRANTED"
        const val ACTION_CAPTURE_NOW = "com.example.action.CAPTURE_NOW"
        const val ACTION_STOP_CAPTURE = "com.example.action.STOP_CAPTURE"

        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_RESULT_DATA = "extra_result_data"
        const val EXTRA_CAPTURE_IMMEDIATELY = "extra_capture_immediately"

        fun start(context: Context) {
            val intent = Intent(context, FloatChatOverlayService::class.java).apply {
                action = ACTION_START_OVERLAY
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, FloatChatOverlayService::class.java).apply {
                action = ACTION_STOP_OVERLAY
            }
            context.startService(intent)
        }

        fun stopCapture(context: Context) {
            val intent = Intent(context, FloatChatOverlayService::class.java).apply {
                action = ACTION_STOP_CAPTURE
            }
            context.startService(intent)
        }

        fun requestCapture(context: Context) {
            val intent = Intent(context, FloatChatOverlayService::class.java).apply {
                action = ACTION_CAPTURE_NOW
            }
            context.startService(intent)
        }
    }
}
