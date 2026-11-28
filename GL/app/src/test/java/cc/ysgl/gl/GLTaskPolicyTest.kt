package cc.ysgl.gl

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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

    @Test
    fun templateRequiresTitleAndContentAndAppliesLimits() {
        assertNull(GLDataStore.createTemplate(" ", "日常", "正文"))
        assertNull(GLDataStore.createTemplate("标题", "日常", "   "))

        val template = GLDataStore.createTemplate(
            title = "  标题  ",
            category = "自定义分类名称超过限制长度",
            content = "字".repeat(1_200),
            now = 123L
        )
        assertNotNull(template)
        assertEquals("标题", template?.title)
        assertEquals(GLDataStore.MAX_CATEGORY_LENGTH, template?.category?.length)
        assertEquals(GLDataStore.MAX_TEMPLATE_CONTENT, template?.content?.length)
        assertEquals(123L, template?.createdAt)
    }

    @Test
    fun presetValuesAreBounded() {
        assertNull(GLDataStore.createPreset(" ", 5, 5, false))
        val preset = GLDataStore.createPreset(
            name = "我的预设",
            intervalSeconds = 0,
            sendCount = 500,
            loopMode = true,
            now = 456L
        )
        assertNotNull(preset)
        assertEquals(1, preset?.intervalSeconds)
        assertEquals(100, preset?.sendCount)
        assertEquals(true, preset?.loopMode)
        assertEquals(456L, preset?.updatedAt)
    }

    @Test
    fun templateAndPresetLimitsAreFinite() {
        assertEquals(100, GLDataStore.MAX_TEMPLATES)
        assertEquals(30, GLDataStore.MAX_PRESETS)
        assertFalse(GLDataStore.MAX_TEMPLATE_CONTENT > 10_000)
    }
}
