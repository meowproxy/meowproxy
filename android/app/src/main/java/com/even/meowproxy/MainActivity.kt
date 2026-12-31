package com.even.meowproxy

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.material3.Switch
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

// MeowProxy UI — pink-white, rounded and cute
const val APP_VERSION = "27.0.1.2-alpha"
// Public free node pool (quality not guaranteed); no private links baked in.
const val POOL_FILTER_URL =
    "https://cheneva283-ops.github.io/pool-filter/nodes.txt"
private const val AUTO_UPDATE_INTERVAL_MS = 6L * 60 * 60 * 1000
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
    // CI real-screenshot hooks (emulator): force UI language / About.
    val uiLang: String? = null,
    val openAbout: Boolean = false,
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
            MeowVpnService.reportError(
                                I18n.t(AppSettings.language(this), "vpnDenied")
                            )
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
                                I18n.t(
                                    AppSettings.language(this), "configFail",
                                    "error" to (e.message ?: e.javaClass.simpleName),
                                )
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
            uiLang = intent?.getStringExtra(EXTRA_UI_LANG)
                ?.takeIf { it in setOf("zh", "en", "ja", "ko", "ru") },
            openAbout = intent?.getBooleanExtra(EXTRA_OPEN_ABOUT, false)
                ?: false,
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
        const val EXTRA_UI_LANG = "ui_lang"
        const val EXTRA_OPEN_ABOUT = "open_about"
    }
}

private fun demoNodes(lang: String): List<Node> = listOf(
    Node(I18n.t(lang, "demoTokyo"), "vmess", "example.com", 443, latencyMs = 38),
    Node(I18n.t(lang, "demoSingapore"), "vless", "example.com", 443, latencyMs = 72),
    Node(I18n.t(lang, "demoLA"), "hysteria2", "example.com", 443, latencyMs = 141),
)

/** Localise MPERR-coded fetch errors; other messages pass through. */
fun localizeError(lang: String, e: Exception): String {
    val msg = e.message ?: return e.javaClass.simpleName
    if (!msg.startsWith("MPERR:")) return msg
    val parts = msg.removePrefix("MPERR:").split(":")
    val code = parts.getOrNull(1)
    return if (code != null) {
        I18n.t(lang, parts[0], "code" to code)
    } else {
        I18n.t(lang, parts[0])
    }
}

/** Status message kept as key+arg so it re-renders on language switch. */
data class UiMsg(val key: String, val arg: String = "") {
    fun render(lang: String): String =
        if (arg.isEmpty()) I18n.t(lang, key)
        else I18n.t(lang, key, "count" to arg, "code" to arg, "error" to arg)
}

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
    val appSettings = remember { AppSettings.load(context) }
    var lang by remember {
        mutableStateOf(launchParams.uiLang ?: appSettings.language)
    }
    var autoUpdate by remember { mutableStateOf(appSettings.autoUpdate) }
    var lastSubUpdate by remember { mutableStateOf(appSettings.lastSubUpdate) }
    var showAbout by remember { mutableStateOf(launchParams.openAbout) }
    fun tr(key: String, vararg vars: Pair<String, Any>): String =
        I18n.t(lang, key, *vars)
    var nodes by remember {
        mutableStateOf(saved.nodes.ifEmpty { demoNodes(appSettings.language) })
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
    var importMessage by remember { mutableStateOf<UiMsg?>(null) }
    var testMessage by remember { mutableStateOf<UiMsg?>(null) }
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
        testMessage = UiMsg("testing")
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
                    code == 204 -> UiMsg("testOk")
                    code != null -> UiMsg("testFailHttp", code.toString())
                    else -> UiMsg("testFail", lastError)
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

    // Subscription auto-update: on launch, if enabled and the saved
    // subscription is older than 6h, refresh it. Failure keeps the
    // existing nodes and only updates the status line.
    LaunchedEffect(Unit) {
        val url = savedSubUrl
        if (!autoUpdate || url.isNullOrBlank() || !persistEnabled ||
            launchParams.subUrl != null ||
            System.currentTimeMillis() - lastSubUpdate <
            AUTO_UPDATE_INTERVAL_MS
        ) {
            return@LaunchedEffect
        }
        importing = true
        try {
            val fetched = withContext(Dispatchers.IO) {
                SubscriptionFetcher.fetch(url)
            }
            val keepSelected = selected
            nodes = fetched
            selected = fetched.firstOrNull { it.name == keepSelected }?.name
                ?: fetched.first().name
            lastSubUpdate = System.currentTimeMillis()
            AppSettings.saveLastSubUpdate(context, lastSubUpdate)
            NodeStore.save(context, fetched, selected, url)
            importMessage = UiMsg("autoUpdated", fetched.size.toString())
        } catch (e: Exception) {
            importMessage = UiMsg("autoUpdateFail", localizeError(lang, e))
        } finally {
            importing = false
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
            importMessage = UiMsg("connectingSub")
            imported = try {
                withContext(Dispatchers.IO) { SubscriptionFetcher.fetch(subUrl) }
            } catch (e: Exception) {
                importMessage = UiMsg("subImportFail", localizeError(lang, e))
                null
            }
            importing = false
            if (imported != null) {
                nodes = imported
                selected = imported.first().name
                // CI-injected subscription: do not persist anything.
                persistEnabled = false
                importMessage = UiMsg("importedCount", imported.size.toString())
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
                Text(tr("brandSub") + " ♡", color = Pink, fontSize = 12.sp)
            }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { showAbout = true }) {
                Text("♡ " + tr("navAbout"), color = Pink)
            }
        }

        Spacer(Modifier.height(26.dp))
        Text(
            when {
                connected -> tr("heroConnected", "name" to (selected ?: ""))
                connecting -> tr("connecting")
                else -> tr("disconnected")
            },
            color = Ink, fontSize = 26.sp, fontWeight = FontWeight.Bold,
        )
        Text(
            if (connected) tr("heroSubOn") else tr("heroSubOff"),
            color = Muted, fontSize = 13.sp,
        )
        if (vpnState.status == MeowVpnService.VpnStatus.Error &&
            vpnState.message.isNotBlank()
        ) {
            Spacer(Modifier.height(6.dp))
            Text(
                tr("connectFail", "error" to vpnState.message),
                color = Pink2, fontSize = 14.sp, fontWeight = FontWeight.Bold,
            )
        }
        if (importMessage != null) {
            Spacer(Modifier.height(6.dp))
            Text(importMessage!!.render(lang), color = Pink, fontSize = 13.sp)
        }
        if (testMessage != null) {
            Spacer(Modifier.height(6.dp))
            Text(
                testMessage!!.render(lang),
                color = if (testMessage?.key == "testOk") Accent2 else Pink2,
                fontSize = 16.sp, fontWeight = FontWeight.Bold,
            )
        }

        Spacer(Modifier.height(18.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(
                "rule" to tr("modeRule"), "global" to "Global", "direct" to "Direct",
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
            ) { Text(if (importing) tr("importing") else tr("importSub")) }
        }

        Spacer(Modifier.height(14.dp))
        Card(
            colors = CardDefaults.cardColors(containerColor = Panel),
            shape = RoundedCornerShape(22.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(16.dp)) {
                Text(
                    tr("settingsTitle"), color = Pink,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(8.dp))
                Text(tr("language"), color = Muted, fontSize = 13.sp)
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                ) {
                    I18n.languages.forEach { (code, label) ->
                        FilterChip(
                            selected = lang == code,
                            onClick = {
                                lang = code
                                AppSettings.saveLanguage(context, code)
                                if (!persistEnabled) {
                                    val keep = selected
                                    nodes = demoNodes(code)
                                    selected = nodes.firstOrNull {
                                        it.name == keep
                                    }?.name ?: nodes.first().name
                                }
                            },
                            label = { Text(label, fontSize = 12.sp) },
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(tr("autoUpdate"), color = Ink, fontSize = 14.sp)
                        Text(
                            tr("autoUpdateHintAndroid"),
                            color = Muted, fontSize = 12.sp,
                        )
                    }
                    Switch(
                        checked = autoUpdate,
                        onCheckedChange = {
                            autoUpdate = it
                            AppSettings.saveAutoUpdate(context, it)
                        },
                    )
                }
            }
        }

        Spacer(Modifier.height(14.dp))
        Card(
            colors = CardDefaults.cardColors(containerColor = Panel2),
            shape = RoundedCornerShape(22.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(16.dp)) {
                Text(tr("noticeTitle"), color = Pink, fontWeight = FontWeight.Bold)
                Text(
                    tr("noticeBodyAndroid"),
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
                            val changed = selected != node.name
                            selected = node.name
                            persist(nodes, node.name)
                            // Switch while connected: reload the core
                            // with the new selection (SSTP endpoints
                            // only exist for the selected node).
                            if (changed && connected) {
                                onConnect(nodes, mode, node.name)
                            }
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
                                node.latencyMs?.let { "$it ms" } ?: tr("notTested"),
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
                                tr("selected"), color = Pink, fontSize = 13.sp,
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
                Text(if (testing) tr("testing") else tr("testConn"))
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
                    connected -> tr("disconnect")
                    connecting -> tr("cancelConnect")
                    else -> tr("connect")
                },
                fontSize = 16.sp, fontWeight = FontWeight.Bold,
            )
        }
    }

    if (showImport) {
        ImportDialog(
            lang = lang,
            initialUrl = savedSubUrl ?: "",
            onDismiss = { showImport = false },
            onImported = { imported, sourceUrl ->
                if (imported.isNotEmpty()) {
                    nodes = imported
                    selected = imported.first().name
                    persistEnabled = true
                    if (sourceUrl != null) {
                        savedSubUrl = sourceUrl
                        lastSubUpdate = System.currentTimeMillis()
                        AppSettings.saveLastSubUpdate(context, lastSubUpdate)
                    }
                    NodeStore.save(
                        context, imported, imported.first().name, savedSubUrl,
                    )
                    importMessage =
                        UiMsg("importedCount", imported.size.toString())
                }
                showImport = false
            },
        )
    }

    if (showAbout) {
        AboutDialog(lang = lang, onDismiss = { showAbout = false })
    }
}

@Composable
fun AboutDialog(lang: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    fun tr(key: String, vararg vars: Pair<String, Any>): String =
        I18n.t(lang, key, *vars)
    fun open(url: String) {
        runCatching {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse(url))
            )
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("aboutTitle")) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Image(
                    painter = painterResource(R.drawable.logo),
                    contentDescription = "MeowProxy",
                    modifier = Modifier.size(84.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .border(2.dp, Pink3, RoundedCornerShape(24.dp)),
                    contentScale = ContentScale.Fit,
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    tr("aboutVersion", "version" to APP_VERSION),
                    color = Pink, fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(14.dp))
                listOf(
                    "aboutWebsite" to "https://meowproxy.github.io",
                    "aboutRepo" to "https://github.com/meowproxy/meowproxy",
                    "aboutFeedback" to "https://t.me/meowproxy_feedback_bot",
                ).forEach { (key, url) ->
                    OutlinedButton(
                        onClick = { open(url) },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp),
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(tr(key), color = Pink, fontWeight = FontWeight.Bold)
                            Text(url, color = Muted, fontSize = 11.sp)
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }
                Text(tr("aboutLicense"), color = Ink, fontSize = 13.sp)
                Spacer(Modifier.height(8.dp))
                Text(tr("aboutCore"), color = Ink, fontSize = 13.sp)
                Spacer(Modifier.height(8.dp))
                Text(tr("aboutDisclaimer"), color = Muted, fontSize = 13.sp)
                Spacer(Modifier.height(8.dp))
                Text(tr("aboutAlpha"), color = Pink2, fontSize = 13.sp)
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) { Text(tr("close")) }
        },
    )
}

@Composable
fun ImportDialog(
    lang: String,
    initialUrl: String,
    onDismiss: () -> Unit,
    onImported: (List<Node>, String?) -> Unit,
) {
    var url by remember { mutableStateOf(initialUrl) }
    var text by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    fun tr(key: String, vararg vars: Pair<String, Any>): String =
        I18n.t(lang, key, *vars)

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(tr("importTitle")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(
                    value = url, onValueChange = { url = it },
                    label = { Text(tr("subUrl")) }, singleLine = true,
                    enabled = !busy,
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = text, onValueChange = { text = it },
                    label = { Text(tr("pasteLabelYaml")) },
                    minLines = 4, enabled = !busy,
                )
                if (error != null) {
                    Spacer(Modifier.height(10.dp))
                    Text(error!!, color = Pink2, fontSize = 13.sp)
                }
                if (busy) {
                    Spacer(Modifier.height(10.dp))
                    Text(tr("fetchingSub"), color = Muted, fontSize = 13.sp)
                }
                Spacer(Modifier.height(12.dp))
                OutlinedButton(
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        busy = true
                        error = null
                        scope.launch {
                            try {
                                val fetched = withContext(Dispatchers.IO) {
                                    SubscriptionFetcher.fetch(POOL_FILTER_URL)
                                }
                                onImported(fetched, POOL_FILTER_URL)
                            } catch (e: Exception) {
                                error = tr(
                                    "importFail",
                                    "error" to localizeError(lang, e),
                                )
                            } finally {
                                busy = false
                            }
                        }
                    },
                ) { Text(tr("poolBtn")) }
                Spacer(Modifier.height(6.dp))
                Text(tr("poolNote"), color = Muted, fontSize = 12.sp)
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
                                error = tr("noNodeRecognized")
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
                                    error = tr(
                                        "importFail",
                                        "error" to localizeError(lang, e),
                                    )
                                } finally {
                                    busy = false
                                }
                            }
                        }
                        else -> error = tr("fillUrlOrPaste")
                    }
                },
            ) { Text(if (busy) tr("importing") else tr("import")) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !busy) { Text(tr("cancel")) }
        },
    )
}
