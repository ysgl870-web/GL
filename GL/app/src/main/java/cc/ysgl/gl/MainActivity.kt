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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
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

    val overlayGranted = remember(permissionRevision) { Settings.canDrawOverlays(context) }
    val accessibilityGranted = remember(permissionRevision) {
        isAccessibilityServiceEnabled(context, AutomationAccessibilityService::class.java)
    }

    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                taskStatus = prefs.getString(GLPreferences.KEY_STATUS, "待命")
                    ?: "待命"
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

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = Navy
    ) {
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
                Text("1.1.0 · 稳定性增强版", color = Color(0xFF79A7FF), fontSize = 12.sp)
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
                    Text("发送内容", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    OutlinedTextField(
                        value = message,
                        onValueChange = { if (it.length <= 1000) message = it },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 4,
                        maxLines = 7,
                        placeholder = { Text("输入要发送的文字…", color = Muted) },
                        supportingText = {
                            Text("${message.length}/1000", color = Muted)
                        }
                    )
                    Text(
                        "发送间隔：${interval.toInt()} 秒",
                        color = Color.White,
                        fontWeight = FontWeight.Medium
                    )
                    Slider(
                        value = interval,
                        onValueChange = { interval = it },
                        valueRange = 1f..60f,
                        steps = 58
                    )
                    Text(
                        "发送次数：${count.toInt()} 次",
                        color = Color.White,
                        fontWeight = FontWeight.Medium
                    )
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
                            Text(
                                "开启后最多触发 200 条；每条间隔至少 3 秒",
                                color = Muted,
                                fontSize = 12.sp
                            )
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
                    Text(
                        if (overlayGranted) "开启悬浮控制" else "授予悬浮窗并继续",
                        fontWeight = FontWeight.Bold
                    )
                }

                OutlinedButton(
                    onClick = {
                        context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    },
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
                    Text("GL 1.1 改进内容", fontWeight = FontWeight.Bold, color = Color.White)
                    Text("• 发送前重新定位输入框，并检查文本写入结果。", color = Muted, fontSize = 12.sp)
                    Text("• 仅点击与输入框同一行、且明确标记为发送的控件。", color = Muted, fontSize = 12.sp)
                    Text("• 多条任务需要在悬浮面板 6 秒内二次确认。", color = Muted, fontSize = 12.sp)
                    Text("• 悬浮窗记忆位置，并实时显示任务状态。", color = Muted, fontSize = 12.sp)
                }
            }

            Text(
                "GL 1.1.0 · 识别不确定时停止，不会猜测点击其他按钮",
                color = Color(0xFF66748F),
                fontSize = 11.sp
            )
            Spacer(Modifier.height(8.dp))
        }
    }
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
