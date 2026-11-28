package cc.ysgl.gl

import org.junit.Assert.assertEquals
import org.junit.Test

class GLTaskPolicyTest {
    @Test
    fun intervalIsClampedToSupportedRange() {
        assertEquals(1, GLTaskPolicy.intervalSeconds(-10, loopMode = false))
        assertEquals(60, GLTaskPolicy.intervalSeconds(99, loopMode = false))
    }

    @Test
    fun loopIntervalNeverFallsBelowThreeSeconds() {
        assertEquals(3, GLTaskPolicy.intervalSeconds(1, loopMode = true))
        assertEquals(8, GLTaskPolicy.intervalSeconds(8, loopMode = true))
    }

    @Test
    fun sendCountIsLimitedAndSingleSendIsAlwaysOne() {
        assertEquals(1, GLTaskPolicy.targetCount(50, loopMode = false, singleSend = true))
        assertEquals(1, GLTaskPolicy.targetCount(0, loopMode = false, singleSend = false))
        assertEquals(100, GLTaskPolicy.targetCount(500, loopMode = false, singleSend = false))
        assertEquals(200, GLTaskPolicy.targetCount(8, loopMode = true, singleSend = false))
    }
}
