package cc.ysgl.gl

import android.app.Service
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import kotlin.math.abs

class FloatingControlService : Service() {
    private lateinit var windowManager: WindowManager
    private lateinit var windowParams: WindowManager.LayoutParams
    private var panel: LinearLayout? = null
    private var expanded = false
    private var downRawX = 0f
    private var downRawY = 0f
    private var startX = 0
    private var startY = 0
    private var dragged = false

    override fun onCreate() {
        super.onCreate()
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "请先授予悬浮窗权限", Toast.LENGTH_SHORT).show()
            stopSelf()
            return
        }
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        val windowType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
        windowParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            windowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(16)
            y = dp(170)
        }
        createPanel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (panel == null && Settings.canDrawOverlays(this)) createPanel()
        return START_STICKY
    }

    private fun createPanel() {
        if (panel != null) return
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(10), dp(10), dp(10))
            background = rounded(Color.argb(244, 18, 27, 48), 18f)
            elevation = dp(10).toFloat()
        }
        panel = container
        renderPanel()
        try {
            windowManager.addView(container, windowParams)
        } catch (_: Exception) {
            panel = null
            stopSelf()
        }
    }

    private fun renderPanel() {
        val container = panel ?: return
        container.removeAllViews()

        val header = TextView(this).apply {
            text = if (expanded) "GL  ·  收起面板  ⋯" else "GL  ·  自动发送  +"
            setTextColor(Color.WHITE)
            textSize = 14f
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = rounded(Color.rgb(63, 112, 236), 14f)
            gravity = Gravity.CENTER
            setOnTouchListener(headerTouchListener())
        }
        container.addView(header, LinearLayout.LayoutParams(dp(196), dp(42)))

        if (expanded) {
            addPanelButton(container, "发送一次") {
                AutomationAccessibilityService.dispatch(this, AutomationAccessibilityService.ACTION_SEND_ONCE)
            }
            addPanelButton(container, "按当前参数开始") {
                AutomationAccessibilityService.dispatch(this, AutomationAccessibilityService.ACTION_START_PLAN)
            }
            addPanelButton(container, "暂停 / 继续") {
                AutomationAccessibilityService.dispatch(this, AutomationAccessibilityService.ACTION_PAUSE_RESUME)
            }
            addPanelButton(container, "停止发送") {
                AutomationAccessibilityService.dispatch(this, AutomationAccessibilityService.ACTION_STOP)
            }
            addPanelButton(container, "打开 GL 设置") {
                startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
    }

    private fun addPanelButton(container: LinearLayout, label: String, action: () -> Unit) {
        val button = TextView(this).apply {
            text = label
            setTextColor(Color.WHITE)
            textSize = 13f
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(9), dp(10), dp(9))
            background = rounded(Color.rgb(37, 49, 75), 12f)
            isClickable = true
            isFocusable = false
            setOnClickListener { action() }
        }
        val params = LinearLayout.LayoutParams(dp(196), dp(40)).apply {
            topMargin = dp(7)
        }
        container.addView(button, params)
    }

    private fun headerTouchListener() = View.OnTouchListener { _, event ->
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downRawX = event.rawX
                downRawY = event.rawY
                startX = windowParams.x
                startY = windowParams.y
                dragged = false
                true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = (event.rawX - downRawX).toInt()
                val dy = (event.rawY - downRawY).toInt()
                if (abs(dx) > dp(5) || abs(dy) > dp(5)) dragged = true
                if (dragged) {
                    windowParams.x = (startX + dx).coerceAtLeast(0)
                    windowParams.y = (startY + dy).coerceAtLeast(0)
                    panel?.let { view ->
                        try {
                            windowManager.updateViewLayout(view, windowParams)
                        } catch (_: Exception) {
                        }
                    }
                }
                true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (!dragged && event.actionMasked == MotionEvent.ACTION_UP) {
                    expanded = !expanded
                    renderPanel()
                }
                true
            }
            else -> true
        }
    }

    private fun rounded(color: Int, radius: Float): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radius.toInt()).toFloat()
        }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        panel?.let {
            try {
                windowManager.removeView(it)
            } catch (_: Exception) {
            }
        }
        panel = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
