package cc.ysgl.gl

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.TextUtils
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val Navy = Color(0xFF0B1020)
private val Panel = Color(0xFF151E33)
private val Accent = Color(0xFF4778F5)
private val Muted = Color(0xFF9AA8C2)

class MainActivity : ComponentActivity() {
    private var permissionRevision by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Accent,
                    secondary = Color(0xFF70C8C2),
                    background = Navy,
                    surface = Panel,
                    onPrimary = Color.White,
                    onBackground = Color.White,
                    onSurface = Color.White
                )
            ) {
                GLScreen(permissionRevision)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        permissionRevision++
    }
}

@Composable
private fun GLScreen(permissionRevision: Int) {
    val context = LocalContext.current
    val prefs = remember { GLPreferences.get(context) }

    var message by rememberSaveable {
        mutableStateOf(prefs.getString(GLPreferences.KEY_MESSAGE, "") ?: "")
    }
    var interval by rememberSaveable {
        mutableStateOf(prefs.getInt(GLPreferences.KEY_INTERVAL, 5).coerceIn(1, 60).toFloat())
    }
    var count by rememberSaveable {
        mutableStateOf(prefs.getInt(GLPreferences.KEY_COUNT, 5).coerceIn(1, 100).toFloat())
    }
    var loopMode by rememberSaveable {
        mutableStateOf(prefs.getBoolean(GLPreferences.KEY_LOOP, false))
    }
    var taskStatus by remember {
        mutableStateOf(
            prefs.getString(GLPreferences.KEY_STATUS, "待命：进入 QQ 聊天后可使用")
                ?: "待命：进入 QQ 聊天后可使用"
        )
    }

    var dataRevision by remember { mutableIntStateOf(0) }
    var selectedCategory by rememberSaveable { mutableStateOf("全部") }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var showTemplateEditor by remember { mutableStateOf(false) }
    var editingTemplate by remember { mutableStateOf<GLTemplate?>(null) }
    var showPresetEditor by remember { mutableStateOf(false) }

    val templates = remember(dataRevision) { GLDataStore.getTemplates(context) }
    val presets = remember(dataRevision) { GLDataStore.getPresets(context) }
    val categories = remember(templates) {
        listOf("全部", "收藏") +
            (GLDataStore.defaultCategories + templates.map { it.category })
                .distinct().filterNot { it == "全部" || it == "收藏" }
    }
    val visibleTemplates = remember(templates, selectedCategory, searchQuery) {
        templates.filter { item ->
            val categoryMatch = when (selectedCategory) {
                "全部" -> true
                "收藏" -> item.favorite
                else -> item.category == selectedCategory
            }
            val query = searchQuery.trim()
            val searchMatch = query.isBlank() ||
                item.title.contains(query, ignoreCase = true) ||
                item.content.contains(query, ignoreCase = true) ||
                item.category.contains(query, ignoreCase = true)
            categoryMatch && searchMatch
        }
    }

    val overlayGranted = remember(permissionRevision) { Settings.canDrawOverlays(context) }
    val accessibilityGranted = remember(permissionRevision) {
        isAccessibilityServiceEnabled(context, AutomationAccessibilityService::class.java)
    }

    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                taskStatus = prefs.getString(GLPreferences.KEY_STATUS, "待命")
                    ?: "待命"
                message = prefs.getString(GLPreferences.KEY_MESSAGE, message) ?: message
            }
        }
        val filter = IntentFilter(GLPreferences.ACTION_STATUS_CHANGED)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            context.registerReceiver(receiver, filter)
        }
        onDispose {
            try {
                context.unregisterReceiver(receiver)
            } catch (_: Exception) {
            }
        }
    }

    LaunchedEffect(message, interval, count, loopMode) {
        prefs.edit()
            .putString(GLPreferences.KEY_MESSAGE, message)
            .putInt(GLPreferences.KEY_INTERVAL, interval.toInt())
            .putInt(GLPreferences.KEY_COUNT, count.toInt())
            .putBoolean(GLPreferences.KEY_LOOP, loopMode)
            .apply()
    }

    fun applyTemplate(template: GLTemplate) {
        message = template.content
        val saved = prefs.edit().putString(GLPreferences.KEY_MESSAGE, template.content).commit()
        if (!saved) {
            Toast.makeText(context, "保存文字失败，请重试", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(context, "已选用模板；收藏的模板可在悬浮窗中快速填入或发送", Toast.LENGTH_SHORT).show()
        }
    }

    Surface(modifier = Modifier.fillMaxSize(), color = Navy) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("GL", color = Color.White, fontSize = 34.sp, fontWeight = FontWeight.Black)
                Text("QQ 聊天文字自动发送", color = Muted, fontSize = 14.sp)
                Text("1.2.0 · 文字管理中心", color = Color(0xFF79A7FF), fontSize = 12.sp)
            }

            Card(
                colors = CardDefaults.cardColors(containerColor = Panel),
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("运行前检查", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    PermissionRow("悬浮窗权限", overlayGranted)
                    PermissionRow("无障碍服务", accessibilityGranted)
                    Text(
                        "仅在 QQ（com.tencent.mobileqq）前台窗口工作。输入框和发送控件必须同时通过位置与标签校验；识别不确定时会保留文字并停止。",
                        color = Muted,
                        fontSize = 12.sp,
                        lineHeight = 18.sp
                    )
                }
            }

            Card(
                colors = CardDefaults.cardColors(containerColor = Panel),
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("任务状态", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Text(
                        taskStatus,
                        color = if (
                            taskStatus.contains("停止") ||
                            taskStatus.contains("无法") ||
                            taskStatus.contains("未能") ||
                            taskStatus.contains("失败")
                        ) Color(0xFFFFB08A) else Color(0xFF8DDCC5),
                        fontSize = 13.sp,
                        lineHeight = 19.sp
                    )
                    Text("状态会同步显示在悬浮控制面板。", color = Muted, fontSize = 11.sp)
                }
            }

            Card(
                colors = CardDefaults.cardColors(containerColor = Panel),
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("文字模板库", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                            Text("${templates.size}/${GLDataStore.MAX_TEMPLATES} 个模板 · 本机保存", color = Muted, fontSize = 11.sp)
                        }
                        Button(
                            onClick = {
                                editingTemplate = null
                                showTemplateEditor = true
                            },
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Accent)
                        ) {
                            Text("＋ 新建")
                        }
                    }

                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it.take(50) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        placeholder = { Text("搜索标题、内容或分类…", color = Muted) },
                        label = { Text("搜索模板") }
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        categories.forEach { category ->
                            FilterChip(
                                selected = selectedCategory == category,
                                onClick = { selectedCategory = category },
                                label = { Text(category) }
                            )
                        }
                    }

                    if (visibleTemplates.isEmpty()) {
                        Text(
                            if (templates.isEmpty()) "还没有模板，点击“新建”保存常用文字。"
                            else "没有找到匹配的模板。",
                            color = Muted,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(vertical = 8.dp)
                        )
                    } else {
                        visibleTemplates.take(50).forEach { template ->
                            TemplateCard(
                                template = template,
                                onFill = { applyTemplate(template) },
                                onFavorite = {
                                    if (GLDataStore.toggleFavorite(context, template.id)) {
                                        dataRevision++
                                    }
                                },
                                onEdit = {
                                    editingTemplate = template
                                    showTemplateEditor = true
                                },
                                onDelete = {
                                    if (GLDataStore.deleteTemplate(context, template.id)) {
                                        dataRevision++
                                        Toast.makeText(context, "模板已删除", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            )
                        }
                        if (visibleTemplates.size > 50) {
                            Text("当前显示前 50 条，请使用搜索缩小范围。", color = Muted, fontSize = 11.sp)
                        }
                    }
                }
            }

            Card(
                colors = CardDefaults.cardColors(containerColor = Panel),
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("发送任务预设", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                            Text("${presets.size}/${GLDataStore.MAX_PRESETS} 个配置", color = Muted, fontSize = 11.sp)
                        }
                        OutlinedButton(
                            onClick = { showPresetEditor = true },
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("保存当前参数")
                        }
                    }
                    if (presets.isEmpty()) {
                        Text("保存常用间隔、次数和循环设置，下次一键载入。", color = Muted, fontSize = 12.sp)
                    } else {
                        presets.forEach { preset ->
                            PresetCard(
                                preset = preset,
                                onApply = {
                                    interval = preset.intervalSeconds.toFloat()
                                    count = preset.sendCount.toFloat()
                                    loopMode = preset.loopMode
                                    prefs.edit()
                                        .putInt(GLPreferences.KEY_INTERVAL, preset.intervalSeconds)
                                        .putInt(GLPreferences.KEY_COUNT, preset.sendCount)
                                        .putBoolean(GLPreferences.KEY_LOOP, preset.loopMode)
                                        .commit()
                                    Toast.makeText(context, "已载入预设：${preset.name}", Toast.LENGTH_SHORT).show()
                                },
                                onDelete = {
                                    if (GLDataStore.deletePreset(context, preset.id)) dataRevision++
                                }
                            )
                        }
                    }
                }
            }

            Card(
                colors = CardDefaults.cardColors(containerColor = Panel),
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("发送设置", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    OutlinedTextField(
                        value = message,
                        onValueChange = { if (it.length <= 1000) message = it },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 4,
                        maxLines = 7,
                        placeholder = { Text("输入要发送的文字…", color = Muted) },
                        supportingText = { Text("${message.length}/1000", color = Muted) }
                    )
                    Text("发送间隔：${interval.toInt()} 秒", color = Color.White, fontWeight = FontWeight.Medium)
                    Slider(
                        value = interval,
                        onValueChange = { interval = it },
                        valueRange = 1f..60f,
                        steps = 58
                    )
                    Text("发送次数：${count.toInt()} 次", color = Color.White, fontWeight = FontWeight.Medium)
                    Slider(
                        value = count,
                        onValueChange = { count = it },
                        valueRange = 1f..100f,
                        steps = 98
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("循环发送", color = Color.White, fontWeight = FontWeight.Medium)
                            Text("开启后最多触发 200 条；每条间隔至少 3 秒", color = Muted, fontSize = 12.sp)
                        }
                        Switch(checked = loopMode, onCheckedChange = { loopMode = it })
                    }
                    if (loopMode && interval < 3f) {
                        Text(
                            "循环模式为避免误操作，实际间隔自动提高到至少 3 秒。",
                            color = Color(0xFFFFC66D),
                            fontSize = 12.sp
                        )
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = {
                        if (!overlayGranted) {
                            openOverlaySettings(context)
                        } else {
                            context.startService(Intent(context, FloatingControlService::class.java))
                            Toast.makeText(
                                context,
                                "悬浮控制已开启；多条任务需要在面板二次确认",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    },
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Accent)
                ) {
                    Text(if (overlayGranted) "开启悬浮控制" else "授予悬浮窗并继续", fontWeight = FontWeight.Bold)
                }

                OutlinedButton(
                    onClick = { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
                    modifier = Modifier.fillMaxWidth().height(50.dp),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text(if (accessibilityGranted) "管理无障碍权限" else "开启 GL 无障碍服务")
                }

                OutlinedButton(
                    onClick = {
                        context.stopService(Intent(context, FloatingControlService::class.java))
                        Toast.makeText(context, "悬浮控制已关闭", Toast.LENGTH_SHORT).show()
                    },
                    modifier = Modifier.fillMaxWidth().height(50.dp),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text("关闭悬浮控制")
                }

                OutlinedButton(
                    onClick = {
                        val launch = context.packageManager.getLaunchIntentForPackage("com.tencent.mobileqq")
                        if (launch == null) {
                            Toast.makeText(context, "未找到 QQ，请先安装官方 QQ", Toast.LENGTH_LONG).show()
                        } else {
                            context.startActivity(launch)
                        }
                    },
                    modifier = Modifier.fillMaxWidth().height(50.dp),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text("打开 QQ")
                }
            }

            Card(
                colors = CardDefaults.cardColors(containerColor = Color(0xFF10233B)),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(15.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("GL 1.2 改进内容", fontWeight = FontWeight.Bold, color = Color.White)
                    Text("• 模板新增、编辑、删除、收藏和分类筛选。", color = Muted, fontSize = 12.sp)
                    Text("• 模板支持一键填入或快速发送单条文字。", color = Muted, fontSize = 12.sp)
                    Text("• 保存最多 30 组发送参数预设。", color = Muted, fontSize = 12.sp)
                    Text("• 所有模板和预设仅保存在本机。", color = Muted, fontSize = 12.sp)
                }
            }

            Text(
                "GL 1.2.0 · 文字模板和任务预设均为本地数据",
                color = Color(0xFF66748F),
                fontSize = 11.sp
            )
            Spacer(Modifier.height(8.dp))
        }
    }

    if (showTemplateEditor) {
        TemplateEditorDialog(
            template = editingTemplate,
            onDismiss = { showTemplateEditor = false },
            onSave = { title, category, content ->
                val existing = editingTemplate
                val model = if (existing == null) {
                    GLDataStore.createTemplate(title, category, content)
                } else {
                    existing.copy(
                        title = title,
                        category = category,
                        content = content,
                        updatedAt = System.currentTimeMillis()
                    )
                }
                if (model == null) {
                    Toast.makeText(context, "请填写模板标题和内容", Toast.LENGTH_SHORT).show()
                    false
                } else {
                    val saved = GLDataStore.saveTemplate(context, model)
                    if (saved) {
                        dataRevision++
                        showTemplateEditor = false
                        Toast.makeText(context, "模板已保存", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(context, "保存失败：模板数量已达上限或存储不可用", Toast.LENGTH_SHORT).show()
                    }
                    saved
                }
            }
        )
    }

    if (showPresetEditor) {
        PresetNameDialog(
            onDismiss = { showPresetEditor = false },
            onSave = { name ->
                val preset = GLDataStore.createPreset(
                    name = name,
                    intervalSeconds = interval.toInt(),
                    sendCount = count.toInt(),
                    loopMode = loopMode
                )
                val saved = preset != null && GLDataStore.savePreset(context, preset)
                if (saved) {
                    dataRevision++
                    showPresetEditor = false
                    Toast.makeText(context, "任务预设已保存", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(context, "保存失败：名称为空或预设数量已达上限", Toast.LENGTH_SHORT).show()
                }
                saved
            }
        )
    }
}

@Composable
private fun TemplateCard(
    template: GLTemplate,
    onFill: () -> Unit,
    onFavorite: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = Color(0xFF202C45)),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(template.title, color = Color.White, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(template.category, color = Color(0xFF8EB0FF), fontSize = 11.sp)
                }
                TextButton(onClick = onFavorite) {
                    Text(if (template.favorite) "★ 已收藏" else "☆ 收藏")
                }
            }
            Text(
                template.content,
                color = Muted,
                fontSize = 12.sp,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                lineHeight = 17.sp
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = onFill) { Text("选用") }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onEdit) { Text("编辑") }
                TextButton(onClick = onDelete) { Text("删除", color = Color(0xFFFFA58A)) }
            }
        }
    }
}

@Composable
private fun PresetCard(
    preset: GLTaskPreset,
    onApply: () -> Unit,
    onDelete: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(preset.name, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            Text(
                "${preset.intervalSeconds} 秒 · ${preset.sendCount} 次 · ${if (preset.loopMode) "循环" else "固定次数"}",
                color = Muted,
                fontSize = 11.sp
            )
        }
        TextButton(onClick = onApply) { Text("载入") }
        TextButton(onClick = onDelete) { Text("删除", color = Color(0xFFFFA58A)) }
    }
}

@Composable
private fun TemplateEditorDialog(
    template: GLTemplate?,
    onDismiss: () -> Unit,
    onSave: (String, String, String) -> Boolean
) {
    var title by remember(template?.id) { mutableStateOf(template?.title.orEmpty()) }
    var category by remember(template?.id) { mutableStateOf(template?.category ?: "日常") }
    var content by remember(template?.id) { mutableStateOf(template?.content.orEmpty()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (template == null) "新建文字模板" else "编辑文字模板") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it.take(GLDataStore.MAX_TEMPLATE_TITLE) },
                    label = { Text("模板标题") },
                    singleLine = true
                )
                OutlinedTextField(
                    value = category,
                    onValueChange = { category = it.take(GLDataStore.MAX_CATEGORY_LENGTH) },
                    label = { Text("分类（可自定义）") },
                    singleLine = true
                )
                OutlinedTextField(
                    value = content,
                    onValueChange = { content = it.take(GLDataStore.MAX_TEMPLATE_CONTENT) },
                    label = { Text("模板内容") },
                    minLines = 4,
                    maxLines = 7,
                    supportingText = {
                        Text("${content.length}/${GLDataStore.MAX_TEMPLATE_CONTENT}")
                    }
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSave(title, category, content) },
                enabled = title.isNotBlank() && content.isNotBlank()
            ) { Text("保存") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

@Composable
private fun PresetNameDialog(
    onDismiss: () -> Unit,
    onSave: (String) -> Boolean
) {
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("保存发送参数") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(GLDataStore.MAX_PRESET_NAME) },
                    label = { Text("预设名称") },
                    singleLine = true
                )
                Text("将保存当前发送间隔、次数和循环模式。", color = Muted, fontSize = 12.sp)
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(name) }, enabled = name.isNotBlank()) {
                Text("保存")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

@Composable
private fun PermissionRow(label: String, granted: Boolean) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, color = Color.White, fontSize = 14.sp)
        Text(
            if (granted) "已授权" else "未授权",
            color = if (granted) Color(0xFF69D6A8) else Color(0xFFFFA56B),
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

private fun openOverlaySettings(context: Context) {
    val intent = Intent(
        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
        Uri.parse("package:${context.packageName}")
    )
    context.startActivity(intent)
}

private fun isAccessibilityServiceEnabled(context: Context, serviceClass: Class<*>): Boolean {
    val enabledServices = Settings.Secure.getString(
        context.contentResolver,
        Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
    ) ?: return false

    val expected = ComponentName(context, serviceClass).flattenToString()
    return TextUtils.SimpleStringSplitter(':').run {
        setString(enabledServices)
        any { it.equals(expected, ignoreCase = true) }
    }
}
