package au.phev.copilot.engine.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import au.phev.copilot.core.i18n.AppLanguage
import au.phev.copilot.core.i18n.BilingualStrings

/**
 * 顶部极简可拖动悬浮胶囊条（贴在 Google Maps / Waze 上方）：
 * 采用原生轻量级 View 构建，无需 Activity ViewTreeLifecycleOwner，在后台 Service 中零崩溃、超低内存。
 * 展示：当前车速、澳式红圈白底限速牌、前方测速距离（或区间均速）、静音切换与关闭按钮。
 */
class FloatingHudManager(
    private val context: Context,
    private val onToggleMute: () -> Unit,
    private val onCloseRequested: () -> Unit
) {
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private var rootView: LinearLayout? = null
    private var speedText: TextView? = null
    private var limitBadge: TextView? = null
    private var alertInfoText: TextView? = null
    private var muteButton: TextView? = null
    private var layoutParams: WindowManager.LayoutParams? = null

    private var currentLang: AppLanguage = AppLanguage.ZH
    private var isMuted: Boolean = false

    fun canDraw(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(context)

    @SuppressLint("ClickableViewAccessibility")
    fun show(language: AppLanguage = AppLanguage.ZH, muted: Boolean = false) {
        currentLang = language
        isMuted = muted
        if (!canDraw() || rootView != null) return

        val strings = BilingualStrings(language)
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(8), dp(12), dp(8))
            background = buildPillBackground(isOverspeed = false)
            elevation = dp(6).toFloat()
        }

        val tvSpeed = TextView(context).apply {
            text = "0 km/h"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.DEFAULT_BOLD
        }

        val tvLimit = TextView(context).apply {
            text = "--"
            gravity = Gravity.CENTER
            setTextColor(Color.BLACK)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.WHITE)
                setStroke(dp(3), Color.parseColor("#D32F2F"))
            }
            val size = dp(34)
            layoutParams = LinearLayout.LayoutParams(size, size).apply {
                marginStart = dp(10)
                marginEnd = dp(10)
            }
        }

        val tvAlert = TextView(context).apply {
            text = strings.hudNoAlertAhead
            setTextColor(Color.parseColor("#E0E0E0"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginEnd = dp(10)
            }
        }

        val btnMute = TextView(context).apply {
            text = if (muted) "🔇" else "🔊"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setPadding(dp(6), dp(2), dp(6), dp(2))
            setOnClickListener { onToggleMute() }
        }

        val btnClose = TextView(context).apply {
            text = "✕"
            setTextColor(Color.parseColor("#BDBDBD"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setPadding(dp(6), dp(2), dp(4), dp(2))
            setOnClickListener { onCloseRequested() }
        }

        container.addView(tvSpeed)
        container.addView(tvLimit)
        container.addView(tvAlert)
        container.addView(btnMute)
        container.addView(btnClose)

        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(48)
        }

        // 支持手指拖动悬浮条位置，避免遮挡第三方导航关键路口卡片
        var initialX = 0
        var initialY = 0
        var touchX = 0f
        var touchY = 0f
        container.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    false
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = initialX + (event.rawX - touchX).toInt()
                    params.y = initialY + (event.rawY - touchY).toInt()
                    runCatching { windowManager.updateViewLayout(container, params) }
                    true
                }
                else -> false
            }
        }

        runCatching {
            windowManager.addView(container, params)
            rootView = container
            speedText = tvSpeed
            limitBadge = tvLimit
            alertInfoText = tvAlert
            muteButton = btnMute
            layoutParams = params
        }
    }

    fun update(
        speedKmh: Int,
        speedLimitKmh: Int?,
        nextAlertDistM: Int?,
        p2pAvgKmh: Int?,
        isOverspeed: Boolean,
        language: AppLanguage = currentLang,
        muted: Boolean = isMuted
    ) {
        currentLang = language
        isMuted = muted
        val view = rootView ?: return
        val strings = BilingualStrings(language)

        view.background = buildPillBackground(isOverspeed)
        speedText?.text = "$speedKmh km/h"
        if (speedLimitKmh != null) {
            limitBadge?.visibility = View.VISIBLE
            limitBadge?.text = speedLimitKmh.toString()
        } else {
            limitBadge?.visibility = View.GONE
        }

        alertInfoText?.text = when {
            p2pAvgKmh != null ->
                if (language.isZh) "区间均速 $p2pAvgKmh" else "Avg $p2pAvgKmh"
            nextAlertDistM != null ->
                if (language.isZh) "前方 ${nextAlertDistM}m" else "${nextAlertDistM}m ahead"
            else -> strings.hudNoAlertAhead
        }
        muteButton?.text = if (muted) "🔇" else "🔊"
    }

    fun hide() {
        val view = rootView ?: return
        runCatching { windowManager.removeView(view) }
        rootView = null
        speedText = null
        limitBadge = null
        alertInfoText = null
        muteButton = null
        layoutParams = null
    }

    private fun buildPillBackground(isOverspeed: Boolean): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(26).toFloat()
            setColor(
                if (isOverspeed) Color.parseColor("#EB B71C1C".replace(" ", ""))
                else Color.parseColor("#E61E2430")
            )
            setStroke(
                dp(1),
                if (isOverspeed) Color.parseColor("#FF8A80") else Color.parseColor("#455A64")
            )
        }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            context.resources.displayMetrics
        ).toInt()
}
