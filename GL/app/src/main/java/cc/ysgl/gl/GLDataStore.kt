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

data class GLImportSummary(val added: Int, val skipped: Int)

data class GLCaptureCandidate(
    val id: String,
    val text: String,
    val source: String,
    val capturedAt: Long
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
    private const val KEY_CAPTURE_CANDIDATES = "gl_capture_candidates_v1"
    private const val MAX_IMPORT_BYTES = 512 * 1024
    const val MAX_CAPTURE_CANDIDATES = 80

    val defaultCategories = listOf("日常", "工作", "游戏", "通知", "其他")


    fun exportTemplates(templates: List<GLTemplate>): String {
        val array = JSONArray()
        templates.take(MAX_TEMPLATES).forEach { template ->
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
        return JSONObject()
            .put("format", "GL_WORD_LIBRARY")
            .put("version", 1)
            .put("exportedAt", System.currentTimeMillis())
            .put("templates", array)
            .toString(2)
    }

    fun importTemplates(context: Context, raw: String): GLImportSummary? {
        val source = raw.trim()
        if (source.isBlank() || source.length > MAX_IMPORT_BYTES) return null

        val imported: List<Triple<String, String, String>> = runCatching {
            if (source.startsWith("{") || source.startsWith("[")) {
                val array = if (source.startsWith("{")) {
                    JSONObject(source).optJSONArray("templates") ?: JSONArray()
                } else {
                    JSONArray(source)
                }
                buildList {
                    for (index in 0 until array.length()) {
                        val item = array.optJSONObject(index) ?: continue
                        val content = item.optString("content").trim()
                        if (content.isBlank()) continue
                        add(
                            Triple(
                                item.optString("title").ifBlank {
                                    content.lineSequence().firstOrNull().orEmpty()
                                },
                                item.optString("category", "导入").ifBlank { "导入" },
                                content
                            )
                        )
                    }
                }
            } else {
                source.lineSequence()
                    .map { it.trim() }
                    .filter { it.isNotBlank() }
                    .map { line ->
                        val parts = line.split('|', limit = 3)
                        if (parts.size == 3) {
                            Triple(parts[0], parts[1].ifBlank { "导入" }, parts[2])
                        } else {
                            Triple(line, "导入", line)
                        }
                    }
                    .toList()
            }
        }.getOrNull() ?: return null

        val existing = getTemplates(context).toMutableList()
        val known = existing.map {
            it.category.lowercase() + "|" + it.content.trim().lowercase()
        }.toMutableSet()
        var added = 0
        var skipped = 0

        imported.forEach { (title, category, content) ->
            val safeContent = content.trim().take(MAX_TEMPLATE_CONTENT)
            val safeCategory = category.trim().take(MAX_CATEGORY_LENGTH).ifBlank { "导入" }
            val key = safeCategory.lowercase() + "|" + safeContent.lowercase()
            if (safeContent.isBlank() || !known.add(key) || existing.size >= MAX_TEMPLATES) {
                skipped++
                return@forEach
            }
            val safeTitle = title.trim().take(MAX_TEMPLATE_TITLE).ifBlank {
                safeContent.lineSequence().firstOrNull().orEmpty().take(MAX_TEMPLATE_TITLE)
            }
            val template = createTemplate(safeTitle, safeCategory, safeContent)
            if (template == null) {
                skipped++
            } else {
                existing.add(template)
                added++
            }
        }

        if (added > 0 && !persistTemplates(context, existing)) return null
        return GLImportSummary(added, skipped)
    }

    fun getCaptureCandidates(context: Context): List<GLCaptureCandidate> {
        val raw = GLPreferences.get(context)
            .getString(KEY_CAPTURE_CANDIDATES, "[]") ?: "[]"
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: continue
                    val id = item.optString("id")
                    val text = item.optString("text").trim()
                    if (id.isBlank() || text.isBlank()) continue
                    add(
                        GLCaptureCandidate(
                            id = id,
                            text = text.take(MAX_TEMPLATE_CONTENT),
                            source = item.optString("source", "手动采集").take(24),
                            capturedAt = item.optLong("capturedAt", 0L)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun enqueueCaptureCandidates(
        context: Context,
        values: Iterable<String>,
        source: String
    ): Int {
        val existing = getCaptureCandidates(context).toMutableList()
        val known = existing.map { it.text.trim().lowercase() }.toMutableSet()
        var added = 0
        values.forEach { value ->
            val safeText = value.replace('\u0000', ' ').trim().take(MAX_TEMPLATE_CONTENT)
            val key = safeText.lowercase()
            if (
                safeText.length < 2 ||
                !safeText.any { it.isLetterOrDigit() } ||
                !known.add(key) ||
                existing.size >= MAX_CAPTURE_CANDIDATES
            ) {
                return@forEach
            }
            existing.add(
                GLCaptureCandidate(
                    id = UUID.randomUUID().toString(),
                    text = safeText,
                    source = source.trim().take(24).ifBlank { "手动采集" },
                    capturedAt = System.currentTimeMillis()
                )
            )
            added++
        }
        if (added > 0) persistCaptureCandidates(context, existing)
        return added
    }

    fun removeCaptureCandidate(context: Context, id: String): Boolean {
        return persistCaptureCandidates(
            context,
            getCaptureCandidates(context).filterNot { it.id == id }
        )
    }

    fun clearCaptureCandidates(context: Context): Boolean {
        return persistCaptureCandidates(context, emptyList())
    }

    private fun persistCaptureCandidates(
        context: Context,
        candidates: List<GLCaptureCandidate>
    ): Boolean {
        val array = JSONArray()
        candidates.take(MAX_CAPTURE_CANDIDATES).forEach { candidate ->
            array.put(
                JSONObject()
                    .put("id", candidate.id)
                    .put("text", candidate.text)
                    .put("source", candidate.source)
                    .put("capturedAt", candidate.capturedAt)
            )
        }
        return GLPreferences.get(context).edit()
            .putString(KEY_CAPTURE_CANDIDATES, array.toString())
            .commit()
    }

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
