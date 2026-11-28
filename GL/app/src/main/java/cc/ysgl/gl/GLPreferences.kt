package cc.ysgl.gl

import android.content.Context

object GLPreferences {
    const val FILE_NAME = "gl_settings"
    const val KEY_MESSAGE = "message"
    const val KEY_INTERVAL = "interval_seconds"
    const val KEY_COUNT = "send_count"
    const val KEY_LOOP = "loop_mode"
    const val MAX_SESSION_SENDS = 200

    fun get(context: Context) =
        context.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)
}
