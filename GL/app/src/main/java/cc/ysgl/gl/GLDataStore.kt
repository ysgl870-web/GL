package cc.ysgl.gl

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class GLTemplate(
    val id: String,
    val title: String,
    val category: String,
    val content: String,
    val favorite: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

data class GLTaskPreset(
    val id: String,
    val name: String,
    val intervalSeconds: Int,
    val sendCount: Int,
    val loopMode: Boolean,
    val updatedAt: Long = System.currentTimeMillis()
)

object GLDataStore {
    const val MAX_TEMPLATES = 100
    const val MAX_PRESETS = 30
    const val MAX_TEMPLATE_TITLE = 36
    const val MAX_CATEGORY_LENGTH = 20
    const val MAX_TEMPLATE_CONTENT = 1_000
    const val MAX_PRESET_NAME = 28

    private const val KEY_TEMPLATES = "gl_templates_v1"
    private const val KEY_TASK_PRESETS = "gl_task_presets_v1"

    val defaultCategories = listOf("日常", "工作", "游戏", "通知", "其他")

    fun createTemplate(
        title: String,
        category: String,
        content: String,
        now: Long = System.currentTimeMillis()
    ): GLTemplate? {
        val safeTitle = title.trim().take(MAX_TEMPLATE_TITLE)
        val safeCategory = category.trim().take(MAX_CATEGORY_LENGTH).ifBlank { "其他" }
        val safeContent = content.take(MAX_TEMPLATE_CONTENT)
        if (safeTitle.isBlank() || safeContent.isBlank()) return null
        return GLTemplate(
            id = UUID.randomUUID().toString(),
            title = safeTitle,
            category = safeCategory,
            content = safeContent,
            createdAt = now,
            updatedAt = now
        )
    }

    fun createPreset(
        name: String,
        intervalSeconds: Int,
        sendCount: Int,
        loopMode: Boolean,
        now: Long = System.currentTimeMillis()
    ): GLTaskPreset? {
        val safeName = name.trim().take(MAX_PRESET_NAME)
        if (safeName.isBlank()) return null
        return GLTaskPreset(
            id = UUID.randomUUID().toString(),
            name = safeName,
            intervalSeconds = intervalSeconds.coerceIn(1, 60),
            sendCount = sendCount.coerceIn(1, GLPreferences.MAX_SINGLE_SENDS),
            loopMode = loopMode,
            updatedAt = now
        )
    }

    fun getTemplates(context: Context): List<GLTemplate> {
        val raw = GLPreferences.get(context).getString(KEY_TEMPLATES, "[]") ?: "[]"
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: continue
                    val id = item.optString("id").takeIf { it.isNotBlank() } ?: continue
                    val title = item.optString("title").take(MAX_TEMPLATE_TITLE)
                    val content = item.optString("content").take(MAX_TEMPLATE_CONTENT)
                    if (title.isBlank() || content.isBlank()) continue
                    add(
                        GLTemplate(
                            id = id,
                            title = title,
                            category = item.optString("category", "其他")
                                .take(MAX_CATEGORY_LENGTH).ifBlank { "其他" },
                            content = content,
                            favorite = item.optBoolean("favorite", false),
                            createdAt = item.optLong("createdAt", 0L),
                            updatedAt = item.optLong("updatedAt", 0L)
                        )
                    )
                }
            }.sortedWith(compareByDescending<GLTemplate> { it.favorite }.thenByDescending { it.updatedAt })
        }.getOrDefault(emptyList())
    }

    fun saveTemplate(context: Context, template: GLTemplate): Boolean {
        val existing = getTemplates(context).toMutableList()
        val index = existing.indexOfFirst { it.id == template.id }
        if (index < 0 && existing.size >= MAX_TEMPLATES) return false

        val safe = template.copy(
            title = template.title.trim().take(MAX_TEMPLATE_TITLE),
            category = template.category.trim().take(MAX_CATEGORY_LENGTH).ifBlank { "其他" },
            content = template.content.take(MAX_TEMPLATE_CONTENT),
            updatedAt = System.currentTimeMillis()
        )
        if (safe.title.isBlank() || safe.content.isBlank()) return false

        if (index >= 0) existing[index] = safe else existing.add(safe)
        return persistTemplates(context, existing)
    }

    fun toggleFavorite(context: Context, id: String): Boolean {
        val items = getTemplates(context).toMutableList()
        val index = items.indexOfFirst { it.id == id }
        if (index < 0) return false
        items[index] = items[index].copy(
            favorite = !items[index].favorite,
            updatedAt = System.currentTimeMillis()
        )
        return persistTemplates(context, items)
    }

    fun deleteTemplate(context: Context, id: String): Boolean {
        return persistTemplates(context, getTemplates(context).filterNot { it.id == id })
    }

    private fun persistTemplates(context: Context, items: List<GLTemplate>): Boolean {
        val array = JSONArray()
        items.take(MAX_TEMPLATES).forEach { template ->
            array.put(
                JSONObject()
                    .put("id", template.id)
                    .put("title", template.title)
                    .put("category", template.category)
                    .put("content", template.content)
                    .put("favorite", template.favorite)
                    .put("createdAt", template.createdAt)
                    .put("updatedAt", template.updatedAt)
            )
        }
        return GLPreferences.get(context).edit()
            .putString(KEY_TEMPLATES, array.toString())
            .commit()
    }

    fun getPresets(context: Context): List<GLTaskPreset> {
        val raw = GLPreferences.get(context).getString(KEY_TASK_PRESETS, "[]") ?: "[]"
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: continue
                    val id = item.optString("id").takeIf { it.isNotBlank() } ?: continue
                    val name = item.optString("name").take(MAX_PRESET_NAME)
                    if (name.isBlank()) continue
                    add(
                        GLTaskPreset(
                            id = id,
                            name = name,
                            intervalSeconds = item.optInt("intervalSeconds", 5).coerceIn(1, 60),
                            sendCount = item.optInt("sendCount", 5)
                                .coerceIn(1, GLPreferences.MAX_SINGLE_SENDS),
                            loopMode = item.optBoolean("loopMode", false),
                            updatedAt = item.optLong("updatedAt", 0L)
                        )
                    )
                }
            }.sortedByDescending { it.updatedAt }
        }.getOrDefault(emptyList())
    }

    fun savePreset(context: Context, preset: GLTaskPreset): Boolean {
        val existing = getPresets(context).toMutableList()
        val index = existing.indexOfFirst { it.id == preset.id }
        if (index < 0 && existing.size >= MAX_PRESETS) return false
        if (index >= 0) existing[index] = preset else existing.add(preset)
        val array = JSONArray()
        existing.take(MAX_PRESETS).forEach { item ->
            array.put(
                JSONObject()
                    .put("id", item.id)
                    .put("name", item.name)
                    .put("intervalSeconds", item.intervalSeconds.coerceIn(1, 60))
                    .put("sendCount", item.sendCount.coerceIn(1, GLPreferences.MAX_SINGLE_SENDS))
                    .put("loopMode", item.loopMode)
                    .put("updatedAt", item.updatedAt)
            )
        }
        return GLPreferences.get(context).edit()
            .putString(KEY_TASK_PRESETS, array.toString())
            .commit()
    }

    fun deletePreset(context: Context, id: String): Boolean {
        val array = JSONArray()
        getPresets(context).filterNot { it.id == id }.forEach { item ->
            array.put(
                JSONObject()
                    .put("id", item.id)
                    .put("name", item.name)
                    .put("intervalSeconds", item.intervalSeconds)
                    .put("sendCount", item.sendCount)
                    .put("loopMode", item.loopMode)
                    .put("updatedAt", item.updatedAt)
            )
        }
        return GLPreferences.get(context).edit()
            .putString(KEY_TASK_PRESETS, array.toString())
            .commit()
    }
}
