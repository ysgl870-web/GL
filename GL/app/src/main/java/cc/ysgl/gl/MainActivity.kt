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
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Slider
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
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale

private val Navy = Color(0xFF080F1E)
private val Panel = Color(0xFF121E32)
private val PanelRaised = Color(0xFF1A2A45)
private val Accent = Color(0xFF6392FF)
private val AccentSoft = Color(0xFF9AB8FF)
private val Muted = Color(0xFF9CAFCB)
private val Mint = Color(0xFF83DCC1)
private val Warning = Color(0xFFFFC27B)
private val Danger = Color(0xFFFF9D91)

class MainActivity : ComponentActivity() {
    private var permissionRevision by mutableIntStateOf(0)
    private var requestedWorkflowId by mutableStateOf("")
    private var incomingTextRevision by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        consumeWorkflowIntent(intent)
        consumeIncomingTextIntent(intent)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Accent,
                    secondary = Mint,
                    background = Navy,
                    surface = Panel,
                    onPrimary = Color.White,
                    onBackground = Color.White,
                    onSurface = Color.White
                )
            ) {
                GLMainApp(
                    permissionRevision = permissionRevision,
                    requestedWorkflowId = requestedWorkflowId,
                    incomingTextRevision = incomingTextRevision
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        permissionRevision++
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumeWorkflowIntent(intent)
        consumeIncomingTextIntent(intent)
    }

    private fun consumeIncomingTextIntent(intent: Intent?) {
        if (intent == null) return
        val incoming = when (intent.action) {
            Intent.ACTION_SEND -> intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
            Intent.ACTION_PROCESS_TEXT -> intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()
            else -> null
        }?.trim().orEmpty()
        if (incoming.isBlank()) return

        val looksLikeLibrary = incoming.startsWith("{") && incoming.contains("GL_WORD_LIBRARY")
        if (looksLikeLibrary) {
            val result = GLDataStore.importTemplates(this, incoming)
            if (result != null) {
                incomingTextRevision++
                Toast.makeText(
                    this,
                    "词库已导入：新增 " + result.added + " 条，跳过 " + result.skipped + " 条",
                    Toast.LENGTH_LONG
                ).show()
                return
            }
        }
        val added = GLDataStore.enqueueCaptureCandidates(
            this,
            listOf(incoming),
            "其他应用分享/选中文字"
        )
        incomingTextRevision++
        Toast.makeText(
            this,
            if (added > 0) "文字已收到，请在 GL 文字库待审核区确认" else "这段文字已在待审核区",
            Toast.LENGTH_LONG
        ).show()
    }

    private fun consumeWorkflowIntent(intent: Intent?) {
        val flowId = intent?.getStringExtra(EXTRA_OPEN_WORKFLOW_ID).orEmpty()
        if (flowId.isNotBlank()) {
            requestedWorkflowId = flowId
            GLPreferences.get(this).edit()
                .putString(GLPreferences.KEY_ACTIVE_FLOW_ID, flowId)
                .apply()
            intent?.removeExtra(EXTRA_OPEN_WORKFLOW_ID)
        }
    }

    companion object {
        const val EXTRA_OPEN_WORKFLOW_ID = "cc.ysgl.gl.OPEN_WORKFLOW_ID"
    }
}

private enum class GLTab(val title: String, val glyph: String) {
    HOME("工作台", "⌂"),
    TEMPLATES("文字库", "▤"),
    FLOWS("流程", "◇"),
    PLANS("计划", "◷"),
    SETTINGS("设置", "⚙")
}

@Composable
private fun GLMainApp(
    permissionRevision: Int,
    requestedWorkflowId: String,
    incomingTextRevision: Int
) {
    val context = LocalContext.current
    val prefs = remember { GLPreferences.get(context) }

    var selectedTabName by rememberSaveable { mutableStateOf(GLTab.HOME.name) }
    var dataRevision by remember { mutableIntStateOf(0) }
    var taskStatus by remember {
        mutableStateOf(prefs.getString(GLPreferences.KEY_STATUS, "待命") ?: "待命")
    }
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

    LaunchedEffect(message) {
        prefs.edit().putString(GLPreferences.KEY_MESSAGE, message).apply()
    }
    LaunchedEffect(interval, count, loopMode) {
        prefs.edit()
            .putInt(GLPreferences.KEY_INTERVAL, interval.toInt())
            .putInt(GLPreferences.KEY_COUNT, count.toInt())
            .putBoolean(GLPreferences.KEY_LOOP, loopMode)
            .apply()
    }

    LaunchedEffect(permissionRevision) { dataRevision++ }
    LaunchedEffect(incomingTextRevision) {
        if (incomingTextRevision > 0) {
            selectedTabName = GLTab.TEMPLATES.name
            dataRevision++
        }
    }

    val templates = remember(dataRevision) { GLDataStore.getTemplates(context) }
    val captureCandidates = remember(dataRevision) { GLDataStore.getCaptureCandidates(context) }
    val presets = remember(dataRevision) { GLDataStore.getPresets(context) }
    val workflows = remember(dataRevision) { GLAutomationStore.getWorkflows(context) }
    val schedules = remember(dataRevision) { GLAutomationStore.getSchedules(context) }
    val history = remember(dataRevision) { GLAutomationStore.getRunHistory(context) }
    val selectedTab = GLTab.entries.firstOrNull { it.name == selectedTabName } ?: GLTab.HOME

    val overlayGranted = remember(permissionRevision) { Settings.canDrawOverlays(context) }
    val accessibilityGranted = remember(permissionRevision) {
        isAccessibilityServiceEnabled(context, AutomationAccessibilityService::class.java)
    }
    val notificationsGranted = remember(permissionRevision) {
        Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(
                context,
                android.Manifest.permission.POST_NOTIFICATIONS
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        Toast.makeText(
            context,
            if (granted) "通知权限已开启" else "未开启通知权限，定时提醒可能无法显示",
            Toast.LENGTH_SHORT
        ).show()
    }

    fun refreshData() {
        dataRevision++
    }

    fun requestNotifications() {
        if (Build.VERSION.SDK_INT >= 33 && !notificationsGranted) {
            notificationPermissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                taskStatus = prefs.getString(GLPreferences.KEY_STATUS, "待命") ?: "待命"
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
            runCatching { context.unregisterReceiver(receiver) }
        }
    }

    LaunchedEffect(requestedWorkflowId) {
        if (requestedWorkflowId.isNotBlank()) {
            selectedTabName = GLTab.FLOWS.name
            dataRevision++
        }
    }

    Scaffold(
        containerColor = Navy,
        bottomBar = {
            NavigationBar(
                containerColor = Color(0xFF0D1729),
                contentColor = Color.White
            ) {
                GLTab.entries.forEach { tab ->
                    NavigationBarItem(
                        selected = selectedTab == tab,
                        onClick = { selectedTabName = tab.name },
                        icon = {
                            Text(
                                tab.glyph,
                                fontSize = 19.sp,
                                fontWeight = FontWeight.Bold
                            )
                        },
                        label = { Text(tab.title, fontSize = 10.sp, maxLines = 1) }
                    )
                }
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .statusBarsPadding()
        ) {
            GLTopBar(taskStatus = taskStatus)
            when (selectedTab) {
                GLTab.HOME -> HomeScreen(
                    taskStatus = taskStatus,
                    message = message,
                    onMessageChange = { message = it },
                    interval = interval,
                    onIntervalChange = { interval = it },
                    count = count,
                    onCountChange = { count = it },
                    loopMode = loopMode,
                    onLoopModeChange = { loopMode = it },
                    presets = presets,
                    onApplyPreset = {
                        interval = it.intervalSeconds.toFloat()
                        count = it.sendCount.toFloat()
                        loopMode = it.loopMode
                        prefs.edit()
                            .putInt(GLPreferences.KEY_INTERVAL, it.intervalSeconds)
                            .putInt(GLPreferences.KEY_COUNT, it.sendCount)
                            .putBoolean(GLPreferences.KEY_LOOP, it.loopMode)
                            .commit()
                    },
                    onDeletePreset = {
                        if (GLDataStore.deletePreset(context, it)) refreshData()
                    },
                    onSavePreset = { name ->
                        val preset = GLDataStore.createPreset(
                            name,
                            interval.toInt(),
                            count.toInt(),
                            loopMode
                        )
                        val saved = preset != null && GLDataStore.savePreset(context, preset)
                        if (saved) refreshData()
                        saved
                    },
                    templatesCount = templates.size,
                    workflows = workflows,
                    history = history,
                    overlayGranted = overlayGranted,
                    accessibilityGranted = accessibilityGranted,
                    onGoTemplates = { selectedTabName = GLTab.TEMPLATES.name },
                    onGoFlows = { selectedTabName = GLTab.FLOWS.name },
                    onQuickSend = {
                        AutomationAccessibilityService.dispatch(
                            context,
                            AutomationAccessibilityService.ACTION_SEND_ONCE
                        )
                    },
                    onOpenSettings = { selectedTabName = GLTab.SETTINGS.name }
                )
                GLTab.TEMPLATES -> TemplatesScreen(
                    templates = templates,
                    captureCandidates = captureCandidates,
                    onUseTemplate = { message = it },
                    onChanged = ::refreshData
                )
                GLTab.FLOWS -> FlowsScreen(
                    workflows = workflows,
                    requestedWorkflowId = requestedWorkflowId,
                    onChanged = ::refreshData
                )
                GLTab.PLANS -> PlansScreen(
                    workflows = workflows,
                    schedules = schedules,
                    history = history,
                    notificationsGranted = notificationsGranted,
                    onRequestNotifications = ::requestNotifications,
                    onChanged = ::refreshData
                )
                GLTab.SETTINGS -> SettingsScreen(
                    overlayGranted = overlayGranted,
                    accessibilityGranted = accessibilityGranted,
                    notificationsGranted = notificationsGranted,
                    onRequestNotifications = ::requestNotifications
                )
            }
        }
    }
}

@Composable
private fun GLTopBar(taskStatus: String) {
    val hasError = taskStatus.contains("失败") || taskStatus.contains("无法") || taskStatus.contains("停止")
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(
            color = Accent,
            shape = RoundedCornerShape(17.dp),
            shadowElevation = 8.dp,
            modifier = Modifier.padding(end = 12.dp)
        ) {
            Box(
                modifier = Modifier.padding(horizontal = 13.dp, vertical = 10.dp),
                contentAlignment = Alignment.Center
            ) {
                Text("GL", color = Color.White, fontWeight = FontWeight.Black, fontSize = 21.sp)
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("QUICK TEXT STUDIO", color = AccentSoft, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
            Text("GL 文字工作台", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Text(
                taskStatus,
                color = if (hasError) Danger else Muted,
                fontSize = 10.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Surface(color = Color(0xFF17304B), shape = RoundedCornerShape(20.dp)) {
            Text(
                "2.1",
                modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                color = Mint,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
private fun PageColumn(content: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(horizontal = 18.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        content()
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun SectionTitle(title: String, subtitle: String? = null, trailing: (@Composable () -> Unit)? = null) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Bold)
            if (subtitle != null) Text(subtitle, color = Muted, fontSize = 11.sp)
        }
        if (trailing != null) trailing()
    }
}

@Composable
private fun GLCard(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = Panel),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF203551))
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            content()
        }
    }
}

@Composable
private fun HomeScreen(
    taskStatus: String,
    message: String,
    onMessageChange: (String) -> Unit,
    interval: Float,
    onIntervalChange: (Float) -> Unit,
    count: Float,
    onCountChange: (Float) -> Unit,
    loopMode: Boolean,
    onLoopModeChange: (Boolean) -> Unit,
    presets: List<GLTaskPreset>,
    onApplyPreset: (GLTaskPreset) -> Unit,
    onDeletePreset: (String) -> Unit,
    onSavePreset: (String) -> Boolean,
    templatesCount: Int,
    workflows: List<GLWorkflow>,
    history: List<GLRunRecord>,
    overlayGranted: Boolean,
    accessibilityGranted: Boolean,
    onGoTemplates: () -> Unit,
    onGoFlows: () -> Unit,
    onQuickSend: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val context = LocalContext.current
    var showPresetDialog by remember { mutableStateOf(false) }
    PageColumn {
        GLCard {
            Text("把重复操作，变成简单流程。", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Text(
                "管理常用文字、组合自动化步骤，并在合适的时间收到提醒。",
                color = Muted,
                fontSize = 12.sp,
                lineHeight = 18.sp
            )
            OutlinedTextField(
                value = message,
                onValueChange = { onMessageChange(it.take(1_000)) },
                modifier = Modifier.fillMaxWidth(),
                minLines = 2,
                maxLines = 4,
                label = { Text("快速文字") },
                placeholder = { Text("输入要发送的内容…") },
                supportingText = { Text("${message.length}/1000", color = Muted) }
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = onQuickSend,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Accent),
                    enabled = message.isNotBlank()
                ) { Text("发送一次") }
                OutlinedButton(
                    onClick = {
                        AutomationAccessibilityService.dispatch(
                            context,
                            AutomationAccessibilityService.ACTION_FILL_ONLY
                        )
                    },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                    enabled = message.isNotBlank()
                ) { Text("填入 QQ") }
            }
        }

        GLCard {
            SectionTitle("发送参数", "单条、批量和循环发送共用这组设置") {
                TextButton(onClick = { showPresetDialog = true }) { Text("保存预设") }
            }
            Text("发送间隔：${interval.toInt()} 秒", color = Color.White, fontSize = 12.sp)
            Slider(
                value = interval,
                onValueChange = onIntervalChange,
                valueRange = 1f..60f,
                steps = 58
            )
            Text("发送次数：${count.toInt()} 次", color = Color.White, fontSize = 12.sp)
            Slider(
                value = count,
                onValueChange = onCountChange,
                valueRange = 1f..100f,
                steps = 98
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("循环发送", color = Color.White, fontWeight = FontWeight.SemiBold)
                    Text("单次最多触发 200 条，循环间隔至少 3 秒", color = Muted, fontSize = 10.sp)
                }
                Switch(checked = loopMode, onCheckedChange = onLoopModeChange)
            }
            if (loopMode && interval < 3f) {
                Text("循环模式实际间隔会自动提高到至少 3 秒。", color = Warning, fontSize = 10.sp)
            }
            if (presets.isEmpty()) {
                EmptyHint("还没有参数预设。保存后可一键载入。")
            } else {
                presets.forEach { preset ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(preset.name, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            Text(
                                "${preset.intervalSeconds} 秒 · ${preset.sendCount} 次 · ${if (preset.loopMode) "循环" else "固定次数"}",
                                color = Muted,
                                fontSize = 10.sp
                            )
                        }
                        TextButton(onClick = { onApplyPreset(preset) }) { Text("载入") }
                        TextButton(onClick = { onDeletePreset(preset.id) }) { Text("删除", color = Danger) }
                    }
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            MetricCard("文字模板", templatesCount.toString(), Modifier.weight(1f))
            MetricCard("自动化流程", workflows.size.toString(), Modifier.weight(1f))
            MetricCard("执行记录", history.size.toString(), Modifier.weight(1f))
        }

        GLCard {
            SectionTitle("运行状态", "GL 只在用户主动启动后执行操作")
            Text(
                taskStatus,
                color = if (taskStatus.contains("停止") || taskStatus.contains("失败")) Danger else Mint,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PermissionPill("悬浮窗", overlayGranted)
                PermissionPill("无障碍", accessibilityGranted)
            }
            TextButton(onClick = onOpenSettings) { Text("管理权限与设置") }
        }

        GLCard {
            SectionTitle("常用入口", "从最常用的功能开始")
            QuickEntry("▤", "文字模板库", "搜索、收藏和管理常用文字", onGoTemplates)
            QuickEntry("◇", "自动化流程", "把文字、发送和等待组合起来", onGoFlows)
        }

        GLCard {
            SectionTitle("最近活动", "最近的流程与提醒记录")
            if (history.isEmpty()) {
                EmptyHint("还没有执行记录，创建流程后会显示在这里。")
            } else {
                history.take(3).forEach { record ->
                    RunHistoryItem(record)
                }
            }
        }
    }

    if (showPresetDialog) {
        PresetNameDialog(
            onDismiss = { showPresetDialog = false },
            onSave = { name ->
                val saved = onSavePreset(name)
                if (saved) {
                    showPresetDialog = false
                    Toast.makeText(context, "发送参数预设已保存", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(context, "保存失败：名称为空或预设数量已达上限", Toast.LENGTH_SHORT).show()
                }
            }
        )
    }
}

@Composable
private fun PresetNameDialog(
    onDismiss: () -> Unit,
    onSave: (String) -> Unit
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
                Text("将保存当前间隔、次数和循环模式。", color = Muted, fontSize = 11.sp)
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(name) }, enabled = name.isNotBlank()) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

@Composable
private fun MetricCard(label: String, value: String, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = PanelRaised)
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(value, color = Color.White, fontSize = 23.sp, fontWeight = FontWeight.Bold)
            Text(label, color = Muted, fontSize = 10.sp, maxLines = 1)
        }
    }
}

@Composable
private fun PermissionPill(label: String, granted: Boolean) {
    Surface(
        color = if (granted) Color(0xFF173E3B) else Color(0xFF493323),
        shape = RoundedCornerShape(30.dp)
    ) {
        Text(
            "$label · ${if (granted) "已授权" else "未授权"}",
            color = if (granted) Mint else Warning,
            fontSize = 10.sp,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
        )
    }
}

@Composable
private fun QuickEntry(
    glyph: String,
    title: String,
    description: String,
    onClick: () -> Unit
) {
    OutlinedButton(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Start
        ) {
            Text(glyph, color = AccentSoft, fontSize = 22.sp, modifier = Modifier.padding(end = 12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, color = Color.White, fontWeight = FontWeight.SemiBold)
                Text(description, color = Muted, fontSize = 10.sp)
            }
            Text("›", color = AccentSoft, fontSize = 24.sp)
        }
    }
}

@Composable
private fun EmptyHint(message: String) {
    Text(message, color = Muted, fontSize = 12.sp, lineHeight = 18.sp, modifier = Modifier.padding(vertical = 6.dp))
}

@Composable
private fun TemplatesScreen(
    templates: List<GLTemplate>,
    captureCandidates: List<GLCaptureCandidate>,
    onUseTemplate: (String) -> Unit,
    onChanged: () -> Unit
) {
    val context = LocalContext.current
    var selectedCategory by rememberSaveable { mutableStateOf("全部") }
    var query by rememberSaveable { mutableStateOf("") }
    var showEditor by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<GLTemplate?>(null) }


    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            val saved = runCatching {
                val output = context.contentResolver.openOutputStream(uri)
                    ?: error("无法打开目标文件")
                output.use {
                    it.write(GLDataStore.exportTemplates(templates).toByteArray(Charsets.UTF_8))
                }
            }.isSuccess
            Toast.makeText(
                context,
                if (saved) "词库 JSON 已导出" else "导出失败，请检查文件权限",
                Toast.LENGTH_SHORT
            ).show()
        }
    }
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            val result = runCatching {
                val payload = context.contentResolver.openInputStream(uri)
                    ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                    ?: error("无法读取文件")
                GLDataStore.importTemplates(context, payload) ?: error("文件格式不正确或文件过大")
            }.getOrNull()
            if (result == null) {
                Toast.makeText(context, "导入失败：请选择 GL JSON 或 TXT 词库文件", Toast.LENGTH_LONG).show()
            } else {
                onChanged()
                Toast.makeText(
                    context,
                    "导入完成：新增 " + result.added + " 条，跳过 " + result.skipped + " 条",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    val categories = listOf("全部", "收藏") +
        (GLDataStore.defaultCategories + templates.map { it.category })
            .distinct().filterNot { it == "全部" || it == "收藏" }
    val filtered = templates.filter { item ->
        (selectedCategory == "全部" ||
            (selectedCategory == "收藏" && item.favorite) ||
            selectedCategory == item.category) &&
            (query.isBlank() ||
                item.title.contains(query, true) ||
                item.content.contains(query, true) ||
                item.category.contains(query, true))
    }

    PageColumn {
        SectionTitle(
            "文字词库",
            templates.size.toString() + "/" + GLDataStore.MAX_TEMPLATES + " 条 · 离线保存"
        ) {
            Button(
                onClick = { editing = null; showEditor = true },
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Accent)
            ) { Text("＋ 新建") }
        }
        GLCard {
            SectionTitle("词库工具", "导入、备份、分享，也可从剪贴板收集")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { importLauncher.launch(arrayOf("application/json", "text/plain", "text/*")) },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp)
                ) { Text("导入词库") }
                OutlinedButton(
                    onClick = { exportLauncher.launch("GL-词库.json") },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp)
                ) { Text("导出备份") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        val share = Intent(Intent.ACTION_SEND).apply {
                            type = "application/json"
                            putExtra(Intent.EXTRA_TEXT, GLDataStore.exportTemplates(templates))
                        }
                        context.startActivity(Intent.createChooser(share, "分享 GL 词库"))
                    },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp)
                ) { Text("分享词库") }
                OutlinedButton(
                    onClick = {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE)
                            as? android.content.ClipboardManager
                        val copied = clipboard?.primaryClip?.let { clip ->
                            if (clip.itemCount > 0) clip.getItemAt(0).coerceToText(context).toString()
                            else ""
                        }.orEmpty()
                        if (copied.isBlank()) {
                            Toast.makeText(context, "剪贴板没有可采集文字", Toast.LENGTH_SHORT).show()
                        } else {
                            val added = GLDataStore.enqueueCaptureCandidates(
                                context, listOf(copied), "剪贴板"
                            )
                            onChanged()
                            Toast.makeText(
                                context,
                                if (added > 0) "已放入待审核区，请确认后保存" else "这段文字已在待审核区",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp)
                ) { Text("采集剪贴板") }
            }
        }
        if (captureCandidates.isNotEmpty()) {
            GLCard {
                SectionTitle(
                    "待审核采集",
                    captureCandidates.size.toString() + " 条 · 仅在你确认后加入词库"
                ) {
                    TextButton(onClick = {
                        GLDataStore.clearCaptureCandidates(context)
                        onChanged()
                    }) { Text("清空", color = Danger) }
                }
                captureCandidates.take(16).forEach { candidate ->
                    Card(
                        colors = CardDefaults.cardColors(containerColor = PanelRaised),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(candidate.source, color = AccentSoft, fontSize = 10.sp)
                                Spacer(Modifier.weight(1f))
                                Text(
                                    SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())
                                        .format(Date(candidate.capturedAt)),
                                    color = Muted,
                                    fontSize = 10.sp
                                )
                            }
                            Text(
                                candidate.text,
                                color = Color.White,
                                fontSize = 12.sp,
                                lineHeight = 18.sp,
                                maxLines = 5,
                                overflow = TextOverflow.Ellipsis
                            )
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                TextButton(onClick = {
                                    val duplicate = templates.any {
                                        it.content.trim() == candidate.text.trim()
                                    }
                                    val title = candidate.text.lineSequence().firstOrNull()
                                        .orEmpty().take(GLDataStore.MAX_TEMPLATE_TITLE)
                                        .ifBlank { "采集文字" }
                                    val model = GLDataStore.createTemplate(title, "采集", candidate.text)
                                    val saved = duplicate ||
                                        (model != null && GLDataStore.saveTemplate(context, model))
                                    if (saved) {
                                        GLDataStore.removeCaptureCandidate(context, candidate.id)
                                        onChanged()
                                        Toast.makeText(
                                            context,
                                            if (duplicate) "词库已有相同内容，已移除重复采集" else "已保存到「采集」分类",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    } else {
                                        Toast.makeText(context, "保存失败：词库已满或内容无效", Toast.LENGTH_SHORT).show()
                                    }
                                }) { Text("保存入库") }
                                Spacer(Modifier.weight(1f))
                                TextButton(onClick = {
                                    GLDataStore.removeCaptureCandidate(context, candidate.id)
                                    onChanged()
                                }) { Text("忽略", color = Muted) }
                            }
                        }
                    }
                }
                if (captureCandidates.size > 16) {
                    Text("仅显示前 16 条，请先处理后再查看其余内容。", color = Muted, fontSize = 10.sp)
                }
            }
        }
        GLCard {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it.take(50) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("搜索模板") },
                placeholder = { Text("按标题、内容或分类搜索") }
            )
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                categories.forEach { category ->
                    FilterChip(
                        selected = selectedCategory == category,
                        onClick = { selectedCategory = category },
                        label = { Text(category) }
                    )
                }
            }
            if (filtered.isEmpty()) EmptyHint("没有匹配的模板，试试新建一条。")
            filtered.take(60).forEach { template ->
                TemplateCard(
                    template = template,
                    onUse = {
                        onUseTemplate(template.content)
                        Toast.makeText(context, "已填入工作台快速文字", Toast.LENGTH_SHORT).show()
                    },
                    onFavorite = {
                        if (GLDataStore.toggleFavorite(context, template.id)) onChanged()
                    },
                    onEdit = { editing = template; showEditor = true },
                    onDelete = {
                        if (GLDataStore.deleteTemplate(context, template.id)) {
                            onChanged()
                            Toast.makeText(context, "模板已删除", Toast.LENGTH_SHORT).show()
                        }
                    }
                )
            }
            if (filtered.size > 60) Text("已显示前 60 条，请使用搜索缩小范围。", color = Muted, fontSize = 11.sp)
        }
    }

    if (showEditor) {
        TemplateEditorDialog(
            template = editing,
            onDismiss = { showEditor = false },
            onSave = { title, category, text ->
                val model = editing?.copy(
                    title = title,
                    category = category,
                    content = text,
                    updatedAt = System.currentTimeMillis()
                ) ?: GLDataStore.createTemplate(title, category, text)
                val saved = model != null && GLDataStore.saveTemplate(context, model)
                if (saved) {
                    showEditor = false
                    onChanged()
                    Toast.makeText(context, "模板已保存", Toast.LENGTH_SHORT).show()
                }
                saved
            }
        )
    }
}

@Composable
private fun TemplateCard(
    template: GLTemplate,
    onUse: () -> Unit,
    onFavorite: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = PanelRaised),
        shape = RoundedCornerShape(15.dp),
        modifier = Modifier.fillMaxWidth(),
        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF29405F))
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(template.title, color = Color.White, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(template.category, color = AccentSoft, fontSize = 10.sp)
                }
                TextButton(onClick = onFavorite) { Text(if (template.favorite) "★" else "☆") }
            }
            Text(template.content, color = Muted, fontSize = 12.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onUse) { Text("选用") }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onEdit) { Text("编辑") }
                TextButton(onClick = onDelete) { Text("删除", color = Danger) }
            }
        }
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
            Column(
                modifier = Modifier.height(360.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(title, { title = it.take(GLDataStore.MAX_TEMPLATE_TITLE) }, label = { Text("标题") }, singleLine = true)
                OutlinedTextField(category, { category = it.take(GLDataStore.MAX_CATEGORY_LENGTH) }, label = { Text("分类") }, singleLine = true)
                OutlinedTextField(
                    content,
                    { content = it.take(GLDataStore.MAX_TEMPLATE_CONTENT) },
                    label = { Text("文字内容") },
                    minLines = 4,
                    supportingText = { Text("${content.length}/${GLDataStore.MAX_TEMPLATE_CONTENT}") }
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(title, category, content) }, enabled = title.isNotBlank() && content.isNotBlank()) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

@Composable
private fun FlowsScreen(
    workflows: List<GLWorkflow>,
    requestedWorkflowId: String,
    onChanged: () -> Unit
) {
    val context = LocalContext.current
    var showEditor by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<GLWorkflow?>(null) }
    var pendingStart by remember { mutableStateOf<GLWorkflow?>(null) }

    PageColumn {
        SectionTitle(
            "自动化流程",
            "${workflows.size}/${GLAutomationPolicy.MAX_WORKFLOWS} 个 · 最多 ${GLAutomationPolicy.MAX_FLOW_STEPS} 步"
        ) {
            Button(
                onClick = {
                    editing = GLAutomationStore.createWorkflow("")
                    showEditor = true
                },
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Accent)
            ) { Text("＋ 新建流程") }
        }
        GLCard {
            Text("支持的步骤", color = Color.White, fontWeight = FontWeight.Bold)
            Text("填入文字：把内容放进 QQ 输入框，不会自动发送。", color = Muted, fontSize = 11.sp)
            Text("发送文字：在识别到的 QQ 聊天中触发一次发送。", color = Muted, fontSize = 11.sp)
            Text("等待：按设定时长暂停后继续下一步。", color = Muted, fontSize = 11.sp)
            Text("动态文字：使用 {date}、{time}、{weekday}、{datetime} 等变量。", color = AccentSoft, fontSize = 11.sp)
            Text("安全规则：离开 QQ 或聊天对象无法确认时停止；连续发送至少间隔 3 秒。", color = Warning, fontSize = 11.sp)
        }

        if (workflows.isEmpty()) {
            GLCard { EmptyHint("还没有流程。你可以先创建一个只有 1 步的简单流程。") }
        } else {
            workflows.forEach { workflow ->
                WorkflowCard(
                    workflow = workflow,
                    highlighted = workflow.id == requestedWorkflowId,
                    onRun = { pendingStart = workflow },
                    onEdit = { editing = workflow; showEditor = true },
                    onDelete = {
                        if (GLAutomationStore.deleteWorkflow(context, workflow.id)) {
                            GLAutomationStore.getSchedules(context)
                                .filter { it.workflowId == workflow.id }
                                .forEach { GLWorkflowScheduler.cancel(context, it) }
                            if (GLPreferences.get(context).getString(GLPreferences.KEY_ACTIVE_FLOW_ID, "") == workflow.id) {
                                GLPreferences.get(context).edit().remove(GLPreferences.KEY_ACTIVE_FLOW_ID).apply()
                            }
                            onChanged()
                            Toast.makeText(context, "流程已删除", Toast.LENGTH_SHORT).show()
                        }
                    }
                )
            }
        }
    }

    if (showEditor && editing != null) {
        WorkflowEditorDialog(
            workflow = editing!!,
            onDismiss = { showEditor = false; editing = null },
            onSave = { changed ->
                val error = GLAutomationPolicy.validate(changed)
                if (error != null) {
                    Toast.makeText(context, error, Toast.LENGTH_LONG).show()
                    false
                } else if (GLAutomationStore.saveWorkflow(context, changed)) {
                    showEditor = false
                    editing = null
                    onChanged()
                    Toast.makeText(context, "流程已保存", Toast.LENGTH_SHORT).show()
                    true
                } else {
                    Toast.makeText(context, "保存失败：流程数量已达上限或本机存储不可用", Toast.LENGTH_SHORT).show()
                    false
                }
            }
        )
    }

    pendingStart?.let { workflow ->
        AlertDialog(
            onDismissRequest = { pendingStart = null },
            title = { Text("启动流程？") },
            text = {
                Text(
                    "即将执行“${workflow.name}”，共 ${workflow.steps.size} 步。请先在 QQ 中打开正确的聊天窗口；流程不会在后台运行，离开聊天或识别失败会停止。"
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    GLPreferences.get(context).edit()
                        .putString(GLPreferences.KEY_ACTIVE_FLOW_ID, workflow.id)
                        .commit()
                    pendingStart = null
                    AutomationAccessibilityService.dispatch(
                        context,
                        AutomationAccessibilityService.ACTION_START_FLOW
                    )
                }) { Text("确认启动") }
            },
            dismissButton = { TextButton(onClick = { pendingStart = null }) { Text("取消") } }
        )
    }
}

@Composable
private fun WorkflowCard(
    workflow: GLWorkflow,
    highlighted: Boolean,
    onRun: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = if (highlighted) Color(0xFF1A3150) else Panel),
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(15.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(workflow.name, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Text(
                        "${workflow.steps.size} 步 · ${workflow.steps.count { it.action == GLFlowAction.SEND_TEXT }} 次发送",
                        color = Muted,
                        fontSize = 10.sp
                    )
                }
                if (highlighted) PermissionPill("提醒选中", true)
            }
            workflow.steps.forEachIndexed { index, step ->
                Text(
                    "${index + 1}. ${step.action.label}" +
                        if (step.action == GLFlowAction.WAIT) " · ${step.waitSeconds} 秒"
                        else " · ${step.text.take(28)}",
                    color = Muted,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = onRun, shape = RoundedCornerShape(11.dp), colors = ButtonDefaults.buttonColors(containerColor = Accent)) {
                    Text("运行")
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onEdit) { Text("编辑") }
                TextButton(onClick = onDelete) { Text("删除", color = Danger) }
            }
        }
    }
}

@Composable
private fun WorkflowEditorDialog(
    workflow: GLWorkflow,
    onDismiss: () -> Unit,
    onSave: (GLWorkflow) -> Boolean
) {
    var name by remember(workflow.id) { mutableStateOf(workflow.name) }
    var steps by remember(workflow.id) { mutableStateOf(workflow.steps.toList()) }
    var error by remember { mutableStateOf("") }

    fun updateStep(index: Int, changed: GLFlowStep) {
        steps = steps.toMutableList().also { it[index] = changed }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("流程编辑器") },
        text = {
            Column(
                modifier = Modifier.height(520.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(32) },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("流程名称") },
                    singleLine = true
                )
                Text("步骤顺序从上到下执行；最多 10 步。", color = Muted, fontSize = 11.sp)

                steps.forEachIndexed { index, step ->
                    StepEditorCard(
                        index = index,
                        step = step,
                        canMoveUp = index > 0,
                        canMoveDown = index < steps.lastIndex,
                        onChange = { updateStep(index, it) },
                        onMoveUp = {
                            steps = steps.toMutableList().also {
                                val item = it.removeAt(index)
                                it.add(index - 1, item)
                            }
                        },
                        onMoveDown = {
                            steps = steps.toMutableList().also {
                                val item = it.removeAt(index)
                                it.add(index + 1, item)
                            }
                        },
                        onDelete = {
                            if (steps.size > 1) steps = steps.toMutableList().also { it.removeAt(index) }
                        }
                    )
                }

                OutlinedButton(
                    onClick = {
                        if (steps.size < GLAutomationPolicy.MAX_FLOW_STEPS) {
                            steps = steps + GLFlowStep(action = GLFlowAction.FILL_TEXT)
                            error = ""
                        } else {
                            error = "最多只能添加 10 步"
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    enabled = steps.size < GLAutomationPolicy.MAX_FLOW_STEPS
                ) { Text("＋ 添加步骤") }

                Text(
                    "动态变量：{date} 日期 · {time} 时间 · {weekday} 星期 · {datetime} 日期时间 · {year} 年 · {month} 月 · {day} 日 · {hour} 时 · {minute} 分",
                    color = AccentSoft,
                    fontSize = 10.sp,
                    lineHeight = 15.sp
                )
                if (error.isNotBlank()) Text(error, color = Danger, fontSize = 11.sp)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val changed = workflow.copy(name = name, steps = steps)
                error = GLAutomationPolicy.validate(changed).orEmpty()
                if (error.isBlank()) onSave(changed)
            }) { Text("保存流程") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

@Composable
private fun StepEditorCard(
    index: Int,
    step: GLFlowStep,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onChange: (GLFlowStep) -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onDelete: () -> Unit
) {
    Card(colors = CardDefaults.cardColors(containerColor = PanelRaised), shape = RoundedCornerShape(14.dp)) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("步骤 ${index + 1}", color = Color.White, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                TextButton(onClick = onMoveUp, enabled = canMoveUp) { Text("↑") }
                TextButton(onClick = onMoveDown, enabled = canMoveDown) { Text("↓") }
                TextButton(onClick = onDelete) { Text("×", color = Danger) }
            }
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                GLFlowAction.entries.forEach { action ->
                    FilterChip(
                        selected = step.action == action,
                        onClick = { onChange(step.copy(action = action)) },
                        label = { Text(action.label, fontSize = 10.sp) }
                    )
                }
            }
            if (step.action == GLFlowAction.WAIT) {
                OutlinedTextField(
                    value = step.waitSeconds.toString(),
                    onValueChange = {
                        val parsed = it.filter(Char::isDigit).take(3).toIntOrNull() ?: 1
                        onChange(step.copy(waitSeconds = parsed.coerceIn(1, GLAutomationPolicy.MAX_WAIT_SECONDS)))
                    },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("等待秒数（1–300）") },
                    singleLine = true
                )
            } else {
                OutlinedTextField(
                    value = step.text,
                    onValueChange = { onChange(step.copy(text = it.take(GLAutomationPolicy.MAX_FLOW_TEXT_LENGTH))) },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(if (step.action == GLFlowAction.FILL_TEXT) "填入内容" else "发送内容") },
                    minLines = 2,
                    maxLines = 4
                )
            }
        }
    }
}

@Composable
private fun PlansScreen(
    workflows: List<GLWorkflow>,
    schedules: List<GLScheduledReminder>,
    history: List<GLRunRecord>,
    notificationsGranted: Boolean,
    onRequestNotifications: () -> Unit,
    onChanged: () -> Unit
) {
    val context = LocalContext.current
    var selectedFlowId by remember(workflows) {
        mutableStateOf(workflows.firstOrNull()?.id.orEmpty())
    }
    var flowMenuExpanded by remember { mutableStateOf(false) }
    var scheduleText by remember {
        mutableStateOf(
            LocalDateTime.now().plusMinutes(10)
                .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
        )
    }
    var repeatDaily by rememberSaveable { mutableStateOf(false) }

    PageColumn {
        SectionTitle("计划与记录", "设置提醒时间，并查看最近执行结果")
        GLCard {
            Text("定时提醒", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Text(
                "到点后 GL 会发出通知，提醒你打开 QQ 并手动确认启动流程。不会在后台自动发送消息。",
                color = Muted,
                fontSize = 11.sp,
                lineHeight = 17.sp
            )
            Box {
                val selectedName = workflows.firstOrNull { it.id == selectedFlowId }?.name ?: "选择一个流程"
                OutlinedButton(
                    onClick = { flowMenuExpanded = true },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                ) { Text(selectedName, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                androidx.compose.material3.DropdownMenu(
                    expanded = flowMenuExpanded,
                    onDismissRequest = { flowMenuExpanded = false }
                ) {
                    workflows.forEach { flow ->
                        androidx.compose.material3.DropdownMenuItem(
                            text = { Text(flow.name) },
                            onClick = { selectedFlowId = flow.id; flowMenuExpanded = false }
                        )
                    }
                }
            }
            OutlinedTextField(
                value = scheduleText,
                onValueChange = { scheduleText = it.take(16) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("提醒时间") },
                placeholder = { Text("yyyy-MM-dd HH:mm") },
                supportingText = { Text("至少提前 2 分钟，最多 30 天；使用手机本地时间。", color = Muted) },
                singleLine = true
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("每日重复提醒", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                    Text("每天提醒一次；受 Android 后台调度影响，时间可能略有延迟。", color = Muted, fontSize = 10.sp)
                }
                Switch(checked = repeatDaily, onCheckedChange = { repeatDaily = it })
            }
            if (!notificationsGranted) {
                Text("需要通知权限才能显示提醒。", color = Warning, fontSize = 11.sp)
                OutlinedButton(onClick = onRequestNotifications, modifier = Modifier.fillMaxWidth()) {
                    Text("开启通知权限")
                }
            }
            Button(
                onClick = {
                    if (selectedFlowId.isBlank()) {
                        Toast.makeText(context, "请先创建一个自动化流程", Toast.LENGTH_SHORT).show()
                    } else if (!notificationsGranted) {
                        onRequestNotifications()
                    } else {
                        val target = GLAutomationPolicy.parseSchedule(scheduleText)
                        if (target == null) {
                            Toast.makeText(context, "时间格式无效，或时间不在未来 2 分钟至 30 天范围内", Toast.LENGTH_LONG).show()
                        } else {
                            val flow = workflows.firstOrNull { it.id == selectedFlowId }
                            if (flow == null) {
                                Toast.makeText(context, "所选流程不存在", Toast.LENGTH_SHORT).show()
                            } else {
                                val result = GLWorkflowScheduler.schedule(
                                    context,
                                    flow,
                                    target.atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli(),
                                    repeatDaily = repeatDaily
                                )
                                if (result.reminder != null) {
                                    onChanged()
                                    Toast.makeText(context, "提醒已创建", Toast.LENGTH_SHORT).show()
                                } else {
                                    Toast.makeText(context, result.error ?: "创建提醒失败", Toast.LENGTH_LONG).show()
                                }
                            }
                        }
                    }
                },
                enabled = workflows.isNotEmpty(),
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Accent)
            ) { Text("创建定时提醒") }
        }

        GLCard {
            SectionTitle("待触发提醒", "${schedules.size}/${GLAutomationStore.MAX_SCHEDULES}")
            if (schedules.isEmpty()) EmptyHint("还没有待触发的提醒。")
            schedules.forEach { reminder ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(reminder.workflowName, color = Color.White, fontWeight = FontWeight.SemiBold)
                        Text(
                            formatDateTime(reminder.scheduledAt) + if (reminder.repeatDaily) " · 每日" else " · 单次",
                            color = Muted,
                            fontSize = 10.sp
                        )
                    }
                    TextButton(onClick = {
                        GLWorkflowScheduler.cancel(context, reminder)
                        onChanged()
                    }) { Text("取消", color = Danger) }
                }
            }
        }

        GLCard {
            SectionTitle("执行历史", "最多保留 ${GLAutomationStore.MAX_HISTORY} 条")
            if (history.isEmpty()) EmptyHint("流程启动、完成、停止以及定时提醒都会记录在这里。")
            history.take(50).forEach { RunHistoryItem(it) }
            if (history.isNotEmpty()) {
                TextButton(onClick = {
                    GLAutomationStore.clearRunHistory(context)
                    onChanged()
                }) { Text("清空历史记录", color = Danger) }
            }
        }
    }
}

@Composable
private fun RunHistoryItem(record: GLRunRecord) {
    val tint = when (record.status) {
        "完成" -> Mint
        "提醒" -> AccentSoft
        else -> Warning
    }
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(record.title, color = Color.White, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(record.status, color = tint, fontSize = 10.sp)
        }
        Text(record.detail, color = Muted, fontSize = 10.sp, lineHeight = 15.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
        Text(formatDateTime(record.finishedAt), color = Color(0xFF7186A5), fontSize = 9.sp)
    }
}

@Composable
private fun SettingsScreen(
    overlayGranted: Boolean,
    accessibilityGranted: Boolean,
    notificationsGranted: Boolean,
    onRequestNotifications: () -> Unit
) {
    val context = LocalContext.current
    PageColumn {
        SectionTitle("设置与权限", "管理 GL 所需的系统权限")
        GLCard {
            PermissionSettingRow("悬浮窗权限", "显示可拖动的控制面板", overlayGranted) {
                context.startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:${context.packageName}")
                    )
                )
            }
            PermissionSettingRow("无障碍服务", "识别 QQ 聊天输入框和发送控件", accessibilityGranted) {
                context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
            PermissionSettingRow("通知权限", "显示定时流程提醒", notificationsGranted, onRequestNotifications)
        }
        GLCard {
            Text("悬浮控制", color = Color.White, fontWeight = FontWeight.Bold)
            Text("开启后可在 QQ 中使用快捷发送、常用模板和暂停/停止控制。", color = Muted, fontSize = 11.sp)
            Button(
                onClick = {
                    if (Settings.canDrawOverlays(context)) {
                        context.startService(Intent(context, FloatingControlService::class.java))
                        Toast.makeText(context, "悬浮控制已开启", Toast.LENGTH_SHORT).show()
                    } else {
                        openOverlaySettings(context)
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Accent)
            ) { Text("开启悬浮控制") }
            OutlinedButton(
                onClick = {
                    context.stopService(Intent(context, FloatingControlService::class.java))
                    Toast.makeText(context, "悬浮控制已关闭", Toast.LENGTH_SHORT).show()
                },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp)
            ) { Text("关闭悬浮控制") }
            OutlinedButton(
                onClick = {
                    val launch = context.packageManager.getLaunchIntentForPackage("com.tencent.mobileqq")
                    if (launch == null) Toast.makeText(context, "未找到 QQ", Toast.LENGTH_SHORT).show()
                    else context.startActivity(launch)
                },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp)
            ) { Text("打开 QQ") }
        }
        GLCard {
            Text("隐私与安全", color = Color.White, fontWeight = FontWeight.Bold)
            Text("• 模板、流程、计划和历史只保存在本机。", color = Muted, fontSize = 11.sp)
            Text("• 定时任务只提醒，不会在后台自动发送。", color = Muted, fontSize = 11.sp)
            Text("• 流程只在 QQ 前台且聊天对象可确认时运行。", color = Muted, fontSize = 11.sp)
            Text("• 不收集联系人、聊天记录或账号信息。", color = Muted, fontSize = 11.sp)
        }
        GLCard {
            Text("关于 GL", color = Color.White, fontWeight = FontWeight.Bold)
            Text("GL 2.0.0 · Android 自动化助手", color = AccentSoft, fontSize = 12.sp)
            Text("Application ID：cc.ysgl.gl", color = Muted, fontSize = 10.sp)
            Text("最低 Android：6.0 · Target SDK：35", color = Muted, fontSize = 10.sp)
            Text("GitHub：ysgl870-web/GL", color = Muted, fontSize = 10.sp)
        }
    }
}

@Composable
private fun PermissionSettingRow(
    title: String,
    description: String,
    granted: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, color = Color.White, fontWeight = FontWeight.SemiBold)
            Text(description, color = Muted, fontSize = 10.sp)
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(if (granted) "已授权" else "未授权", color = if (granted) Mint else Warning, fontSize = 10.sp)
            TextButton(onClick = onClick) { Text("管理") }
        }
    }
}

private fun formatDateTime(millis: Long): String =
    SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(millis))

private fun openOverlaySettings(context: Context) {
    context.startActivity(
        Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:${context.packageName}")
        )
    )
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
