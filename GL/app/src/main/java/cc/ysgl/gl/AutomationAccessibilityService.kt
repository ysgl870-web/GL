package cc.ysgl.gl

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Toast
import java.util.ArrayDeque
import java.util.Locale
import kotlin.math.abs

class AutomationAccessibilityService : AccessibilityService() {
    private val handler = Handler(Looper.getMainLooper())

    private var taskRunning = false
    private var paused = false
    private var message = ""
    private var intervalMs = 5_000L
    private var targetCount = 1
    private var sentCount = 0
    private var conversationMarker: String? = null
    private var activeFlow: GLWorkflow? = null
    private var flowStepIndex = 0
    private var flowStartedAt = 0L
    private var flowSendCount = 0
    private var flowPendingDelayMs = 0L
    private var flowNextRunAtUptime = 0L
    private var manualTaskActive = false
    private var manualTaskStartedAt = 0L
    private var manualTaskTitle = "QQ 自动发送"

    private val flowTask = object : Runnable {
        override fun run() = runFlowStep()
    }

    private val sendTask = object : Runnable {
        override fun run() {
            if (!taskRunning || paused) return

            val activeRoot = rootInActiveWindow
            if (!isQqWindow(activeRoot)) {
                stopTask("已离开 QQ，任务已停止")
                return
            }

            if (targetCount > 1) {
                val currentMarker = activeRoot?.let(::getConversationMarker)
                if (currentMarker.isNullOrBlank() || currentMarker != conversationMarker) {
                    stopTask("聊天标题发生变化或无法确认，任务已停止")
                    return
                }
            }

            val failure = sendCurrentMessage()
            if (failure != null) {
                stopTask(failure)
                return
            }

            sentCount++
            publishStatus("已触发第 ${sentCount}/${targetCount} 条发送操作", running = true)
            if (sentCount >= targetCount) {
                stopTask("任务完成：已触发 ${sentCount} 条发送操作")
            } else {
                handler.postDelayed(this, intervalMs)
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        publishStatus("无障碍服务已就绪", running = false)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // The QQ window tree is inspected only while a user-started task is running.
    }

    override fun onInterrupt() {
        stopTask("无障碍服务被系统中断，任务已停止")
    }

    override fun onDestroy() {
        stopTask("辅助服务已关闭")
        if (instance === this) instance = null
        super.onDestroy()
    }

    fun handleAction(action: String) {
        when (action) {
            ACTION_SEND_ONCE -> beginTask(singleSend = true)
            ACTION_FILL_ONLY -> fillOnly()
            ACTION_START_PLAN -> beginTask(singleSend = false)
            ACTION_START_FLOW -> beginFlow()
            ACTION_PAUSE_RESUME -> togglePause()
            ACTION_STOP -> stopTask("发送任务已停止")
            ACTION_CAPTURE_VISIBLE_TEXT -> captureVisibleText()
        }
    }


    private fun captureVisibleText() {
        val root = rootInActiveWindow
        if (!isQqWindow(root)) {
            showToast("请先切回 QQ，并打开需要采集的页面")
            publishStatus("当前窗口不是 QQ，未执行采集", running = taskRunning)
            return
        }

        val queue = ArrayDeque<AccessibilityNodeInfo>()
        val captured = LinkedHashSet<String>()
        queue.add(root!!)
        var scanned = 0
        while (queue.isNotEmpty() && scanned < MAX_CAPTURE_SCAN_NODES &&
            captured.size < MAX_CAPTURE_ITEMS
        ) {
            val node = queue.removeFirst()
            scanned++
            if (node.isVisibleToUser && !node.isEditable && !node.isPassword) {
                val text = node.text?.toString()?.trim().orEmpty()
                if (
                    text.length in 2..MAX_CAPTURE_TEXT &&
                    text.count { it.isLetterOrDigit() } >= 2 &&
                    text !in EXCLUDED_CAPTURE_LABELS
                ) {
                    captured.add(text)
                }
            }
            for (index in 0 until node.childCount) {
                val child = node.getChild(index) ?: continue
                if (child.isVisibleToUser) queue.addLast(child)
            }
        }

        val added = GLDataStore.enqueueCaptureCandidates(
            this,
            captured,
            "QQ当前可见页面"
        )
        val status = if (added > 0) {
            "已采集 " + added + " 条文字，返回 GL 审核后保存"
        } else {
            "没有发现新的可采集文字，或这些内容已在待审核区"
        }
        publishStatus(status, running = taskRunning)
        showToast(status)
    }

    private fun beginTask(singleSend: Boolean) {
        if (taskRunning) {
            showToast("已有发送任务在运行，请先暂停或停止")
            return
        }

        val root = rootInActiveWindow
        if (!isQqWindow(root)) {
            showToast("请先进入 QQ 的目标聊天界面")
            publishStatus("等待进入 QQ 聊天", running = false)
            return
        }

        val prefs = GLPreferences.get(this)
        message = prefs.getString(GLPreferences.KEY_MESSAGE, "")?.trimEnd().orEmpty()
        if (message.isBlank()) {
            showToast("请先在 GL 中填写发送内容")
            publishStatus("未填写发送内容", running = false)
            return
        }

        val loopMode = prefs.getBoolean(GLPreferences.KEY_LOOP, false) && !singleSend
        val configuredInterval = prefs.getInt(GLPreferences.KEY_INTERVAL, 5)
        val configuredCount = prefs.getInt(GLPreferences.KEY_COUNT, 5)

        activeFlow = null
        conversationMarker = null
        intervalMs = GLTaskPolicy.intervalSeconds(configuredInterval, loopMode) * 1_000L
        targetCount = GLTaskPolicy.targetCount(configuredCount, loopMode, singleSend)
        conversationMarker = if (targetCount > 1) root?.let(::getConversationMarker) else null
        if (targetCount > 1 && conversationMarker.isNullOrBlank()) {
            showToast("未能确认当前聊天标题；请先用“发送一次”测试")
            publishStatus("无法确认聊天标题，未启动任务", running = false)
            return
        }

        sentCount = 0
        manualTaskActive = true
        manualTaskStartedAt = System.currentTimeMillis()
        manualTaskTitle = if (singleSend) "QQ 单条发送" else "QQ 批量发送"
        paused = false
        taskRunning = true
        publishStatus(
            if (singleSend) "单条发送已启动"
            else "任务已启动：目标 ${targetCount} 条，间隔 ${intervalMs / 1_000} 秒",
            running = true
        )
        showToast(
            if (singleSend) "正在执行单条发送"
            else "发送任务已开始：最多 ${targetCount} 条"
        )
        handler.removeCallbacks(sendTask)
        handler.post(sendTask)
    }

    private fun togglePause() {
        if (!taskRunning) {
            showToast("当前没有运行中的任务")
            return
        }

        if (!paused && activeFlow != null && flowNextRunAtUptime > 0L) {
            flowPendingDelayMs = (flowNextRunAtUptime - SystemClock.uptimeMillis()).coerceAtLeast(0L)
        }
        handler.removeCallbacks(sendTask)
        handler.removeCallbacks(flowTask)
        paused = !paused
        if (paused) {
            publishStatus("任务已暂停（已触发 ${sentCount}/${targetCount} 条）", running = true)
            showToast("任务已暂停")
            return
        }

        val root = rootInActiveWindow
        val currentMarker = root?.let(::getConversationMarker)
        val sameConversation = if (activeFlow != null || targetCount > 1) {
            !currentMarker.isNullOrBlank() && currentMarker == conversationMarker
        } else {
            true
        }

        if (isQqWindow(root) && sameConversation) {
            publishStatus("任务继续（${sentCount}/${targetCount}）", running = true)
            showToast("继续执行")
            if (activeFlow != null) {
                scheduleFlowStep(flowPendingDelayMs)
            } else {
                handler.postDelayed(sendTask, intervalMs.coerceAtMost(3_000L))
            }
        } else {
            stopTask("当前聊天无法确认，任务已停止")
        }
    }

    private fun beginFlow() {
        if (taskRunning) {
            showToast("已有任务正在运行，请先停止")
            return
        }
        val prefs = GLPreferences.get(this)
        val workflowId = prefs.getString(GLPreferences.KEY_ACTIVE_FLOW_ID, "").orEmpty()
        val workflow = GLAutomationStore.getWorkflow(this, workflowId)
        if (workflow == null) {
            showToast("请先选择一个已保存的自动化流程")
            publishStatus("没有选中的自动化流程", running = false)
            return
        }
        val validation = GLAutomationPolicy.validate(workflow)
        if (validation != null) {
            showToast(validation)
            publishStatus(validation, running = false)
            return
        }

        val root = rootInActiveWindow
        if (!isQqWindow(root)) {
            showToast("请先打开 QQ 并进入目标聊天")
            publishStatus("等待进入 QQ 聊天", running = false)
            return
        }
        val marker = root?.let(::getConversationMarker)
        if (marker.isNullOrBlank()) {
            showToast("无法确认当前聊天标题，流程未启动")
            publishStatus("无法确认聊天对象，流程未启动", running = false)
            return
        }

        activeFlow = workflow
        flowStepIndex = 0
        flowStartedAt = System.currentTimeMillis()
        flowSendCount = 0
        conversationMarker = marker
        targetCount = workflow.steps.count { it.action == GLFlowAction.SEND_TEXT }
        sentCount = 0
        taskRunning = true
        paused = false
        intervalMs = GLAutomationPolicy.MIN_SEND_GAP_SECONDS * 1_000L
        publishStatus("流程已启动：${workflow.name}（${workflow.steps.size} 步）", running = true)
        showToast("流程已启动，请保持当前 QQ 聊天窗口")
        handler.removeCallbacks(flowTask)
        handler.post(flowTask)
    }

    private fun runFlowStep() {
        val workflow = activeFlow ?: return
        flowNextRunAtUptime = 0L
        flowPendingDelayMs = 0L
        if (!taskRunning || paused) return

        val root = rootInActiveWindow
        if (!isQqWindow(root)) {
            stopTask("已离开 QQ，流程已停止")
            return
        }
        val currentMarker = root?.let(::getConversationMarker)
        if (currentMarker.isNullOrBlank() || currentMarker != conversationMarker) {
            stopTask("聊天对象发生变化或无法确认，流程已停止")
            return
        }

        if (flowStepIndex >= workflow.steps.size) {
            stopTask("流程完成：${workflow.name}，已触发 ${flowSendCount} 条发送操作")
            return
        }

        val step = workflow.steps[flowStepIndex]
        val displayIndex = flowStepIndex + 1
        when (step.action) {
            GLFlowAction.WAIT -> {
                flowStepIndex++
                publishStatus("流程第 ${displayIndex}/${workflow.steps.size} 步：等待 ${step.waitSeconds} 秒", running = true)
                scheduleFlowStep(step.waitSeconds * 1_000L)
            }
            GLFlowAction.FILL_TEXT, GLFlowAction.SEND_TEXT -> {
                message = GLAutomationPolicy.expandDynamicText(step.text)
                if (message.isBlank()) {
                    stopTask("流程第 ${displayIndex} 步展开后没有可用文字")
                    return
                }
                val failure = if (step.action == GLFlowAction.FILL_TEXT) {
                    fillCurrentMessageOnly()
                } else {
                    sendCurrentMessage()
                }
                if (failure != null) {
                    stopTask("流程第 ${displayIndex} 步失败：${failure}")
                    return
                }
                if (step.action == GLFlowAction.SEND_TEXT) {
                    flowSendCount++
                    sentCount = flowSendCount
                }
                flowStepIndex++
                val actionLabel = if (step.action == GLFlowAction.FILL_TEXT) "已填入文字" else "已触发发送"
                publishStatus("流程第 ${displayIndex}/${workflow.steps.size} 步：${actionLabel}", running = true)
                val delay = if (step.action == GLFlowAction.SEND_TEXT) {
                    GLAutomationPolicy.MIN_SEND_GAP_SECONDS * 1_000L
                } else {
                    500L
                }
                scheduleFlowStep(delay)
            }
        }
    }

    private fun getConversationMarker(root: AccessibilityNodeInfo): String? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)

        val screenWidth = resources.displayMetrics.widthPixels
        val screenHeight = resources.displayMetrics.heightPixels
        val titleTop = (screenHeight * 0.025f).toInt()
        val titleBottom = (screenHeight * 0.23f).toInt()
        val centerX = screenWidth / 2
        var bestText: String? = null
        var bestScore = Int.MAX_VALUE
        var visited = 0

        val ignored = setOf(
            "返回", "更多", "搜索", "关闭", "语音通话", "视频通话",
            "设置", "QQ", "消息", "联系人", "动态"
        )

        while (queue.isNotEmpty() && visited < MAX_NODES_TO_SCAN) {
            val node = queue.removeFirst()
            visited++

            val bounds = Rect()
            node.getBoundsInScreen(bounds)
            val text = node.text?.toString()?.trim().orEmpty()
            val className = node.className?.toString().orEmpty()
            val isTextWidget = className.contains("TextView", ignoreCase = true) ||
                className.contains("Text", ignoreCase = true)

            if (
                node.isVisibleToUser &&
                isTextWidget &&
                text.length in 2..32 &&
                text !in ignored &&
                !text.matches(Regex("\\d{1,2}:\\d{2}")) &&
                bounds.top >= titleTop &&
                bounds.top <= titleBottom &&
                bounds.width() >= dp(48) &&
                bounds.height() in dp(12)..dp(60)
            ) {
                val score = abs(bounds.centerY() - (screenHeight * 0.11f).toInt()) * 3 +
                    abs(bounds.centerX() - centerX) +
                    abs(bounds.width() - dp(160)) / 8
                if (score < bestScore) {
                    bestScore = score
                    bestText = text
                }
            }

            for (index in 0 until node.childCount) {
                node.getChild(index)?.let(queue::addLast)
            }
        }

        return bestText
    }

    private fun isQqWindow(root: AccessibilityNodeInfo?): Boolean {
        return root?.packageName?.toString() == QQ_PACKAGE
    }

    /**
     * Returns null after an accessibility click has been triggered, otherwise a user-facing
     * reason why the action was rejected. This deliberately avoids clicking a guessed icon.
     */
    private fun fillOnly() {
        message = GLPreferences.get(this)
            .getString(GLPreferences.KEY_MESSAGE, "")
            ?.take(GLDataStore.MAX_TEMPLATE_CONTENT)
            .orEmpty()
        if (message.isBlank()) {
            showToast("请先在 GL 中选择或填写文字")
            publishStatus("没有可填入的文字", running = false)
            return
        }
        val failure = fillCurrentMessageOnly()
        if (failure != null) {
            showToast(failure)
            publishStatus(failure, running = false)
        } else {
            val status = "文字已填入 QQ 输入框，请检查后手动发送"
            publishStatus(status, running = false)
            showToast(status)
        }
    }

    private fun fillCurrentMessageOnly(): String? {
        val root = rootInActiveWindow
        if (!isQqWindow(root)) return "当前窗口不是 QQ，无法填入文字"

        val composer = findComposer(root!!) ?: return "未识别到 QQ 聊天输入框"
        val setText = composer.node.performAction(
            AccessibilityNodeInfo.ACTION_SET_TEXT,
            Bundle().apply {
                putCharSequence(
                    AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                    message
                )
            }
        )
        if (!setText) return "QQ 输入框不接受文本设置"

        val updatedRoot = rootInActiveWindow
        if (!isQqWindow(updatedRoot)) return "设置文字后 QQ 窗口发生变化"
        val refreshedComposer = findComposer(updatedRoot!!)
            ?: return "设置文字后无法重新识别输入框"
        val visibleText = refreshedComposer.node.text?.toString()
        if (visibleText != null && visibleText != message) {
            return "输入框内容校验不一致，请手动检查"
        }
        return null
    }

    private fun sendCurrentMessage(): String? {
        val root = rootInActiveWindow
        if (!isQqWindow(root)) return "当前窗口不是 QQ，已停止"

        val composer = findComposer(root!!) ?: return "未识别到聊天输入框，已停止"
        val inputBounds = Rect(composer.bounds)
        val setText = composer.node.performAction(
            AccessibilityNodeInfo.ACTION_SET_TEXT,
            Bundle().apply {
                putCharSequence(
                    AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                    message
                )
            }
        )
        if (!setText) return "QQ 输入框不接受文本设置，已停止"

        val updatedRoot = rootInActiveWindow
        if (!isQqWindow(updatedRoot)) return "设置文字后 QQ 窗口发生变化，已停止"

        val refreshedComposer = findComposer(updatedRoot!!)
            ?: return "设置文字后无法重新识别输入框，已停止"
        val visibleText = refreshedComposer.node.text?.toString()
        if (visibleText != null && visibleText != message) {
            return "输入框内容校验不一致，未点击发送"
        }

        val sendTarget = findSendTarget(updatedRoot, inputBounds)
            ?: return "没有找到与输入框同一行的明确“发送”控件，文字已保留，请检查后手动发送"

        if (!sendTarget.isEnabled || !sendTarget.isClickable) {
            return "发送控件当前不可用，文字已保留，请检查后手动发送"
        }

        return if (sendTarget.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            null
        } else {
            "QQ 未接受发送按钮点击，文字可能仍留在输入框"
        }
    }

    private data class ComposerCandidate(
        val node: AccessibilityNodeInfo,
        val bounds: Rect,
        val score: Int
    )

    private fun findComposer(root: AccessibilityNodeInfo): ComposerCandidate? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)

        val width = resources.displayMetrics.widthPixels
        val height = resources.displayMetrics.heightPixels
        val minBottom = (height * 0.62f).toInt()
        var best: ComposerCandidate? = null
        var visited = 0

        while (queue.isNotEmpty() && visited < MAX_NODES_TO_SCAN) {
            val node = queue.removeFirst()
            visited++

            if (node.isVisibleToUser && node.isEnabled && node.isEditable) {
                val bounds = Rect()
                node.getBoundsInScreen(bounds)
                val candidateHeight = bounds.height()
                val candidateWidth = bounds.width()

                if (
                    bounds.bottom >= minBottom &&
                    candidateHeight in dp(20)..dp(180) &&
                    candidateWidth >= dp(100) &&
                    candidateWidth <= width
                ) {
                    val bottomDistance = abs(height - bounds.bottom)
                    val widthPenalty = (width - candidateWidth).coerceAtLeast(0) / 8
                    val classPenalty = if (
                        node.className?.toString()?.contains("EditText", true) == true
                    ) 0 else dp(18)
                    val score = bottomDistance + widthPenalty + classPenalty
                    if (best == null || score < best.score) {
                        best = ComposerCandidate(node, bounds, score)
                    }
                }
            }

            for (index in 0 until node.childCount) {
                node.getChild(index)?.let(queue::addLast)
            }
        }

        return best
    }

    private fun findSendTarget(
        root: AccessibilityNodeInfo,
        inputBounds: Rect
    ): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)

        var best: AccessibilityNodeInfo? = null
        var bestScore = Int.MAX_VALUE
        var visited = 0

        while (queue.isNotEmpty() && visited < MAX_NODES_TO_SCAN) {
            val node = queue.removeFirst()
            visited++

            if (node.isVisibleToUser && isExplicitSendControl(node)) {
                val clickable = findPlausibleClickableAncestor(node, inputBounds)
                if (clickable != null) {
                    val bounds = Rect()
                    clickable.getBoundsInScreen(bounds)
                    val score = abs(bounds.centerY() - inputBounds.centerY()) * 4 +
                        abs(bounds.right - inputBounds.right) +
                        abs(bounds.centerX() - inputBounds.centerX()) / 3
                    if (score < bestScore) {
                        bestScore = score
                        best = clickable
                    }
                }
            }

            for (index in 0 until node.childCount) {
                node.getChild(index)?.let(queue::addLast)
            }
        }

        return best
    }

    private fun isExplicitSendControl(node: AccessibilityNodeInfo): Boolean {
        val labels = listOf(
            node.text?.toString().orEmpty(),
            node.contentDescription?.toString().orEmpty()
        )
        if (labels.any(::isSendLabel)) return true

        val viewId = runCatching { node.viewIdResourceName.orEmpty() }
            .getOrDefault("")
            .lowercase(Locale.ROOT)
        return viewId.contains("send") &&
            (viewId.contains("btn") || viewId.contains("button") || viewId.endsWith("_send"))
    }

    private fun isSendLabel(value: String): Boolean {
        val normalized = value.trim().lowercase(Locale.ROOT)
            .replace(Regex("\\s+"), "")
        return normalized in setOf(
            "发送", "发送消息", "send", "sendmessage", "发送(enter)", "发送(回车)"
        ) || (normalized.startsWith("发送") && normalized.length <= 8)
    }

    private fun findPlausibleClickableAncestor(
        start: AccessibilityNodeInfo,
        inputBounds: Rect
    ): AccessibilityNodeInfo? {
        var current: AccessibilityNodeInfo? = start
        var depth = 0
        while (current != null && depth < 6) {
            if (current.isVisibleToUser && current.isEnabled && current.isClickable) {
                val bounds = Rect()
                current.getBoundsInScreen(bounds)
                if (isPlausibleSendBounds(bounds, inputBounds)) return current
            }
            current = current.parent
            depth++
        }
        return null
    }

    private fun isPlausibleSendBounds(bounds: Rect, inputBounds: Rect): Boolean {
        val verticalTolerance = maxOf(dp(72), inputBounds.height() * 2)
        return bounds.width() in dp(24)..dp(180) &&
            bounds.height() in dp(20)..dp(100) &&
            abs(bounds.centerY() - inputBounds.centerY()) <= verticalTolerance &&
            bounds.right >= inputBounds.centerX() &&
            bounds.right >= inputBounds.right - dp(240)
    }

    private fun scheduleFlowStep(delayMs: Long) {
        val delay = delayMs.coerceAtLeast(0L)
        flowPendingDelayMs = delay
        flowNextRunAtUptime = SystemClock.uptimeMillis() + delay
        handler.removeCallbacks(flowTask)
        handler.postDelayed(flowTask, delay)
    }

    private fun stopTask(status: String?) {
        handler.removeCallbacks(sendTask)
        handler.removeCallbacks(flowTask)
        val finishedFlow = activeFlow
        val finalStatus = status ?: "任务已停止"
        if (finishedFlow != null) {
            val success = finalStatus.startsWith("流程完成")
            GLAutomationStore.appendRunRecord(
                this,
                GLRunRecord(
                    workflowId = finishedFlow.id,
                    title = finishedFlow.name,
                    status = if (success) "完成" else "停止",
                    detail = finalStatus,
                    startedAt = flowStartedAt,
                    finishedAt = System.currentTimeMillis()
                )
            )
        }
        activeFlow = null
        flowStepIndex = 0
        flowStartedAt = 0L
        flowSendCount = 0
        flowPendingDelayMs = 0L
        flowNextRunAtUptime = 0L
        if (finishedFlow == null && manualTaskActive) {
            val completed = finalStatus.startsWith("任务完成")
            GLAutomationStore.appendRunRecord(
                this,
                GLRunRecord(
                    title = manualTaskTitle,
                    status = if (completed) "完成" else "停止",
                    detail = finalStatus,
                    startedAt = manualTaskStartedAt,
                    finishedAt = System.currentTimeMillis()
                )
            )
        }
        manualTaskActive = false
        manualTaskStartedAt = 0L
        conversationMarker = null
        taskRunning = false
        paused = false
        publishStatus(finalStatus, running = false)
        if (status != null) showToast(status)
    }

    private fun publishStatus(status: String, running: Boolean) {
        GLPreferences.publishStatus(
            context = this,
            status = status,
            running = running,
            paused = paused,
            sentCount = sentCount,
            targetCount = targetCount
        )
    }

    private fun showToast(message: String) {
        Toast.makeText(applicationContext, message, Toast.LENGTH_SHORT).show()
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    companion object {
        const val QQ_PACKAGE = "com.tencent.mobileqq"
        const val ACTION_SEND_ONCE = "cc.ysgl.gl.action.SEND_ONCE"
        const val ACTION_FILL_ONLY = "cc.ysgl.gl.action.FILL_ONLY"
        const val ACTION_START_PLAN = "cc.ysgl.gl.action.START_PLAN"
        const val ACTION_START_FLOW = "cc.ysgl.gl.action.START_FLOW"
        const val ACTION_PAUSE_RESUME = "cc.ysgl.gl.action.PAUSE_RESUME"
        const val ACTION_STOP = "cc.ysgl.gl.action.STOP"
        const val ACTION_CAPTURE_VISIBLE_TEXT = "cc.ysgl.gl.action.CAPTURE_VISIBLE_TEXT"

        private const val MAX_NODES_TO_SCAN = 2_500
        private const val MAX_CAPTURE_SCAN_NODES = 900
        private const val MAX_CAPTURE_ITEMS = 60
        private const val MAX_CAPTURE_TEXT = 200
        private val EXCLUDED_CAPTURE_LABELS = setOf("发送", "更多", "返回", "关闭", "语音", "表情", "加号", "＋", "消息", "输入消息")

        @Volatile
        private var instance: AutomationAccessibilityService? = null

        fun dispatch(context: android.content.Context, action: String) {
            val service = instance
            if (service == null) {
                Toast.makeText(context, "请先开启 GL 无障碍服务", Toast.LENGTH_SHORT).show()
                GLPreferences.publishStatus(
                    context,
                    "请先开启 GL 无障碍服务",
                    running = false,
                    paused = false,
                    sentCount = 0,
                    targetCount = 0
                )
            } else {
                service.handleAction(action)
            }
        }
    }
}
