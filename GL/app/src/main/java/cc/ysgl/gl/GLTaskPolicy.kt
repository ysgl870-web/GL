package cc.ysgl.gl

object GLTaskPolicy {
    fun intervalSeconds(configuredSeconds: Int, loopMode: Boolean): Int {
        val safe = configuredSeconds.coerceIn(1, 60)
        return if (loopMode) maxOf(safe, 3) else safe
    }

    fun targetCount(configuredCount: Int, loopMode: Boolean, singleSend: Boolean): Int {
        return when {
            singleSend -> 1
            loopMode -> GLPreferences.MAX_SESSION_SENDS
            else -> configuredCount.coerceIn(1, GLPreferences.MAX_SINGLE_SENDS)
        }
    }
}
