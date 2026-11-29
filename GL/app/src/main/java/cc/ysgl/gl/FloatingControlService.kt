package cc.ysgl.gl

import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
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
    private val mainHandler = Handler(Looper.getMainLooper())
    private var panel: LinearLayout? = null
    private var statusView: TextView? = null
    private var expanded = false
    private var receiverRegistered = false

    private var downRawX = 0f
    private var downRawY = 0f
    private var startX = 0
    private var startY = 0
    private var dragged = false

    private var planConfirmArmed = false
    private val clearPlanConfirmation = Runnable {
        planConfirmArmed = false
        renderPanel()
    }

    private val statusReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            updateStatusView()
        }
    }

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

        val prefs = GLPreferences.get(this)
        windowParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            windowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = prefs.getInt(GLPreferences.KEY_FLOAT_X, dp(16)).coerceAtLeast(0)
            y = prefs.getInt(GLPreferences.KEY_FLOAT_Y, dp(170)).coerceAtLeast(0)
        }

        registerStatusReceiver()
        createPanel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (panel == null && Settings.canDrawOverlays(this)) createPanel()
        return START_STICKY
    }

    private fun registerStatusReceiver() {
        if (receiverRegistered) return
        val filter = IntentFilter(GLPreferences.ACTION_STATUS_CHANGED)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(statusReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(statusReceiver, filter)
        }
        receiverRegistered = true
    }

    private fun createPanel() {
        if (panel != null) return
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(10), dp(10), dp(10))
            background = rounded(Color.argb(246, 18, 27, 48), 18f)
            elevation = dp(10).toFloat()
        }
        panel = container
        renderPanel()

        try {
            windowManager.addView(container, windowParams)
            container.post { clampAndApplyPosition() }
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
        container.addView(header, LinearLayout.LayoutParams(dp(204), dp(44)))

        statusView = TextView(this).apply {
            textSize = 11f
            setTextColor(Color.rgb(170, 190, 220))
            setPadding(dp(5), dp(7), dp(5), dp(5))
            maxLines = 2
            text = currentStatus()
        }
        container.addView(statusView, LinearLayout.LayoutParams(dp(204), dp(42)))

        if (expanded) {
            addPanelButton(container, "发送一次") {
                disarmPlanConfirmation()
                AutomationAccessibilityService.dispatch(this, AutomationAccessibilityService.ACTION_SEND_ONCE)
            }
            addPanelButton(
                container,
                if (planConfirmArmed) "再次点击确认开始" else "按当前参数开始"
            ) {
                requestPlanStart()
            }
            addPanelButton(container, "暂停 / 继续") {
                disarmPlanConfirmation()
                AutomationAccessibilityService.dispatch(this, AutomationAccessibilityService.ACTION_PAUSE_RESUME)
            }
            addPanelButton(container, "停止发送") {
                disarmPlanConfirmation()
                AutomationAccessibilityService.dispatch(this, AutomationAccessibilityService.ACTION_STOP)
            }
            addPanelButton(container, "采集当前页面文字") {
                disarmPlanConfirmation()
                AutomationAccessibilityService.dispatch(this, AutomationAccessibilityService.ACTION_CAPTURE_VISIBLE_TEXT)
            }
            addQuickTemplates(container)
            addPanelButton(container, "打开 GL 设置") {
                disarmPlanConfirmation()
                startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }

        container.post { clampAndApplyPosition() }
    }

    private fun requestPlanStart() {
        if (planConfirmArmed && SystemClock.elapsedRealtime() <= planConfirmDeadline) {
            disarmPlanConfirmation()
            AutomationAccessibilityService.dispatch(this, AutomationAccessibilityService.ACTION_START_PLAN)
            return
        }

        planConfirmArmed = true
        planConfirmDeadline = SystemClock.elapsedRealtime() + CONFIRM_WINDOW_MS
        mainHandler.removeCallbacks(clearPlanConfirmation)
        mainHandler.postDelayed(clearPlanConfirmation, CONFIRM_WINDOW_MS)
        renderPanel()
        statusView?.text = "请在 6 秒内再次点击确认"
        Toast.makeText(this, "再次点击确认后才会开始多条发送任务", Toast.LENGTH_SHORT).show()
    }

    private var planConfirmDeadline = 0L

    private fun disarmPlanConfirmation() {
        planConfirmArmed = false
        mainHandler.removeCallbacks(clearPlanConfirmation)
    }

    private fun addQuickTemplates(container: LinearLayout) {
        val favorites = GLDataStore.getTemplates(this)
            .filter { it.favorite }
            .take(MAX_QUICK_TEMPLATES)
        val heading = TextView(this).apply {
            text = if (favorites.isEmpty()) "常用模板：请先在 GL 中收藏文字" else "常用模板 · 点按填入或发送"
            setTextColor(Color.rgb(164, 190, 232))
            textSize = 11f
            setPadding(dp(3), dp(10), dp(3), dp(4))
        }
        container.addView(heading, LinearLayout.LayoutParams(dp(204), dp(32)))

        favorites.forEach { template ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(4), dp(2), dp(4), dp(2))
            }
            val title = TextView(this).apply {
                text = template.title.take(9)
                setTextColor(Color.WHITE)
                textSize = 12f
                maxLines = 1
                contentDescription = template.title
            }
            row.addView(
                title,
                LinearLayout.LayoutParams(0, dp(36), 1f)
            )
            val fill = TextView(this).apply {
                text = "填入"
                setTextColor(Color.rgb(160, 190, 255))
                textSize = 12f
                gravity = Gravity.CENTER
                setPadding(dp(7), dp(5), dp(7), dp(5))
                isClickable = true
                setOnClickListener { useQuickTemplate(template, sendNow = false) }
            }
            row.addView(fill, LinearLayout.LayoutParams(dp(44), dp(36)))
            val send = TextView(this).apply {
                text = "发送"
                setTextColor(Color.rgb(143, 224, 193))
                textSize = 12f
                gravity = Gravity.CENTER
                setPadding(dp(7), dp(5), dp(7), dp(5))
                isClickable = true
                setOnClickListener { useQuickTemplate(template, sendNow = true) }
            }
            row.addView(send, LinearLayout.LayoutParams(dp(44), dp(36)))
            container.addView(row, LinearLayout.LayoutParams(dp(204), dp(40)))
        }
    }

    private fun useQuickTemplate(template: GLTemplate, sendNow: Boolean) {
        disarmPlanConfirmation()
        val saved = GLPreferences.get(this).edit()
            .putString(GLPreferences.KEY_MESSAGE, template.content)
            .commit()
        if (!saved) {
            Toast.makeText(this, "模板读取失败，请重试", Toast.LENGTH_SHORT).show()
            return
        }
        AutomationAccessibilityService.dispatch(
            this,
            if (sendNow) AutomationAccessibilityService.ACTION_SEND_ONCE
            else AutomationAccessibilityService.ACTION_FILL_ONLY
        )
    }

    private fun addPanelButton(container: LinearLayout, label: String, action: () -> Unit) {
        val button = TextView(this).apply {
            text = label
            setTextColor(Color.WHITE)
            textSize = 13f
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(9), dp(10), dp(9))
            background = rounded(
                if (label == "再次点击确认开始") Color.rgb(137, 91, 34)
                else Color.rgb(37, 49, 75),
                12f
            )
            isClickable = true
            isFocusable = false
            setOnClickListener { action() }
        }
        val params = LinearLayout.LayoutParams(dp(204), dp(40)).apply {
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
                    windowParams.x = startX + dx
                    windowParams.y = startY + dy
                    clampAndApplyPosition()
                }
                true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (!dragged && event.actionMasked == MotionEvent.ACTION_UP) {
                    expanded = !expanded
                    disarmPlanConfirmation()
                    renderPanel()
                } else if (dragged) {
                    savePosition()
                }
                true
            }

            else -> true
        }
    }

    private fun clampAndApplyPosition() {
        val view = panel ?: return
        val metrics = resources.displayMetrics
        val maxX = (metrics.widthPixels - maxOf(view.width, dp(64))).coerceAtLeast(0)
        val maxY = (metrics.heightPixels - maxOf(view.height, dp(64))).coerceAtLeast(0)
        windowParams.x = windowParams.x.coerceIn(0, maxX)
        windowParams.y = windowParams.y.coerceIn(0, maxY)
        try {
            windowManager.updateViewLayout(view, windowParams)
        } catch (_: Exception) {
            // The view may not have been attached yet; the next layout pass will retry.
        }
    }

    private fun savePosition() {
        GLPreferences.get(this).edit()
            .putInt(GLPreferences.KEY_FLOAT_X, windowParams.x)
            .putInt(GLPreferences.KEY_FLOAT_Y, windowParams.y)
            .apply()
    }

    private fun currentStatus(): String {
        return GLPreferences.get(this)
            .getString(GLPreferences.KEY_STATUS, "待命：进入 QQ 聊天后可使用")
            .orEmpty()
    }

    private fun updateStatusView() {
        val status = currentStatus()
        statusView?.apply {
            text = status
            val isError = status.contains("停止") ||
                status.contains("无法") ||
                status.contains("未能") ||
                status.contains("失败")
            setTextColor(
                if (isError) Color.rgb(255, 170, 130)
                else Color.rgb(170, 210, 220)
            )
        }
    }

    private fun rounded(color: Int, radius: Float): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radius.toInt()).toFloat()
        }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        disarmPlanConfirmation()
        if (receiverRegistered) {
            try {
                unregisterReceiver(statusReceiver)
            } catch (_: Exception) {
            }
            receiverRegistered = false
        }
        panel?.let {
            try {
                windowManager.removeView(it)
            } catch (_: Exception) {
            }
        }
        panel = null
        statusView = null
        if (::windowParams.isInitialized) savePosition()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val CONFIRM_WINDOW_MS = 6_000L
        private const val MAX_QUICK_TEMPLATES = 5
    }
}
