package com.even.meowproxy

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.border
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

// MeowProxy UI — 粉白底 + 粉色点缀，圆润可爱
private val Bg = Color(0xFFFFF5F8)
private val Panel = Color.White
private val Panel2 = Color(0xFFFFE4EE)
private val Pink = Color(0xFFF25C84)
private val Pink2 = Color(0xFFFF7D9C)
private val Pink3 = Color(0xFFFFC2D6)
private val Accent = Pink
private val Accent2 = Color(0xFF1E9E63)
private val Ink = Color(0xFF4A2436)
private val Muted = Color(0xFF9A7183)

/**
 * Launch parameters, including the CI hooks:
 * `am start -n com.even.meowproxy/.MainActivity --es sub_url <url>
 *  --ez auto_connect true`
 * A sub_url passed this way is imported in memory only: it is never
 * persisted and never logged.
 */
data class LaunchParams(
    val subUrl: String?,
    val autoConnect: Boolean,
    val nonce: Int,
)

class MainActivity : ComponentActivity() {

    private var pendingConfig: String? = null
    private var launchParams by mutableStateOf(LaunchParams(null, false, 0))

    private val vpnPermission = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            // In the auto-connect flow the permission dialog is shown
            // while the subscription is still downloading, so there may
            // be no config yet; onConnect will start the service once
            // the import finishes (prepare() returns null by then).
            if (pendingConfig != null) startVpn()
        } else {
            pendingConfig = null
            MeowVpnService.reportError("VPN 权限被拒绝，无法连接")
        }
    }

    private val notificationPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* Denied is fine: the foreground service still runs, its
           notification is simply hidden by the system. */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        launchParams = paramsFrom(intent, nonce = 1)
        // In CI auto-connect runs, skip the notification permission
        // dialog so it cannot cover / race the VPN permission dialog.
        if (!launchParams.autoConnect) requestNotificationPermission()
        setContent {
            MaterialTheme(
                colorScheme = lightColorScheme(
                    primary = Accent, onPrimary = Color.White,
                    background = Bg, onBackground = Ink,
                    surface = Panel, onSurface = Ink,
                    surfaceVariant = Panel2, onSurfaceVariant = Muted,
                )
            ) {
                MeowProxyApp(
                    launchParams = launchParams,
                    onPrepareVpn = { prepareVpn() },
                    onConnect = { nodes, mode, selected ->
                        val config = runCatching {
                            SingBoxConfig.build(nodes, mode, selected)
                        }.getOrElse { e ->
                            MeowVpnService.reportError(
                                "生成配置失败：${e.message ?: e.javaClass.simpleName}"
                            )
                            return@MeowProxyApp
                        }
                        pendingConfig = config
                        MeowVpnService.reportConnecting()
                        val prepareIntent = VpnService.prepare(this)
                        if (prepareIntent != null) {
                            vpnPermission.launch(prepareIntent)
                        } else {
                            startVpn()
                        }
                    },
                    onDisconnect = {
                        pendingConfig = null
                        startService(
                            Intent(this, MeowVpnService::class.java)
                                .setAction(MeowVpnService.ACTION_STOP)
                        )
                    },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        launchParams = paramsFrom(intent, nonce = launchParams.nonce + 1)
    }

    private fun paramsFrom(intent: Intent?, nonce: Int): LaunchParams =
        LaunchParams(
            subUrl = intent?.getStringExtra(EXTRA_SUB_URL)
                ?.takeIf { it.isNotBlank() },
            autoConnect = intent?.getBooleanExtra(EXTRA_AUTO_CONNECT, false)
                ?: false,
            nonce = nonce,
        )

    private fun prepareVpn() {
        val prepareIntent = VpnService.prepare(this)
        if (prepareIntent != null) vpnPermission.launch(prepareIntent)
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun startVpn() {
        val config = pendingConfig ?: return
        startForegroundService(
            Intent(this, MeowVpnService::class.java)
                .putExtra(MeowVpnService.EXTRA_CONFIG, config)
        )
    }

    companion object {
        const val EXTRA_SUB_URL = "sub_url"
        const val EXTRA_AUTO_CONNECT = "auto_connect"
    }
}

private fun demoNodes(): List<Node> = listOf(
    Node("东京 · 01", "vmess", "example.com", 443, latencyMs = 38),
    Node("新加坡 · 02", "vless", "example.com", 443, latencyMs = 72),
    Node("洛杉矶 · 03", "hysteria2", "example.com", 443, latencyMs = 141),
)

/**
 * Connectivity probe through the tunnel (the app's own traffic is not
 * excluded from the VPN). Returns the HTTP status code; throws on
 * transport errors. Call off the main thread.
 */
private fun probeGenerate204(): Int {
    val connection = (URL("https://www.gstatic.com/generate_204")
        .openConnection() as HttpURLConnection).apply {
        connectTimeout = 10_000
        readTimeout = 10_000
        instanceFollowRedirects = false
        setRequestProperty("User-Agent", "MeowProxy/0.1")
    }
    try {
        return connection.responseCode
    } finally {
        connection.disconnect()
    }
}

@Composable
fun MeowProxyApp(
    launchParams: LaunchParams,
    onPrepareVpn: () -> Unit,
    onConnect: (List<Node>, String, String?) -> Unit,
    onDisconnect: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val vpnState by MeowVpnService.state.collectAsState()
    val connected = vpnState.status == MeowVpnService.VpnStatus.Connected
    val connecting = vpnState.status == MeowVpnService.VpnStatus.Connecting

    val saved = remember { NodeStore.load(context) }
    var nodes by remember {
        mutableStateOf(saved.nodes.ifEmpty { demoNodes() })
    }
    var selected by remember {
        mutableStateOf(
            saved.selectedName?.takeIf { name -> nodes.any { it.name == name } }
                ?: nodes.firstOrNull()?.name
        )
    }
    var mode by remember { mutableStateOf("rule") }
    var showImport by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf(false) }
    var importMessage by remember { mutableStateOf<String?>(null) }
    var testMessage by remember { mutableStateOf<String?>(null) }
    var testing by remember { mutableStateOf(false) }
    // Only user-imported / previously saved nodes are persisted. Demo
    // nodes and CI-injected subscriptions never touch disk.
    var persistEnabled by remember { mutableStateOf(saved.nodes.isNotEmpty()) }
    var savedSubUrl by remember { mutableStateOf(saved.subscriptionUrl) }

    fun persist(currentNodes: List<Node>, currentSelected: String?) {
        if (!persistEnabled) return
        NodeStore.save(context, currentNodes, currentSelected, savedSubUrl)
    }

    fun runConnectivityTest() {
        if (testing) return
        testing = true
        testMessage = "连通测试中…"
        scope.launch {
            var lastError = ""
            var code: Int? = null
            // The tunnel may need a moment after the core reports
            // Connected; retry a few times before declaring failure.
            for (attempt in 1..3) {
                try {
                    code = withContext(Dispatchers.IO) { probeGenerate204() }
                    break
                } catch (e: Exception) {
                    lastError = e.message ?: e.javaClass.simpleName
                    if (attempt < 3) delay(1_500)
                }
            }
            if (MeowVpnService.state.value.status ==
                MeowVpnService.VpnStatus.Connected
            ) {
                testMessage = when {
                    code == 204 -> "连通测试：204"
                    code != null -> "连通测试失败：HTTP $code"
                    else -> "连通测试失败：$lastError"
                }
            }
            testing = false
        }
    }

    // Auto-run the connectivity test once per successful connection so
    // the result is on screen without any tapping (CI screenshot).
    LaunchedEffect(connected) {
        if (connected) {
            delay(800)
            runConnectivityTest()
        } else {
            testMessage = null
        }
    }

    // CI hook: import sub_url (memory only) and optionally auto-connect.
    LaunchedEffect(launchParams.nonce) {
        val subUrl = launchParams.subUrl
        if (subUrl == null && !launchParams.autoConnect) return@LaunchedEffect
        // Show the VPN permission dialog immediately, in parallel with
        // the subscription download, so it is not delayed by the fetch.
        if (launchParams.autoConnect) onPrepareVpn()
        var imported: List<Node>? = null
        if (subUrl != null) {
            importing = true
            importMessage = "正在导入订阅…"
            imported = try {
                withContext(Dispatchers.IO) { SubscriptionFetcher.fetch(subUrl) }
            } catch (e: Exception) {
                importMessage = "订阅导入失败：${e.message ?: e.javaClass.simpleName}"
                null
            }
            importing = false
            if (imported != null) {
                nodes = imported
                selected = imported.first().name
                // CI-injected subscription: do not persist anything.
                persistEnabled = false
                importMessage = "已导入 ${imported.size} 个节点"
            }
        }
        if (launchParams.autoConnect) {
            // If a subscription was injected but failed to import, do
            // not fall back to demo/saved nodes: surface the failure.
            val toConnect = imported ?: if (subUrl == null) nodes else emptyList()
            if (toConnect.isNotEmpty()) {
                onConnect(toConnect, mode, toConnect.first().name)
            }
        }
    }

    Column(
        Modifier.fillMaxSize().background(Bg).padding(20.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Image(
                painter = painterResource(R.drawable.logo),
                contentDescription = "MeowProxy",
                modifier = Modifier.size(56.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .border(2.dp, Pink3, RoundedCornerShape(18.dp)),
                contentScale = ContentScale.Fit,
            )
            Spacer(Modifier.width(12.dp))
            Column {
                Text(
                    "MeowProxy", color = Ink,
                    fontWeight = FontWeight.Bold, fontSize = 19.sp,
                )
                Text("让通知准时到达 ♡", color = Pink, fontSize = 12.sp)
            }
        }

        Spacer(Modifier.height(26.dp))
        Text(
            when {
                connected -> "已连接 · ${selected ?: ""}"
                connecting -> "连接中…"
                else -> "未连接"
            },
            color = Ink, fontSize = 26.sp, fontWeight = FontWeight.Bold,
        )
        Text(
            if (connected) "通知守护开启，推送直连，切换节点不断连"
            else "选择一个节点，点开关开始",
            color = Muted, fontSize = 13.sp,
        )
        if (vpnState.status == MeowVpnService.VpnStatus.Error &&
            vpnState.message.isNotBlank()
        ) {
            Spacer(Modifier.height(6.dp))
            Text(
                "连接失败：${vpnState.message}",
                color = Pink2, fontSize = 14.sp, fontWeight = FontWeight.Bold,
            )
        }
        if (importMessage != null) {
            Spacer(Modifier.height(6.dp))
            Text(importMessage!!, color = Pink, fontSize = 13.sp)
        }
        if (testMessage != null) {
            Spacer(Modifier.height(6.dp))
            Text(
                testMessage!!,
                color = if (testMessage == "连通测试：204") Accent2 else Pink2,
                fontSize = 16.sp, fontWeight = FontWeight.Bold,
            )
        }

        Spacer(Modifier.height(18.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(
                "rule" to "规则", "global" to "Global", "direct" to "Direct",
            ).forEach { (key, label) ->
                FilterChip(
                    selected = mode == key,
                    onClick = { mode = key },
                    label = { Text(label) },
                )
            }
            Spacer(Modifier.weight(1f))
            Button(
                onClick = { showImport = true },
                enabled = !importing,
            ) { Text(if (importing) "导入中…" else "导入订阅") }
        }

        Spacer(Modifier.height(14.dp))
        Card(
            colors = CardDefaults.cardColors(containerColor = Panel2),
            shape = RoundedCornerShape(22.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(16.dp)) {
                Text("♡ 通知守护已开启", color = Pink, fontWeight = FontWeight.Bold)
                Text(
                    "推送通道（FCM）直连，切换节点不断开现有连接，Telegram 通知不再迟到。",
                    color = Muted, fontSize = 13.sp,
                )
            }
        }

        Spacer(Modifier.height(14.dp))
        LazyColumn(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.weight(1f),
        ) {
            items(nodes) { node ->
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = if (node.name == selected) Panel2 else Panel
                    ),
                    shape = RoundedCornerShape(22.dp),
                    modifier = Modifier.fillMaxWidth()
                        .clickable {
                            selected = node.name
                            persist(nodes, node.name)
                        },
                ) {
                    Column(Modifier.padding(18.dp)) {
                        Row {
                            Text(
                                node.protocol.uppercase(), color = Accent,
                                fontSize = 11.sp, fontWeight = FontWeight.Bold,
                            )
                            Spacer(Modifier.weight(1f))
                            Text(
                                node.latencyMs?.let { "$it ms" } ?: "未测速",
                                color = if ((node.latencyMs ?: 999) < 150) {
                                    Accent2
                                } else {
                                    Muted
                                },
                                fontSize = 13.sp,
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            node.name, color = Ink,
                            fontWeight = FontWeight.Bold, fontSize = 16.sp,
                        )
                        Text(
                            "${node.server}:${node.port}",
                            color = Muted, fontSize = 13.sp,
                        )
                        if (node.name == selected) {
                            Text(
                                "♡ 已选中", color = Pink, fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(16.dp))
        if (connected) {
            OutlinedButton(
                onClick = { runConnectivityTest() },
                enabled = !testing,
                modifier = Modifier.fillMaxWidth().height(48.dp),
                shape = RoundedCornerShape(22.dp),
            ) {
                Text(if (testing) "测试中…" else "测试连接")
            }
            Spacer(Modifier.height(10.dp))
        }
        Button(
            onClick = {
                if (connected || connecting) {
                    onDisconnect()
                } else {
                    onConnect(nodes, mode, selected)
                }
            },
            enabled = nodes.isNotEmpty(),
            modifier = Modifier.fillMaxWidth().height(54.dp),
            shape = RoundedCornerShape(22.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = if (connected) Pink2 else Pink,
                contentColor = Color.White,
            ),
        ) {
            Text(
                when {
                    connected -> "断开连接"
                    connecting -> "取消连接"
                    else -> "连接"
                },
                fontSize = 16.sp, fontWeight = FontWeight.Bold,
            )
        }
    }

    if (showImport) {
        ImportDialog(
            initialUrl = savedSubUrl ?: "",
            onDismiss = { showImport = false },
            onImported = { imported, sourceUrl ->
                if (imported.isNotEmpty()) {
                    nodes = imported
                    selected = imported.first().name
                    persistEnabled = true
                    if (sourceUrl != null) savedSubUrl = sourceUrl
                    NodeStore.save(
                        context, imported, imported.first().name, savedSubUrl,
                    )
                    importMessage = "已导入 ${imported.size} 个节点"
                }
                showImport = false
            },
        )
    }
}

@Composable
fun ImportDialog(
    initialUrl: String,
    onDismiss: () -> Unit,
    onImported: (List<Node>, String?) -> Unit,
) {
    var url by remember { mutableStateOf(initialUrl) }
    var text by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("导入订阅") },
        text = {
            Column {
                OutlinedTextField(
                    value = url, onValueChange = { url = it },
                    label = { Text("订阅 URL") }, singleLine = true,
                    enabled = !busy,
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = text, onValueChange = { text = it },
                    label = { Text("或粘贴节点链接 / Clash YAML") },
                    minLines = 4, enabled = !busy,
                )
                if (error != null) {
                    Spacer(Modifier.height(10.dp))
                    Text(error!!, color = Pink2, fontSize = 13.sp)
                }
                if (busy) {
                    Spacer(Modifier.height(10.dp))
                    Text("正在拉取订阅…", color = Muted, fontSize = 13.sp)
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !busy,
                onClick = {
                    val trimmedUrl = url.trim()
                    val trimmedText = text.trim()
                    when {
                        trimmedText.isNotEmpty() -> {
                            val parsed = NodeParser.parseSubscription(trimmedText)
                            if (parsed.isEmpty()) {
                                error = "没有识别到节点，请检查粘贴内容"
                            } else {
                                onImported(parsed, null)
                            }
                        }
                        trimmedUrl.isNotEmpty() -> {
                            busy = true
                            error = null
                            scope.launch {
                                try {
                                    val fetched = withContext(Dispatchers.IO) {
                                        SubscriptionFetcher.fetch(trimmedUrl)
                                    }
                                    onImported(fetched, trimmedUrl)
                                } catch (e: Exception) {
                                    error = "导入失败：" +
                                        (e.message ?: e.javaClass.simpleName)
                                } finally {
                                    busy = false
                                }
                            }
                        }
                        else -> error = "请填写订阅 URL 或粘贴节点链接"
                    }
                },
            ) { Text(if (busy) "导入中…" else "导入") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !busy) { Text("取消") }
        },
    )
}
