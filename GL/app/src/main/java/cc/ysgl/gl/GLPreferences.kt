package cc.ysgl.gl

import android.content.Context
import android.content.Intent

object GLPreferences {
    const val FILE_NAME = "gl_settings"
    const val KEY_MESSAGE = "message"
    const val KEY_INTERVAL = "interval_seconds"
    const val KEY_COUNT = "send_count"
    const val KEY_LOOP = "loop_mode"
    const val KEY_ACTIVE_FLOW_ID = "active_flow_id"
    const val KEY_STATUS = "task_status"
    const val KEY_RUNNING = "task_running"
    const val KEY_PAUSED = "task_paused"
    const val KEY_SENT_COUNT = "task_sent_count"
    const val KEY_TARGET_COUNT = "task_target_count"
    const val KEY_FLOAT_X = "float_x"
    const val KEY_FLOAT_Y = "float_y"

    const val MAX_SINGLE_SENDS = 100
    const val MAX_SESSION_SENDS = 200
    const val ACTION_STATUS_CHANGED = "cc.ysgl.gl.action.STATUS_CHANGED"

    fun get(context: Context) =
        context.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)

    fun publishStatus(
        context: Context,
        status: String,
        running: Boolean,
        paused: Boolean,
        sentCount: Int,
        targetCount: Int
    ) {
        get(context).edit()
            .putString(KEY_STATUS, status)
            .putBoolean(KEY_RUNNING, running)
            .putBoolean(KEY_PAUSED, paused)
            .putInt(KEY_SENT_COUNT, sentCount)
            .putInt(KEY_TARGET_COUNT, targetCount)
            .apply()

        context.sendBroadcast(
            Intent(ACTION_STATUS_CHANGED).setPackage(context.packageName)
        )
    }
}
