package io.github.silverpalace.auto

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.util.DisplayMetrics
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import io.github.silverpalace.auto.driver.a11y.AccessibilityAutoHealer
import io.github.silverpalace.auto.driver.a11y.GameA11yService
import io.github.silverpalace.auto.driver.capture.ScreenProjectionService
import io.github.silverpalace.auto.driver.keepalive.DeviceSettingsNavigator
import io.github.silverpalace.auto.driver.keepalive.RunnerForegroundService
import io.github.silverpalace.auto.driver.ocr.PpOcrV6ModelStore
import io.github.silverpalace.auto.driver.privileged.ShizukuBridge
import io.github.silverpalace.auto.driver.privileged.ShizukuState
import kotlinx.coroutines.delay
import java.io.File

class MainActivity : ComponentActivity() {
    private lateinit var shizukuBridge: ShizukuBridge
    private val refreshTick = mutableStateOf(0)

    private val notifyPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        refreshTick.value++
    }

    private val projectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val cfg = pendingStartConfig
        pendingStartConfig = null
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            val intent = Intent(this, ScreenProjectionService::class.java).apply {
                action = ScreenProjectionService.ACTION_START
                putExtra(ScreenProjectionService.EXTRA_RESULT_CODE, result.resultCode)
                putExtra(ScreenProjectionService.EXTRA_RESULT_DATA, data)
            }
            ContextCompat.startForegroundService(this, intent)
            if (cfg != null) {
                launchRunnerAndGame(cfg, expectProjection = true, projectionDenied = false)
            }
        } else if (cfg != null) {
            Toast.makeText(
                this,
                "未授予录屏权限，已降级为无障碍兜底截屏（较慢，建议重开并允许录屏）",
                Toast.LENGTH_LONG,
            ).show()
            launchRunnerAndGame(cfg, expectProjection = false, projectionDenied = true)
        }
        refreshTick.value++
    }

    internal fun startAutomation(config: StartLaunchConfig) {
        if (ScreenProjectionService.isRunning(this)) {
            launchRunnerAndGame(config, expectProjection = true, projectionDenied = false)
        } else {
            pendingStartConfig = config
            val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            projectionLauncher.launch(mgr.createScreenCaptureIntent())
        }
    }

    internal fun stopAutomation() {
        pendingStartConfig = null
        RunnerForegroundService.writeStopFlag(this)
        runCatching {
            startService(
                Intent(this, RunnerForegroundService::class.java).apply {
                    action = RunnerForegroundService.ACTION_STOP
                },
            )
        }
        runCatching {
            startService(
                Intent(this, ScreenProjectionService::class.java).apply {
                    action = ScreenProjectionService.ACTION_STOP
                },
            )
        }
        refreshTick.value++
    }

    private fun launchRunnerAndGame(
        config: StartLaunchConfig,
        expectProjection: Boolean,
        projectionDenied: Boolean,
    ) {
        RunnerForegroundService.clearStopFlag(this)
        val intent = Intent(this, RunnerForegroundService::class.java).apply {
            action = RunnerForegroundService.ACTION_START
            putExtra(RunnerForegroundService.EXTRA_ENHANCED, config.enhanced)
            putExtra(RunnerForegroundService.EXTRA_VERIFY_SELECTION, config.verifySelection)
            putExtra(RunnerForegroundService.EXTRA_CLAIM_REWARDS, config.claimRewards)
            putExtra(RunnerForegroundService.EXTRA_ONE_CHARACTER, config.oneCharacter)
            putExtra(RunnerForegroundService.EXTRA_LOOP_UNTIL_STAMINA_EMPTY, config.loopUntilStaminaEmpty)
            putExtra(RunnerForegroundService.EXTRA_KURATI_FLUSH, config.kuratiFlush)
            putExtra(RunnerForegroundService.EXTRA_EXPECT_PROJECTION, expectProjection)
            putExtra(RunnerForegroundService.EXTRA_PROJECTION_DENIED, projectionDenied)
        }
        ContextCompat.startForegroundService(this, intent)
        GameA11yService.TARGET_PACKAGES
            .firstNotNullOfOrNull { pkg -> packageManager.getLaunchIntentForPackage(pkg) }
            ?.let { launchIntent ->
                launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching { startActivity(launchIntent) }
            }
        refreshTick.value++
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        shizukuBridge = ShizukuBridge(this)
        shizukuBridge.registerPermissionListener {
            runOnUiThread { refreshTick.value++ }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notifyPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    DashboardScreen(
                        activity = this,
                        shizukuBridge = shizukuBridge,
                        refreshKey = refreshTick.value,
                        onRefresh = { refreshTick.value++ },
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshTick.value++
    }

    override fun onDestroy() {
        shizukuBridge.disconnect()
        super.onDestroy()
    }

    internal companion object {
        var pendingStartConfig: StartLaunchConfig? = null
    }
}

internal data class StartLaunchConfig(
    val enhanced: Boolean,
    val verifySelection: Boolean,
    val claimRewards: Boolean,
    val oneCharacter: Boolean,
    val loopUntilStaminaEmpty: Boolean,
    val kuratiFlush: Boolean,
)

private data class EnvSnapshot(
    val gameInstalled: Boolean,
    val a11yConnected: Boolean,
    val sideloadRestriction: DeviceSettingsNavigator.SideloadRestriction,
    val writeSecureGranted: Boolean,
    val batteryIgnored: Boolean,
    val shizuku: ShizukuState,
    val ocrModelStatus: PpOcrV6ModelStore.Status,
    val projectionActive: Boolean,
    val landscapeWidth: Int,
    val landscapeHeight: Int,
    val running: Boolean,
    val logs: String,
    val fullLogs: String,
)

private fun readLandscapeResolution(context: Context): Pair<Int, Int> {
    val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        val b = wm.maximumWindowMetrics.bounds
        maxOf(b.width(), b.height()) to minOf(b.width(), b.height())
    } else {
        val dm = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(dm)
        maxOf(dm.widthPixels, dm.heightPixels) to minOf(dm.widthPixels, dm.heightPixels)
    }
}

private fun readSnapshot(context: Context, shizukuBridge: ShizukuBridge): EnvSnapshot {
    val gameInstalled = GameA11yService.TARGET_PACKAGES.any { pkg ->
        runCatching { context.packageManager.getPackageInfo(pkg, 0); true }.getOrDefault(false)
    }
    val ocrModelStatus = PpOcrV6ModelStore.status(context)
    val running = RunnerForegroundService.isRunning(context)
    val logFile = File(context.filesDir, RunnerForegroundService.LOG_FILE)
    val allLines = if (logFile.isFile) {
        runCatching { logFile.readLines(Charsets.UTF_8) }.getOrDefault(emptyList())
    } else {
        emptyList()
    }
    val logs = if (allLines.isEmpty()) "暂无运行日志" else allLines.takeLast(40).joinToString("\n")
    val fullLogs = allLines.joinToString("\n")
    val (landW, landH) = readLandscapeResolution(context)
    return EnvSnapshot(
        gameInstalled = gameInstalled,
        a11yConnected = GameA11yService.isEnabledInSystem(context),
        sideloadRestriction = DeviceSettingsNavigator.detectSideloadRestriction(context),
        writeSecureGranted = AccessibilityAutoHealer.hasWriteSecureSettings(context),
        batteryIgnored = DeviceSettingsNavigator.isBatteryUnrestricted(context),
        shizuku = shizukuBridge.state(),
        ocrModelStatus = ocrModelStatus,
        projectionActive = ScreenProjectionService.isRunning(context),
        landscapeWidth = landW,
        landscapeHeight = landH,
        running = running,
        logs = logs,
        fullLogs = fullLogs,
    )
}

@Composable
private fun DashboardScreen(
    activity: MainActivity,
    shizukuBridge: ShizukuBridge,
    refreshKey: Int,
    onRefresh: () -> Unit,
) {
    val snap = remember(refreshKey) { readSnapshot(activity, shizukuBridge) }
    var enhanced by remember { mutableStateOf(true) }
    var claimRewards by remember { mutableStateOf(true) }
    var oneCharacter by remember { mutableStateOf(false) }
    var loopUntilStaminaEmpty by remember { mutableStateOf(false) }
    var kuratiFlush by remember { mutableStateOf(false) }
    var verifySelection by remember { mutableStateOf(true) }

    LaunchedEffect(Unit) {
        while (true) {
            delay(2_000L)
            onRefresh()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("白银红藤助手", style = MaterialTheme.typography.headlineSmall)
        Text(
            "纯 Kotlin · 仅支持「红藤秘弈」 · 独立 :runner 保活进程",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("环境与权限状态", style = MaterialTheme.typography.titleMedium)
                StatusRow("目标游戏", if (snap.gameInstalled) "已安装" else "未检测到")
                StatusRow("无障碍服务", if (snap.a11yConnected) "已连接" else "未开启")
                StatusRow("受限设置", formatRestriction(snap.sideloadRestriction, snap.a11yConnected))
                StatusRow("Shizuku", formatShizuku(snap.shizuku))
                StatusRow("自愈权限", if (snap.writeSecureGranted) "WRITE_SECURE_SETTINGS 已授" else "未授权")
                StatusRow("电池白名单", if (snap.batteryIgnored) "已豁免" else "未豁免")
                StatusRow(
                    "PP-OCRv6 模型",
                    when (snap.ocrModelStatus) {
                        PpOcrV6ModelStore.Status.READY_EXTRACTED -> "已内置（已就绪）"
                        PpOcrV6ModelStore.Status.READY_BUNDLED -> "已内置（首次运行释放）"
                        PpOcrV6ModelStore.Status.MISSING -> "未放置"
                    },
                )
                StatusRow("屏幕捕获", if (snap.projectionActive) "录屏已就绪" else "启动时自动申请（无障碍兜底）")
                StatusRow("坐标适配", "自动适配横屏（当前 ${snap.landscapeWidth}×${snap.landscapeHeight}）")

                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { DeviceSettingsNavigator.openAccessibilitySettings(activity) }) {
                        Text("无障碍")
                    }
                    OutlinedButton(onClick = { DeviceSettingsNavigator.openAppDetails(activity) }) {
                        Text("应用详情")
                    }
                    OutlinedButton(onClick = { DeviceSettingsNavigator.openBatteryUnrestrictedPrompt(activity) }) {
                        Text("电池豁免")
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        if (!snap.shizuku.granted && snap.shizuku.running) {
                            shizukuBridge.requestPermission()
                        } else if (snap.shizuku.granted) {
                            Thread({
                                val ok = shizukuBridge.grantSecureSettings()
                                if (ok) {
                                    AccessibilityAutoHealer.setAutoHealEnabled(activity, true)
                                    AccessibilityAutoHealer.restoreIfNeeded(activity)
                                }
                                activity.runOnUiThread {
                                    Toast.makeText(activity, if (ok) "授权成功" else "授权失败", Toast.LENGTH_SHORT).show()
                                    onRefresh()
                                }
                            }, "sp-grant-secure").start()
                        } else {
                            Toast.makeText(activity, "请先启动 Shizuku 服务", Toast.LENGTH_SHORT).show()
                        }
                    }) {
                        Text(if (snap.shizuku.granted) "授自愈权限" else "请求 Shizuku")
                    }
                    OutlinedButton(onClick = onRefresh) {
                        Text("刷新状态")
                    }
                }
                if (snap.writeSecureGranted && !snap.a11yConnected) {
                    OutlinedButton(onClick = {
                        Thread({
                            AccessibilityAutoHealer.setAutoHealEnabled(activity, true)
                            AccessibilityAutoHealer.restoreIfNeeded(activity)
                            activity.runOnUiThread { onRefresh() }
                        }, "sp-heal-a11y").start()
                    }) {
                        Text("自愈无障碍")
                    }
                }
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("红藤秘弈运行参数", style = MaterialTheme.typography.titleMedium)
                ToggleRow("E_s 新策略（默认开启，满槽可能换卡）", enhanced) { enhanced = it }
                ToggleRow("自动领奖（消耗行程）", claimRewards) {
                    claimRewards = it
                    if (!it) loopUntilStaminaEmpty = false
                }
                ToggleRow("选牌后二次校验", verifySelection) { verifySelection = it }
                ToggleRow("当前角色全通后停止", oneCharacter) {
                    oneCharacter = it
                    if (it) loopUntilStaminaEmpty = false
                }
                ToggleRow("循环当前关卡直到体力耗尽", loopUntilStaminaEmpty) {
                    loopUntilStaminaEmpty = it
                    if (it) {
                        oneCharacter = false
                        claimRewards = true
                    }
                }
                ToggleRow("库拉蒂追同族", kuratiFlush) { kuratiFlush = it }

                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = {
                            if (snap.running) {
                                Toast.makeText(activity, "任务已在运行中", Toast.LENGTH_SHORT).show()
                                return@Button
                            }
                            if (!snap.a11yConnected) {
                                if (snap.writeSecureGranted) {
                                    Thread({
                                        AccessibilityAutoHealer.setAutoHealEnabled(activity, true)
                                        AccessibilityAutoHealer.restoreIfNeeded(activity)
                                    }, "sp-heal-before-start").start()
                                    Toast.makeText(activity, "正在自愈无障碍服务，请稍候再点启动", Toast.LENGTH_SHORT).show()
                                } else {
                                    Toast.makeText(activity, "请先开启「白银红藤助手」无障碍服务", Toast.LENGTH_SHORT).show()
                                    DeviceSettingsNavigator.openAccessibilitySettings(activity)
                                }
                                return@Button
                            }
                            activity.startAutomation(
                                StartLaunchConfig(
                                    enhanced = enhanced,
                                    verifySelection = verifySelection,
                                    claimRewards = claimRewards,
                                    oneCharacter = oneCharacter,
                                    loopUntilStaminaEmpty = loopUntilStaminaEmpty,
                                    kuratiFlush = kuratiFlush,
                                ),
                            )
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(if (snap.running) "运行中…" else "启动红藤秘弈")
                    }
                    Button(
                        onClick = {
                            activity.stopAutomation()
                            onRefresh()
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    ) {
                        Text("停止")
                    }
                }
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("运行日志", style = MaterialTheme.typography.titleMedium)
                    OutlinedButton(onClick = {
                        if (snap.fullLogs.isBlank()) {
                            Toast.makeText(activity, "暂无日志可复制", Toast.LENGTH_SHORT).show()
                        } else {
                            val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("silverpalace_runner_log", snap.fullLogs))
                            Toast.makeText(activity, "已复制运行日志", Toast.LENGTH_SHORT).show()
                        }
                    }) {
                        Text("复制日志")
                    }
                }
                Text(
                    text = snap.logs,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                )
            }
        }
    }
}

@Composable
private fun StatusRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Text(value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
    }
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

private fun formatRestriction(
    restriction: DeviceSettingsNavigator.SideloadRestriction,
    a11yConnected: Boolean,
): String = when {
    a11yConnected -> "已放行"
    restriction == DeviceSettingsNavigator.SideloadRestriction.MAYBE_RESTRICTED -> "侧载安装（若受限，点应用详情右上角 ⋮ 允许）"
    else -> "正常"
}

private fun formatShizuku(state: ShizukuState): String = when {
    !state.installed -> "未安装"
    !state.running -> "未启动"
    !state.granted -> "待授权"
    state.isSui -> "Sui 已就绪"
    else -> "已就绪"
}
