package com.example.overlay

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.example.R

internal object OverlayColors {
    // Signature Gemini logo gradient palette
    const val GEMINI_BLUE = 0xFF4285F4.toInt()
    const val GEMINI_INDIGO = 0xFF6B7CFF.toInt()
    const val GEMINI_VIOLET = 0xFF9B72CB.toInt()
    const val GEMINI_ROSE = 0xFFD96570.toInt()

    // Translucent frosted glass base tones matching Gemini palette
    const val GLASS_BASE_BLUE = 0xFF162347.toInt()
    const val GLASS_BASE_VIOLET = 0xFF281F4A.toInt()
    const val GLASS_BASE_ROSE = 0xFF3A1F39.toInt()

    const val SURFACE_DARK = GLASS_BASE_VIOLET
    const val SURFACE_ELEVATED = 0xFF2A2450.toInt()
    const val SURFACE_USER_BUBBLE = 0xCC29408A.toInt()
    const val SURFACE_AI_BUBBLE = 0xBF1E2044.toInt()
    const val BORDER = 0x66B49EFF.toInt()
    const val CYAN = 0xFF8AB4F8.toInt()
    const val TEAL = 0xFFC5A3FF.toInt()
    const val EMERALD = 0xFF34D399.toInt()
    const val ROSE = 0xFFFF8A9B.toInt()
    const val TEXT_PRIMARY = 0xFFF5F6FF.toInt()
    const val TEXT_SECONDARY = 0xFFC3C9E8.toInt()
    const val TEXT_ON_CYAN = 0xFFFFFFFF.toInt()
}

internal fun Context.dp(value: Int): Int =
    TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        value.toFloat(),
        resources.displayMetrics
    ).toInt()

internal fun roundedBg(
    fillColor: Int,
    radiusPx: Float,
    strokeColor: Int = Color.TRANSPARENT,
    strokeWidthPx: Int = 0,
): GradientDrawable = GradientDrawable().apply {
    shape = GradientDrawable.RECTANGLE
    cornerRadius = radiusPx
    setColor(fillColor)
    if (strokeWidthPx > 0) {
        setStroke(strokeWidthPx, strokeColor)
    }
}

internal fun circleBg(
    fillColor: Int,
    strokeColor: Int = Color.TRANSPARENT,
    strokeWidthPx: Int = 0,
): GradientDrawable = GradientDrawable().apply {
    shape = GradientDrawable.OVAL
    setColor(fillColor)
    if (strokeWidthPx > 0) {
        setStroke(strokeWidthPx, strokeColor)
    }
}

internal fun geminiGradientCircleBg(): GradientDrawable = GradientDrawable(
    GradientDrawable.Orientation.TL_BR,
    intArrayOf(
        OverlayColors.GEMINI_BLUE,
        OverlayColors.GEMINI_VIOLET,
        OverlayColors.GEMINI_ROSE,
    )
).apply {
    shape = GradientDrawable.OVAL
}

/**
 * Multi-layer glassmorphism drawable matching the Gemini logo blue -> violet -> rose spectrum:
 * 1. Luminous gradient rim border
 * 2. Frosted translucent tinted glass body
 * 3. Subtle specular top reflection sheen
 */
internal fun geminiGlassRectBg(
    context: Context,
    radiusDp: Int,
    glassOpacity: Float,
    borderWidthDp: Float = 1.5f,
): Drawable {
    val outerRadius = context.dp(radiusDp).toFloat()
    val borderPx = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        borderWidthDp,
        context.resources.displayMetrics,
    ).toInt().coerceAtLeast(1)
    val innerRadius = (outerRadius - borderPx).coerceAtLeast(0f)

    // Layer 1: Luminous Gemini gradient border
    val borderLayer = GradientDrawable(
        GradientDrawable.Orientation.BL_TR,
        intArrayOf(
            OverlayViewFactory.applyRawAlpha(OverlayColors.GEMINI_BLUE, 0.85f),
            OverlayViewFactory.applyRawAlpha(OverlayColors.GEMINI_VIOLET, 0.82f),
            OverlayViewFactory.applyRawAlpha(OverlayColors.GEMINI_ROSE, 0.78f),
        )
    ).apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = outerRadius
    }

    // Layer 2: Frosted translucent Gemini-tinted glass fill
    val fillAlpha = glassOpacity.coerceIn(0.42f, 0.94f)
    val glassFillLayer = GradientDrawable(
        GradientDrawable.Orientation.TL_BR,
        intArrayOf(
            OverlayViewFactory.applyRawAlpha(OverlayColors.GLASS_BASE_BLUE, fillAlpha),
            OverlayViewFactory.applyRawAlpha(OverlayColors.GLASS_BASE_VIOLET, fillAlpha),
            OverlayViewFactory.applyRawAlpha(OverlayColors.GLASS_BASE_ROSE, fillAlpha),
        )
    ).apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = innerRadius
    }

    // Layer 3: Subtle white specular highlight fading downwards for crisp glass depth
    val specularLayer = GradientDrawable(
        GradientDrawable.Orientation.TOP_BOTTOM,
        intArrayOf(
            0x3DFFFFFF,
            0x149B72CB,
            0x00FFFFFF,
        )
    ).apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = innerRadius
    }

    return LayerDrawable(arrayOf<Drawable>(borderLayer, glassFillLayer, specularLayer)).apply {
        setLayerInset(1, borderPx, borderPx, borderPx, borderPx)
        setLayerInset(2, borderPx, borderPx, borderPx, borderPx)
    }
}

internal fun geminiGlassCircleBg(context: Context, glassOpacity: Float = 0.76f): Drawable {
    val borderPx = context.dp(2)
    val borderLayer = GradientDrawable(
        GradientDrawable.Orientation.BL_TR,
        intArrayOf(
            OverlayViewFactory.applyRawAlpha(OverlayColors.GEMINI_BLUE, 0.95f),
            OverlayViewFactory.applyRawAlpha(OverlayColors.GEMINI_VIOLET, 0.92f),
            OverlayViewFactory.applyRawAlpha(OverlayColors.GEMINI_ROSE, 0.90f),
        )
    ).apply {
        shape = GradientDrawable.OVAL
    }

    val glassFillLayer = GradientDrawable(
        GradientDrawable.Orientation.TL_BR,
        intArrayOf(
            OverlayViewFactory.applyRawAlpha(OverlayColors.GLASS_BASE_BLUE, glassOpacity),
            OverlayViewFactory.applyRawAlpha(OverlayColors.GLASS_BASE_VIOLET, glassOpacity),
            OverlayViewFactory.applyRawAlpha(OverlayColors.GLASS_BASE_ROSE, glassOpacity),
        )
    ).apply {
        shape = GradientDrawable.OVAL
    }

    val specularLayer = GradientDrawable(
        GradientDrawable.Orientation.TOP_BOTTOM,
        intArrayOf(0x47FFFFFF, 0x0DFFFFFF, 0x00FFFFFF)
    ).apply {
        shape = GradientDrawable.OVAL
    }

    return LayerDrawable(arrayOf<Drawable>(borderLayer, glassFillLayer, specularLayer)).apply {
        setLayerInset(1, borderPx, borderPx, borderPx, borderPx)
        setLayerInset(2, borderPx, borderPx, borderPx, borderPx)
    }
}

internal data class OverlayTabViews(
    val root: FrameLayout,
    val liveDot: View,
)

internal data class OverlayBarViews(
    val root: LinearLayout,
    val input: EditText,
    val readScreenBtn: ImageButton,
    val sendBtn: ImageButton,
    val expandBtn: ImageButton,
    val collapseBtn: ImageButton,
)

internal data class OverlayPanelViews(
    val root: LinearLayout,
    val headerDragArea: LinearLayout,
    val statusPill: TextView,
    val statusDot: View,
    val readScreenBtn: ImageButton,
    val stopScreenBtn: TextView,
    val collapseBtn: ImageButton,
    val closeBtn: ImageButton,
    val noticeText: TextView,
    val messagesScroll: ScrollView,
    val messagesContainer: LinearLayout,
    val attachmentRow: LinearLayout,
    val attachmentPreview: ImageView,
    val attachmentLabel: TextView,
    val attachmentClearBtn: ImageButton,
    val suggestionsScroll: HorizontalScrollView,
    val suggestionsContainer: LinearLayout,
    val uploadFileBtn: ImageButton,
    val input: EditText,
    val sendBtn: ImageButton,
)

internal object OverlayViewFactory {

    fun createTab(context: Context): OverlayTabViews {
        val root = FrameLayout(context).apply {
            layoutParams = ViewGroup.LayoutParams(context.dp(56), context.dp(56))
            background = geminiGlassCircleBg(context, glassOpacity = 0.78f)
            elevation = context.dp(10).toFloat()
            contentDescription = context.getString(R.string.overlay_tab_cd)
        }

        val icon = ImageView(context).apply {
            setImageResource(R.drawable.ic_gemini_sparkle)
            scaleType = ImageView.ScaleType.FIT_CENTER
            val pad = context.dp(14)
            setPadding(pad, pad, pad, pad)
        }
        root.addView(
            icon,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            )
        )

        val liveDot = View(context).apply {
            background = circleBg(OverlayColors.EMERALD, OverlayColors.GLASS_BASE_VIOLET, context.dp(2))
            visibility = View.GONE
        }
        root.addView(
            liveDot,
            FrameLayout.LayoutParams(context.dp(14), context.dp(14)).apply {
                gravity = Gravity.TOP or Gravity.END
                topMargin = context.dp(4)
                marginEnd = context.dp(4)
            }
        )

        return OverlayTabViews(root = root, liveDot = liveDot)
    }

    fun createChatBar(context: Context, opacity: Float): OverlayBarViews {
        // Slightly more translucent on the floating bar for a crisp frosted glass look
        val glassOpacity = (opacity * 0.74f).coerceIn(0.48f, 0.86f)
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = geminiGlassRectBg(
                context = context,
                radiusDp = 30,
                glassOpacity = glassOpacity,
                borderWidthDp = 1.6f,
            )
            elevation = context.dp(12).toFloat()
            setPadding(context.dp(8), context.dp(5), context.dp(6), context.dp(5))
        }

        val collapseBtn = makeIconButton(
            context = context,
            iconRes = android.R.drawable.ic_menu_close_clear_cancel,
            tint = OverlayColors.TEXT_SECONDARY,
            cd = context.getString(R.string.overlay_tab_cd),
            sizeDp = 48,
        )

        val input = EditText(context).apply {
            hint = context.getString(R.string.overlay_search_hint)
            setHintTextColor(OverlayColors.TEXT_SECONDARY)
            setTextColor(OverlayColors.TEXT_PRIMARY)
            textSize = 14.5f
            background = null
            maxLines = 1
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_SEND
            setPadding(context.dp(4), context.dp(10), context.dp(4), context.dp(10))
        }

        val readScreenBtn = makeIconButton(
            context = context,
            iconRes = android.R.drawable.ic_menu_view,
            tint = OverlayColors.TEAL,
            cd = context.getString(R.string.overlay_read_screen_cd),
            sizeDp = 48,
        )

        val sendBtn = makeIconButton(
            context = context,
            iconRes = android.R.drawable.ic_menu_send,
            tint = OverlayColors.TEXT_ON_CYAN,
            cd = context.getString(R.string.overlay_send_cd),
            sizeDp = 48,
        ).apply {
            background = geminiGradientCircleBg()
            elevation = context.dp(4).toFloat()
        }

        val expandBtn = makeIconButton(
            context = context,
            iconRes = android.R.drawable.ic_menu_sort_by_size,
            tint = OverlayColors.CYAN,
            cd = context.getString(R.string.overlay_expand_cd),
            sizeDp = 48,
        )

        root.addView(collapseBtn, LinearLayout.LayoutParams(context.dp(48), context.dp(48)))
        root.addView(input, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(readScreenBtn, LinearLayout.LayoutParams(context.dp(48), context.dp(48)))
        root.addView(expandBtn, LinearLayout.LayoutParams(context.dp(48), context.dp(48)))
        root.addView(
            sendBtn,
            LinearLayout.LayoutParams(context.dp(48), context.dp(48)).apply {
                marginStart = context.dp(2)
            }
        )

        return OverlayBarViews(
            root = root,
            input = input,
            readScreenBtn = readScreenBtn,
            sendBtn = sendBtn,
            expandBtn = expandBtn,
            collapseBtn = collapseBtn,
        )
    }

    fun createChatPanel(context: Context, opacity: Float): OverlayPanelViews {
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = geminiGlassRectBg(
                context = context,
                radiusDp = 24,
                glassOpacity = (opacity * 0.88f).coerceIn(0.62f, 0.94f),
                borderWidthDp = 1.5f,
            )
            elevation = context.dp(16).toFloat()
            clipToPadding = false
        }

        // Header bar (draggable)
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundedBg(
                fillColor = applyRawAlpha(0xFF282254.toInt(), 0.55f),
                radiusPx = context.dp(23).toFloat(),
            )
            setPadding(context.dp(14), context.dp(8), context.dp(8), context.dp(8))
        }

        val statusDot = View(context).apply {
            background = circleBg(OverlayColors.TEXT_SECONDARY)
        }

        val titleCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(context.dp(10), 0, context.dp(6), 0)
        }
        val titleText = TextView(context).apply {
            text = context.getString(R.string.app_name)
            setTextColor(OverlayColors.TEXT_PRIMARY)
            textSize = 15f
            setTypeface(typeface, Typeface.BOLD)
        }
        val statusPill = TextView(context).apply {
            text = context.getString(R.string.overlay_screen_off)
            setTextColor(OverlayColors.TEXT_SECONDARY)
            textSize = 11f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        titleCol.addView(titleText)
        titleCol.addView(statusPill)

        val stopScreenBtn = TextView(context).apply {
            text = context.getString(R.string.stop_capture_button)
            setTextColor(OverlayColors.ROSE)
            textSize = 11f
            setTypeface(typeface, Typeface.BOLD)
            background = roundedBg(
                fillColor = 0x33FB7185,
                radiusPx = context.dp(12).toFloat(),
                strokeColor = OverlayColors.ROSE,
                strokeWidthPx = context.dp(1),
            )
            setPadding(context.dp(10), context.dp(6), context.dp(10), context.dp(6))
            visibility = View.GONE
        }

        val readScreenBtn = makeIconButton(
            context = context,
            iconRes = android.R.drawable.ic_menu_view,
            tint = OverlayColors.TEAL,
            cd = context.getString(R.string.overlay_read_screen_cd),
            sizeDp = 48,
        )
        val collapseBtn = makeIconButton(
            context = context,
            iconRes = android.R.drawable.arrow_down_float,
            tint = OverlayColors.TEXT_SECONDARY,
            cd = context.getString(R.string.overlay_collapse_cd),
            sizeDp = 48,
        )
        val closeBtn = makeIconButton(
            context = context,
            iconRes = android.R.drawable.ic_menu_close_clear_cancel,
            tint = OverlayColors.TEXT_SECONDARY,
            cd = context.getString(R.string.overlay_close_cd),
            sizeDp = 48,
        )

        header.addView(statusDot, LinearLayout.LayoutParams(context.dp(10), context.dp(10)))
        header.addView(titleCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(
            stopScreenBtn,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { marginEnd = context.dp(4) }
        )
        header.addView(readScreenBtn, LinearLayout.LayoutParams(context.dp(48), context.dp(48)))
        header.addView(collapseBtn, LinearLayout.LayoutParams(context.dp(48), context.dp(48)))
        header.addView(closeBtn, LinearLayout.LayoutParams(context.dp(48), context.dp(48)))

        // Inline notice banner (errors / capture status)
        val noticeText = TextView(context).apply {
            textSize = 12f
            setTextColor(OverlayColors.TEXT_PRIMARY)
            background = roundedBg(
                fillColor = 0x33F59E0B,
                radiusPx = context.dp(12).toFloat(),
                strokeColor = 0xFFF59E0B.toInt(),
                strokeWidthPx = context.dp(1),
            )
            setPadding(context.dp(12), context.dp(8), context.dp(12), context.dp(8))
            visibility = View.GONE
        }

        // Messages area
        val messagesContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(context.dp(12), context.dp(10), context.dp(12), context.dp(10))
        }
        val messagesScroll = ScrollView(context).apply {
            isFillViewport = false
            addView(
                messagesContainer,
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                )
            )
        }

        // Pending attachment preview strip
        val attachmentRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundedBg(
                fillColor = OverlayColors.SURFACE_ELEVATED,
                radiusPx = context.dp(14).toFloat(),
                strokeColor = OverlayColors.TEAL,
                strokeWidthPx = context.dp(1),
            )
            setPadding(context.dp(8), context.dp(6), context.dp(4), context.dp(6))
            visibility = View.GONE
        }
        val attachmentPreview = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
        }
        val attachmentLabel = TextView(context).apply {
            setTextColor(OverlayColors.TEAL)
            textSize = 12f
            setPadding(context.dp(8), 0, context.dp(6), 0)
        }
        val attachmentClearBtn = makeIconButton(
            context = context,
            iconRes = android.R.drawable.ic_menu_close_clear_cancel,
            tint = OverlayColors.TEXT_SECONDARY,
            cd = context.getString(R.string.chat_remove_attachment_desc),
            sizeDp = 36,
        )
        attachmentRow.addView(attachmentPreview, LinearLayout.LayoutParams(context.dp(36), context.dp(36)))
        attachmentRow.addView(attachmentLabel, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        attachmentRow.addView(attachmentClearBtn, LinearLayout.LayoutParams(context.dp(36), context.dp(36)))

        // Smart suggestion chips row
        val suggestionsContainer = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(context.dp(10), context.dp(4), context.dp(10), context.dp(6))
        }
        val suggestionsScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            addView(suggestionsContainer)
        }

        // Bottom composer row (glass pill matching floating bar)
        val composerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = geminiGlassRectBg(
                context = context,
                radiusDp = 26,
                glassOpacity = 0.68f,
                borderWidthDp = 1.2f,
            )
            setPadding(context.dp(8), context.dp(4), context.dp(6), context.dp(4))
        }
        val uploadFileBtn = makeIconButton(
            context = context,
            iconRes = android.R.drawable.ic_menu_upload,
            tint = OverlayColors.TEAL,
            cd = context.getString(R.string.chat_upload_file_desc),
            sizeDp = 44,
        )
        val input = EditText(context).apply {
            hint = context.getString(R.string.chat_input_hint)
            setHintTextColor(OverlayColors.TEXT_SECONDARY)
            setTextColor(OverlayColors.TEXT_PRIMARY)
            textSize = 14f
            background = null
            maxLines = 3
            imeOptions = EditorInfo.IME_ACTION_SEND
            setPadding(context.dp(4), context.dp(8), context.dp(8), context.dp(8))
        }
        val sendBtn = makeIconButton(
            context = context,
            iconRes = android.R.drawable.ic_menu_send,
            tint = OverlayColors.TEXT_ON_CYAN,
            cd = context.getString(R.string.overlay_send_cd),
            sizeDp = 44,
        ).apply {
            background = geminiGradientCircleBg()
        }
        composerRow.addView(uploadFileBtn, LinearLayout.LayoutParams(context.dp(44), context.dp(44)))
        composerRow.addView(input, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        composerRow.addView(sendBtn, LinearLayout.LayoutParams(context.dp(44), context.dp(44)))

        // Assemble vertical panel
        root.addView(
            header,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
        )
        root.addView(
            noticeText,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                setMargins(context.dp(12), context.dp(8), context.dp(12), 0)
            }
        )
        root.addView(
            messagesScroll,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        )
        root.addView(
            attachmentRow,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                setMargins(context.dp(12), 0, context.dp(12), context.dp(4))
            }
        )
        root.addView(
            suggestionsScroll,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
        )
        root.addView(
            composerRow,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                setMargins(context.dp(10), context.dp(2), context.dp(10), context.dp(10))
            }
        )

        return OverlayPanelViews(
            root = root,
            headerDragArea = header,
            statusPill = statusPill,
            statusDot = statusDot,
            readScreenBtn = readScreenBtn,
            stopScreenBtn = stopScreenBtn,
            collapseBtn = collapseBtn,
            closeBtn = closeBtn,
            noticeText = noticeText,
            messagesScroll = messagesScroll,
            messagesContainer = messagesContainer,
            attachmentRow = attachmentRow,
            attachmentPreview = attachmentPreview,
            attachmentLabel = attachmentLabel,
            attachmentClearBtn = attachmentClearBtn,
            suggestionsScroll = suggestionsScroll,
            suggestionsContainer = suggestionsContainer,
            uploadFileBtn = uploadFileBtn,
            input = input,
            sendBtn = sendBtn,
        )
    }

    fun makeIconButton(
        context: Context,
        iconRes: Int,
        tint: Int,
        cd: String,
        sizeDp: Int,
    ): ImageButton = ImageButton(context).apply {
        setImageResource(iconRes)
        setColorFilter(tint)
        background = null
        scaleType = ImageView.ScaleType.FIT_CENTER
        val pad = context.dp((sizeDp * 0.26f).toInt().coerceAtLeast(8))
        setPadding(pad, pad, pad, pad)
        contentDescription = cd
    }

    fun applyAlpha(color: Int, opacity: Float): Int {
        val alpha = (opacity.coerceIn(0.72f, 1.0f) * 255).toInt()
        return (alpha shl 24) or (color and 0x00FFFFFF)
    }

    fun applyRawAlpha(color: Int, alphaFraction: Float): Int {
        val alpha = (alphaFraction.coerceIn(0f, 1f) * 255).toInt()
        return (alpha shl 24) or (color and 0x00FFFFFF)
    }
}
