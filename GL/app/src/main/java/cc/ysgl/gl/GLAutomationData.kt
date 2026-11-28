package cc.ysgl.gl

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.UUID

enum class GLFlowAction(val value: String, val label: String) {
    FILL_TEXT("fill", "填入文字"),
    SEND_TEXT("send", "发送文字"),
    WAIT("wait", "等待");

    companion object {
        fun from(value: String): GLFlowAction =
            entries.firstOrNull { it.value == value } ?: FILL_TEXT
    }
}

data class GLFlowStep(
    val id: String = UUID.randomUUID().toString(),
    val action: GLFlowAction = GLFlowAction.SEND_TEXT,
    val text: String = "",
    val waitSeconds: Int = 3
)

data class GLWorkflow(
    val id: String,
    val name: String,
    val steps: List<GLFlowStep>,
    val updatedAt: Long = System.currentTimeMillis()
)

data class GLScheduledReminder(
    val id: String,
    val workflowId: String,
    val workflowName: String,
    val scheduledAt: Long,
    val repeatDaily: Boolean = false
)

data class GLRunRecord(
    val id: String = UUID.randomUUID().toString(),
    val workflowId: String = "",
    val title: String,
    val status: String,
    val detail: String,
    val startedAt: Long = System.currentTimeMillis(),
    val finishedAt: Long = System.currentTimeMillis()
)

object GLAutomationPolicy {
    const val MAX_WORKFLOWS = 30
    const val MAX_FLOW_STEPS = 10
    const val MAX_FLOW_SENDS = 20
    const val MAX_FLOW_TEXT_LENGTH = 1_000
    const val MAX_WAIT_SECONDS = 300
    const val MIN_SEND_GAP_SECONDS = 3
    private val scheduleFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

    fun validate(workflow: GLWorkflow): String? {
        if (workflow.name.isBlank()) return "请填写流程名称"
        if (workflow.name.length > 32) return "流程名称最多 32 个字符"
        if (workflow.steps.isEmpty()) return "至少添加一个流程步骤"
        if (workflow.steps.size > MAX_FLOW_STEPS) return "每个流程最多 ${MAX_FLOW_STEPS} 个步骤"

        val sends = workflow.steps.count { it.action == GLFlowAction.SEND_TEXT }
        if (sends > MAX_FLOW_SENDS) return "发送步骤超过上限"

        workflow.steps.forEachIndexed { index, step ->
            when (step.action) {
                GLFlowAction.FILL_TEXT, GLFlowAction.SEND_TEXT -> {
                    if (step.text.isBlank()) return "第 ${index + 1} 步文字内容不能为空"
                    if (step.text.length > MAX_FLOW_TEXT_LENGTH) return "第 ${index + 1} 步文字超过长度上限"
                }
                GLFlowAction.WAIT -> {
                    if (step.waitSeconds !in 1..MAX_WAIT_SECONDS) {
                        return "第 ${index + 1} 步等待时间须为 1–${MAX_WAIT_SECONDS} 秒"
                    }
                }
            }
        }

        var previousSendIndex = -1
        workflow.steps.forEachIndexed { index, step ->
            if (step.action == GLFlowAction.SEND_TEXT) {
                if (previousSendIndex >= 0) {
                    val gap = workflow.steps.subList(previousSendIndex + 1, index)
                        .filter { it.action == GLFlowAction.WAIT }
                        .sumOf { it.waitSeconds }
                    if (gap < MIN_SEND_GAP_SECONDS) {
                        return "连续发送步骤之间至少安排 ${MIN_SEND_GAP_SECONDS} 秒等待"
                    }
                }
                previousSendIndex = index
            }
        }
        return null
    }

    fun expandDynamicText(
        input: String,
        now: LocalDateTime = LocalDateTime.now()
    ): String {
        val date = now.format(DateTimeFormatter.ofPattern("yyyy-MM-dd"))
        val time = now.format(DateTimeFormatter.ofPattern("HH:mm"))
        val dateTime = now.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))
        val weekday = listOf("星期一", "星期二", "星期三", "星期四", "星期五", "星期六", "星期日")[
            now.dayOfWeek.value - 1
        ]
        return input
            .replace("{date}", date)
            .replace("{time}", time)
            .replace("{datetime}", dateTime)
            .replace("{weekday}", weekday)
            .replace("{year}", now.year.toString())
            .replace("{month}", "%02d".format(now.monthValue))
            .replace("{day}", "%02d".format(now.dayOfMonth))
            .replace("{hour}", "%02d".format(now.hour))
            .replace("{minute}", "%02d".format(now.minute))
    }

    fun parseSchedule(
        value: String,
        now: LocalDateTime = LocalDateTime.now()
    ): LocalDateTime? {
        val parsed = runCatching {
            LocalDateTime.parse(value.trim(), scheduleFormatter)
        }.getOrNull() ?: return null
        val earliest = now.plusMinutes(2)
        val latest = now.plusDays(30)
        return parsed.takeIf { !it.isBefore(earliest) && !it.isAfter(latest) }
    }
}

object GLAutomationStore {
    private const val KEY_WORKFLOWS = "gl_workflows_v1"
    private const val KEY_SCHEDULES = "gl_schedules_v1"
    private const val KEY_RUN_HISTORY = "gl_run_history_v1"
    const val MAX_SCHEDULES = 30
    const val MAX_HISTORY = 100

    fun getWorkflows(context: Context): List<GLWorkflow> {
        val raw = GLPreferences.get(context).getString(KEY_WORKFLOWS, "[]") ?: "[]"
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: continue
                    val id = item.optString("id").takeIf { it.isNotBlank() } ?: continue
                    val name = item.optString("name").take(32)
                    val stepsJson = item.optJSONArray("steps") ?: JSONArray()
                    val steps = buildList {
                        for (s in 0 until stepsJson.length()) {
                            val step = stepsJson.optJSONObject(s) ?: continue
                            add(
                                GLFlowStep(
                                    id = step.optString("id").ifBlank { UUID.randomUUID().toString() },
                                    action = GLFlowAction.from(step.optString("action")),
                                    text = step.optString("text").take(GLAutomationPolicy.MAX_FLOW_TEXT_LENGTH),
                                    waitSeconds = step.optInt("waitSeconds", 3)
                                        .coerceIn(1, GLAutomationPolicy.MAX_WAIT_SECONDS)
                                )
                            )
                        }
                    }
                    if (name.isNotBlank() && steps.isNotEmpty()) {
                        add(GLWorkflow(id, name, steps, item.optLong("updatedAt", 0L)))
                    }
                }
            }.sortedByDescending { it.updatedAt }
        }.getOrDefault(emptyList())
    }

    fun getWorkflow(context: Context, id: String): GLWorkflow? =
        getWorkflows(context).firstOrNull { it.id == id }

    fun saveWorkflow(context: Context, workflow: GLWorkflow): Boolean {
        if (GLAutomationPolicy.validate(workflow) != null) return false
        val items = getWorkflows(context).toMutableList()
        val index = items.indexOfFirst { it.id == workflow.id }
        if (index < 0 && items.size >= GLAutomationPolicy.MAX_WORKFLOWS) return false
        val safe = workflow.copy(
            name = workflow.name.trim().take(32),
            steps = workflow.steps.take(GLAutomationPolicy.MAX_FLOW_STEPS).map { step ->
                step.copy(
                    text = step.text.take(GLAutomationPolicy.MAX_FLOW_TEXT_LENGTH),
                    waitSeconds = step.waitSeconds.coerceIn(1, GLAutomationPolicy.MAX_WAIT_SECONDS)
                )
            },
            updatedAt = System.currentTimeMillis()
        )
        if (index >= 0) items[index] = safe else items.add(safe)
        return persistWorkflows(context, items)
    }

    fun createWorkflow(name: String): GLWorkflow =
        GLWorkflow(
            id = UUID.randomUUID().toString(),
            name = name.trim().take(32),
            steps = listOf(GLFlowStep(action = GLFlowAction.SEND_TEXT, text = ""))
        )

    fun deleteWorkflow(context: Context, id: String): Boolean =
        persistWorkflows(context, getWorkflows(context).filterNot { it.id == id })

    private fun persistWorkflows(context: Context, items: List<GLWorkflow>): Boolean {
        val array = JSONArray()
        items.take(GLAutomationPolicy.MAX_WORKFLOWS).forEach { workflow ->
            val steps = JSONArray()
            workflow.steps.take(GLAutomationPolicy.MAX_FLOW_STEPS).forEach { step ->
                steps.put(
                    JSONObject()
                        .put("id", step.id)
                        .put("action", step.action.value)
                        .put("text", step.text)
                        .put("waitSeconds", step.waitSeconds)
                )
            }
            array.put(
                JSONObject()
                    .put("id", workflow.id)
                    .put("name", workflow.name)
                    .put("updatedAt", workflow.updatedAt)
                    .put("steps", steps)
            )
        }
        return GLPreferences.get(context).edit().putString(KEY_WORKFLOWS, array.toString()).commit()
    }

    fun getSchedules(context: Context): List<GLScheduledReminder> {
        val raw = GLPreferences.get(context).getString(KEY_SCHEDULES, "[]") ?: "[]"
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: continue
                    val id = item.optString("id").takeIf { it.isNotBlank() } ?: continue
                    val workflowId = item.optString("workflowId").takeIf { it.isNotBlank() } ?: continue
                    add(
                        GLScheduledReminder(
                            id = id,
                            workflowId = workflowId,
                            workflowName = item.optString("workflowName").take(32),
                            scheduledAt = item.optLong("scheduledAt", 0L),
                            repeatDaily = item.optBoolean("repeatDaily", false)
                        )
                    )
                }
            }.sortedBy { it.scheduledAt }
        }.getOrDefault(emptyList())
    }

    fun saveSchedule(context: Context, reminder: GLScheduledReminder): Boolean {
        val items = getSchedules(context).toMutableList()
        if (!items.any { it.id == reminder.id } && items.size >= MAX_SCHEDULES) return false
        items.removeAll { it.id == reminder.id }
        items.add(reminder)
        val array = JSONArray()
        items.take(MAX_SCHEDULES).forEach { item ->
            array.put(
                JSONObject()
                    .put("id", item.id)
                    .put("workflowId", item.workflowId)
                    .put("workflowName", item.workflowName)
                    .put("scheduledAt", item.scheduledAt)
                    .put("repeatDaily", item.repeatDaily)
            )
        }
        return GLPreferences.get(context).edit().putString(KEY_SCHEDULES, array.toString()).commit()
    }

    fun deleteSchedule(context: Context, id: String): Boolean {
        val array = JSONArray()
        getSchedules(context).filterNot { it.id == id }.forEach { item ->
            array.put(
                JSONObject()
                    .put("id", item.id)
                    .put("workflowId", item.workflowId)
                    .put("workflowName", item.workflowName)
                    .put("scheduledAt", item.scheduledAt)
                    .put("repeatDaily", item.repeatDaily)
            )
        }
        return GLPreferences.get(context).edit().putString(KEY_SCHEDULES, array.toString()).commit()
    }

    fun appendRunRecord(context: Context, record: GLRunRecord) {
        val items = getRunHistory(context).toMutableList()
        items.add(0, record)
        val array = JSONArray()
        items.take(MAX_HISTORY).forEach { item ->
            array.put(
                JSONObject()
                    .put("id", item.id)
                    .put("workflowId", item.workflowId)
                    .put("title", item.title)
                    .put("status", item.status)
                    .put("detail", item.detail.take(300))
                    .put("startedAt", item.startedAt)
                    .put("finishedAt", item.finishedAt)
            )
        }
        GLPreferences.get(context).edit().putString(KEY_RUN_HISTORY, array.toString()).apply()
    }

    fun getRunHistory(context: Context): List<GLRunRecord> {
        val raw = GLPreferences.get(context).getString(KEY_RUN_HISTORY, "[]") ?: "[]"
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: continue
                    add(
                        GLRunRecord(
                            id = item.optString("id"),
                            workflowId = item.optString("workflowId"),
                            title = item.optString("title").take(64),
                            status = item.optString("status").take(16),
                            detail = item.optString("detail").take(300),
                            startedAt = item.optLong("startedAt", 0L),
                            finishedAt = item.optLong("finishedAt", 0L)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun clearRunHistory(context: Context) {
        GLPreferences.get(context).edit().remove(KEY_RUN_HISTORY).apply()
    }
}
