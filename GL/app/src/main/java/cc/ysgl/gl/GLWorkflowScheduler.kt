package cc.ysgl.gl

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.ListenableWorker.Result as WorkerResult
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.util.UUID
import java.util.concurrent.TimeUnit

data class GLScheduleResult(
    val reminder: GLScheduledReminder? = null,
    val error: String? = null
)

object GLWorkflowScheduler {
    fun schedule(
        context: Context,
        workflow: GLWorkflow,
        scheduledAtMillis: Long,
        repeatDaily: Boolean = false
    ): GLScheduleResult {
        val now = System.currentTimeMillis()
        val delay = scheduledAtMillis - now
        if (delay < TimeUnit.MINUTES.toMillis(2)) {
            return GLScheduleResult(error = "提醒时间至少需要在 2 分钟后")
        }
        if (delay > TimeUnit.DAYS.toMillis(30)) {
            return GLScheduleResult(error = "提醒时间不能超过 30 天")
        }
        if (GLAutomationStore.getSchedules(context).size >= GLAutomationStore.MAX_SCHEDULES) {
            return GLScheduleResult(error = "最多保存 30 个提醒")
        }

        val reminder = GLScheduledReminder(
            id = UUID.randomUUID().toString(),
            workflowId = workflow.id,
            workflowName = workflow.name,
            scheduledAt = scheduledAtMillis,
            repeatDaily = repeatDaily
        )
        val input = Data.Builder()
            .putString(KEY_REMINDER_ID, reminder.id)
            .putString(KEY_WORKFLOW_ID, workflow.id)
            .putString(KEY_WORKFLOW_NAME, workflow.name)
            .putBoolean(KEY_REPEAT_DAILY, repeatDaily)
            .build()

        return try {
            if (repeatDaily) {
                val request = PeriodicWorkRequestBuilder<GLWorkflowReminderWorker>(
                    24,
                    TimeUnit.HOURS
                )
                    .setInitialDelay(delay, TimeUnit.MILLISECONDS)
                    .setInputData(input)
                    .addTag(TAG)
                    .build()
                if (!GLAutomationStore.saveSchedule(context, reminder)) {
                    return GLScheduleResult(error = "保存提醒失败")
                }
                WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                    workName(reminder.id),
                    ExistingPeriodicWorkPolicy.REPLACE,
                    request
                )
            } else {
                val request = OneTimeWorkRequestBuilder<GLWorkflowReminderWorker>()
                    .setInitialDelay(delay, TimeUnit.MILLISECONDS)
                    .setInputData(input)
                    .addTag(TAG)
                    .build()
                if (!GLAutomationStore.saveSchedule(context, reminder)) {
                    return kotlin.Result.failure(IllegalStateException("保存提醒失败"))
                }
                WorkManager.getInstance(context).enqueueUniqueWork(
                    workName(reminder.id),
                    ExistingWorkPolicy.REPLACE,
                    request
                )
            }
            GLScheduleResult(reminder = reminder)
        } catch (error: Exception) {
            GLAutomationStore.deleteSchedule(context, reminder.id)
            GLScheduleResult(error = error.message ?: "创建提醒失败")
        }
    }

    fun cancel(context: Context, reminder: GLScheduledReminder) {
        WorkManager.getInstance(context).cancelUniqueWork(workName(reminder.id))
        GLAutomationStore.deleteSchedule(context, reminder.id)
    }

    private fun workName(id: String) = "gl-workflow-reminder-$id"

    internal const val KEY_REMINDER_ID = "reminder_id"
    internal const val KEY_WORKFLOW_ID = "workflow_id"
    internal const val KEY_WORKFLOW_NAME = "workflow_name"
    internal const val KEY_REPEAT_DAILY = "repeat_daily"
    private const val TAG = "gl-workflow-reminder"
}

class GLWorkflowReminderWorker(
    appContext: Context,
    params: WorkerParameters
) : Worker(appContext, params) {

    override fun doWork(): WorkerResult {
        val reminderId = inputData.getString(GLWorkflowScheduler.KEY_REMINDER_ID).orEmpty()
        val workflowId = inputData.getString(GLWorkflowScheduler.KEY_WORKFLOW_ID).orEmpty()
        val workflowName = inputData.getString(GLWorkflowScheduler.KEY_WORKFLOW_NAME)
            ?.take(32).orEmpty()
        val repeatDaily = inputData.getBoolean(GLWorkflowScheduler.KEY_REPEAT_DAILY, false)
        if (workflowId.isBlank() || workflowName.isBlank()) return WorkerResult.failure()

        createNotificationChannel()
        val openIntent = Intent(applicationContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(MainActivity.EXTRA_OPEN_WORKFLOW_ID, workflowId)
        }
        val pendingIntent = PendingIntent.getActivity(
            applicationContext,
            reminderId.hashCode(),
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val repeatText = if (repeatDaily) "（每日提醒）" else ""
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle("GL 流程提醒")
            .setContentText("“$workflowName”已到提醒时间$repeatText")
            .setStyle(
                NotificationCompat.BigTextStyle().bigText(
                    "流程“$workflowName”已到提醒时间。请打开 GL，确认当前 QQ 聊天对象和流程内容，再手动启动。GL 不会在后台自动发送消息。"
                )
            )
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()

        try {
            NotificationManagerCompat.from(applicationContext)
                .notify(reminderId.hashCode(), notification)
        } catch (_: SecurityException) {
            // Notification permission may have been denied or revoked.
        }

        if (!repeatDaily) GLAutomationStore.deleteSchedule(applicationContext, reminderId)
        GLAutomationStore.appendRunRecord(
            applicationContext,
            GLRunRecord(
                workflowId = workflowId,
                title = workflowName,
                status = "提醒",
                detail = if (repeatDaily) {
                    "每日定时提醒已触发；需要用户打开 GL 并手动确认启动。"
                } else {
                    "定时提醒已触发；需要用户打开 GL 并手动确认启动。"
                },
                startedAt = System.currentTimeMillis(),
                finishedAt = System.currentTimeMillis()
            )
        )
        return WorkerResult.success()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "GL 流程提醒",
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply {
                    description = "提醒你打开 GL 并检查后启动预设流程"
                }
            )
        }
    }

    companion object {
        private const val CHANNEL_ID = "gl_workflow_reminders"
    }
}
