package cc.ysgl.gl

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Toast
import java.util.ArrayDeque

class AutomationAccessibilityService : AccessibilityService() {
    private val handler = Handler(Looper.getMainLooper())
    private var taskRunning = false
    private var paused = false
    private var message = ""
    private var intervalMs = 5_000L
    private var targetCount = 1
    private var sentCount = 0
    private var conversationMarker: String? = null

    private val sendTask = object : Runnable {
        override fun run() {
            if (!taskRunning || paused) return

            val activeRoot = rootInActiveWindow
            if (activeRoot == null || activeRoot.packageName?.toString() != QQ_PACKAGE) {
                stopTask("已离开 QQ 聊天界面，任务已停止")
                return
            }
            if (targetCount > 1 && getConversationMarker(activeRoot) != conversationMarker) {
                stopTask("检测到聊天对象可能已切换，任务已停止")
                return
            }

            if (!sendCurrentMessage()) {
                stopTask("未能识别 QQ 聊天输入框或“发送”按钮，任务已停止")
                return
            }

            sentCount++
            if (sentCount >= targetCount) {
                stopTask("发送完成：$sentCount 条")
            } else {
                handler.postDelayed(this, intervalMs)
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // The service reads the active QQ window only when the user starts a task.
    }

    override fun onInterrupt() {
        stopTask(null)
    }

    override fun onDestroy() {
        stopTask(null)
        if (instance === this) instance = null
        super.onDestroy()
    }

    fun handleAction(action: String) {
        when (action) {
            ACTION_SEND_ONCE -> beginTask(singleSend = true)
            ACTION_START_PLAN -> beginTask(singleSend = false)
            ACTION_PAUSE_RESUME -> togglePause()
            ACTION_STOP -> stopTask("发送任务已停止")
        }
    }

    private fun beginTask(singleSend: Boolean) {
        val root = rootInActiveWindow
        if (root == null || root.packageName?.toString() != QQ_PACKAGE) {
            showToast("请先进入 QQ 的目标聊天界面")
            return
        }

        val prefs = GLPreferences.get(this)
        message = prefs.getString(GLPreferences.KEY_MESSAGE, "")?.trimEnd().orEmpty()
        if (message.isBlank()) {
            showToast("请先在 GL 中填写发送内容")
            return
        }

        val loopMode = prefs.getBoolean(GLPreferences.KEY_LOOP, false) && !singleSend
        val configuredInterval = prefs.getInt(GLPreferences.KEY_INTERVAL, 5).coerceIn(1, 60)
        intervalMs = if (loopMode) maxOf(configuredInterval, 3) * 1_000L
        else configuredInterval * 1_000L

        targetCount = when {
            singleSend -> 1
            loopMode -> GLPreferences.MAX_SESSION_SENDS
            else -> prefs.getInt(GLPreferences.KEY_COUNT, 5).coerceIn(1, 100)
        }
        conversationMarker = if (targetCount > 1) getConversationMarker(root) else null
        if (targetCount > 1 && conversationMarker.isNullOrBlank()) {
            showToast("未能识别当前聊天标题；为避免误发，请先使用“发送一次”")
            return
        }

        handler.removeCallbacks(sendTask)
        taskRunning = true
        paused = false
        sentCount = 0
        showToast(
            if (singleSend) "正在发送一次"
            else if (loopMode) "循环任务已开始（最多 ${GLPreferences.MAX_SESSION_SENDS} 条）"
            else "发送任务已开始：${targetCount} 条"
        )
        handler.post(sendTask)
    }

    private fun togglePause() {
        if (!taskRunning) {
            showToast("当前没有运行中的任务")
            return
        }
        paused = !paused
        handler.removeCallbacks(sendTask)
        if (paused) {
            showToast("发送已暂停")
        } else if (isQqChatForeground() &&
            (targetCount <= 1 || rootInActiveWindow?.let(::getConversationMarker) == conversationMarker)
        ) {
            showToast("继续发送")
            handler.postDelayed(sendTask, intervalMs)
        } else {
            stopTask("当前不在 QQ 聊天界面，任务已停止")
        }
    }

    private fun getConversationMarker(root: AccessibilityNodeInfo): String? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        var bestText: String? = null
        var bestScore = Int.MAX_VALUE
        val screenWidth = resources.displayMetrics.widthPixels
        val screenHeight = resources.displayMetrics.heightPixels
        val centerX = screenWidth / 2
        val titleY = (screenHeight * 0.12f).toInt()
        val topLimit = (screenHeight * 0.24f).toInt()
        val ignoredLabels = setOf("返回", "更多", "QQ", "搜索", "关闭", "语音通话", "视频通话")

        while (queue.isNotEmpty() && visited < MAX_NODES_TO_SCAN) {
            val node = queue.removeFirst()
            visited++
            val bounds = Rect()
            node.getBoundsInScreen(bounds)
            if (node.isVisibleToUser && bounds.bottom > 0 && bounds.top < topLimit) {
                val candidate = (node.text ?: node.contentDescription)?.toString()?.trim().orEmpty()
                val isClock = candidate.matches(Regex("\\d{1,2}:\\d{2}"))
                if (candidate.length in 2..40 && !isClock && candidate !in ignoredLabels) {
                    val score = kotlin.math.abs(bounds.centerX() - centerX) +
                        kotlin.math.abs(bounds.centerY() - titleY) * 2
                    if (score < bestScore) {
                        bestScore = score
                        bestText = candidate
                    }
                }
            }
            for (index in 0 until node.childCount) {
                node.getChild(index)?.let(queue::addLast)
            }
        }
        return bestText
    }

    private fun isQqChatForeground(): Boolean {
        return rootInActiveWindow?.packageName?.toString() == QQ_PACKAGE
    }

    private fun sendCurrentMessage(): Boolean {
        val root = rootInActiveWindow ?: return false
        if (root.packageName?.toString() != QQ_PACKAGE) return false

        val input = findEditableNode(root) ?: return false
        val inputBounds = Rect().also(input::getBoundsInScreen)
        val arguments = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, message)
        }
        val textSet = input.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, arguments)
        if (!textSet) return false

        // Re-read the window after setting the text: QQ may update the send control state.
        val updatedRoot = rootInActiveWindow ?: return false
        if (updatedRoot.packageName?.toString() != QQ_PACKAGE) return false
        val sendButton = findSendButton(updatedRoot, inputBounds) ?: return false
        return sendButton.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    private fun findEditableNode(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        var best: AccessibilityNodeInfo? = null
        var bestBottom = Int.MIN_VALUE
        while (queue.isNotEmpty() && visited < MAX_NODES_TO_SCAN) {
            val node = queue.removeFirst()
            visited++
            if (node.isVisibleToUser && node.isEnabled && node.isEditable) {
                val bounds = Rect()
                node.getBoundsInScreen(bounds)
                // In a chat window the composer is normally the lowest editable control.
                if (bounds.bottom > bestBottom) {
                    best = node
                    bestBottom = bounds.bottom
                }
            }
            for (index in 0 until node.childCount) {
                node.getChild(index)?.let(queue::addLast)
            }
        }
        return best
    }

    private fun findSendButton(
        root: AccessibilityNodeInfo,
        inputBounds: Rect
    ): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        var best: AccessibilityNodeInfo? = null
        var bestDistance = Int.MAX_VALUE
        val inputCenterY = inputBounds.centerY()
        while (queue.isNotEmpty() && visited < MAX_NODES_TO_SCAN) {
            val node = queue.removeFirst()
            visited++
            val nodeBounds = Rect()
            node.getBoundsInScreen(nodeBounds)
            val distanceFromComposer = kotlin.math.abs(nodeBounds.centerY() - inputCenterY)
            val composerRowTolerance = (260 * resources.displayMetrics.density).toInt()
            // Only inspect labels close to the composer; chat-history text is not needed.
            if (node.isVisibleToUser && distanceFromComposer <= composerRowTolerance) {
                val text = node.text?.toString()?.trim().orEmpty()
                val description = node.contentDescription?.toString()?.trim().orEmpty()
                if (text == SEND_LABEL || description == SEND_LABEL) {
                    val clickable = findClickableAncestor(node)
                    if (clickable != null) {
                        val bounds = Rect()
                        clickable.getBoundsInScreen(bounds)
                        val distance = kotlin.math.abs(bounds.centerY() - inputCenterY)
                        if (distance < bestDistance) {
                            best = clickable
                            bestDistance = distance
                        }
                    }
                }
            }
            for (index in 0 until node.childCount) {
                node.getChild(index)?.let(queue::addLast)
            }
        }
        return best
    }

    private fun findClickableAncestor(start: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var current: AccessibilityNodeInfo? = start
        var depth = 0
        while (current != null && depth < 6) {
            if (current.isVisibleToUser && current.isEnabled && current.isClickable) return current
            current = current.parent
            depth++
        }
        return null
    }

    private fun stopTask(message: String?) {
        handler.removeCallbacks(sendTask)
        val wasRunning = taskRunning
        taskRunning = false
        paused = false
        if (message != null && (wasRunning || message.contains("停止"))) showToast(message)
    }

    private fun showToast(message: String) {
        Toast.makeText(applicationContext, message, Toast.LENGTH_SHORT).show()
    }

    companion object {
        const val QQ_PACKAGE = "com.tencent.mobileqq"
        const val ACTION_SEND_ONCE = "cc.ysgl.gl.action.SEND_ONCE"
        const val ACTION_START_PLAN = "cc.ysgl.gl.action.START_PLAN"
        const val ACTION_PAUSE_RESUME = "cc.ysgl.gl.action.PAUSE_RESUME"
        const val ACTION_STOP = "cc.ysgl.gl.action.STOP"
        private const val SEND_LABEL = "发送"
        private const val MAX_NODES_TO_SCAN = 1_500

        @Volatile
        private var instance: AutomationAccessibilityService? = null

        fun dispatch(context: android.content.Context, action: String) {
            val service = instance
            if (service == null) {
                Toast.makeText(context, "请先开启 GL 无障碍服务", Toast.LENGTH_SHORT).show()
            } else {
                service.handleAction(action)
            }
        }
    }
}
