package com.kranos.sshproxyvpn

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.kranos.sshproxyvpn.data.ServerProfile
import com.kranos.sshproxyvpn.data.ServerProfilesApi
import com.kranos.sshproxyvpn.data.ServerProfileStore
import com.kranos.sshproxyvpn.data.ConfigStore
import com.kranos.sshproxyvpn.data.InstalledApp
import com.kranos.sshproxyvpn.data.InstalledAppsRepository
import com.kranos.sshproxyvpn.data.VpnConfig
import com.kranos.sshproxyvpn.vpn.SshVpnService
import com.kranos.sshproxyvpn.vpn.VPN_STATE_ACTION
import com.kranos.sshproxyvpn.vpn.VpnConnectionStatus
import com.kranos.sshproxyvpn.vpn.VpnStateStore
import com.kranos.sshproxyvpn.vpn.VpnUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.foundation.Image
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource

class MainActivity : ComponentActivity() {
    private var pendingConfig: VpnConfig? = null

    private val vpnPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            pendingConfig?.let { startVpnService(it) }
        } else {
            toast("VPN permission was not granted")
        }
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* Optional permission result. */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (Build.VERSION.SDK_INT >= 33) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        setContent {
            SshProxyVpnTheme {
                AppScreen(
                    onConnect = { config ->
                        var started = false
                        runCatching { config.requireValid() }
                            .onSuccess { validConfig ->
                                ConfigStore(this@MainActivity).save(validConfig)
                                requestVpn(validConfig)
                                started = true
                            }
                            .onFailure { toast(it.message ?: "Invalid config") }
                        started
                    },
                    onDisconnect = { stopVpnService() }
                )
            }
        }

    private fun requestVpn(config: VpnConfig) {
        pendingConfig = config
        val prepareIntent = VpnService.prepare(this)
        if (prepareIntent != null) {
            vpnPermissionLauncher.launch(prepareIntent)
        } else {
            startVpnService(config)
        }
    }

    private fun startVpnService(config: VpnConfig) {
        ContextCompat.startForegroundService(
            this,
            SshVpnService.connectIntent(this, config)
        )
        toast("Starting VPN")
    }

    private fun stopVpnService() {
        startService(SshVpnService.disconnectIntent(this))
        toast("Stopping VPN")
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }
}

@Composable
private fun SshProxyVpnTheme(content: @Composable () -> Unit) {
    val scheme: ColorScheme = darkColorScheme(
        primary = NeonCyan,
        secondary = NeonPurple,
        tertiary = NeonPink,
        background = Ink,
        surface = Panel,
        surfaceVariant = PanelSoft,
        onPrimary = Color(0xFF031317),
        onSecondary = Color.White,
        onTertiary = Color.White,
        onBackground = TextStrong,
        onSurface = TextStrong,
        onSurfaceVariant = TextMuted,
        outline = Color(0xFF334155)
    )
    MaterialTheme(colorScheme = scheme, content = content)
}

private enum class AppTab(val label: String, val icon: String) {
    Settings("Settings", "⚙"),
    Home("Home", "⌂")
}

@Composable
private fun AppScreen(
    onConnect: (VpnConfig) -> Boolean,
    onDisconnect: () -> Unit
) {
    val context = LocalContext.current
    val store = remember { ConfigStore(context) }
    val profileStore = remember { ServerProfileStore(context) }
    var selectedTab by rememberSaveable { mutableStateOf(AppTab.Home) }
    var config by remember { mutableStateOf(store.load()) }
    var servers by remember { mutableStateOf(profileStore.loadProfiles()) }
    var selectedServerId by rememberSaveable { mutableStateOf(profileStore.getSelectedId()) }
    var serverUrl by rememberSaveable { mutableStateOf(profileStore.getUrl()) }
    var profilesLoading by remember { mutableStateOf(false) }
    var profilesError by remember { mutableStateOf<String?>(null) }
    var profileRefreshToken by remember { mutableStateOf(0) }
    var apps by remember { mutableStateOf<List<InstalledApp>>(emptyList()) }
    var appsLoading by remember { mutableStateOf(true) }
    var appsQuery by rememberSaveable { mutableStateOf("") }
    var vpnState by remember { mutableStateOf(VpnStateStore.load(context)) }

    val activeServer = servers.firstOrNull { it.id == selectedServerId } ?: servers.firstOrNull()

    fun applyServer(server: ServerProfile) {
        selectedServerId = server.id
        profileStore.setSelectedId(server.id)
        config = config.copy(
            sshHost = server.host,
            sshPort = server.sshPort,
            dnsServer = server.dns,
            mtu = server.mtu.toString()
        )
        store.save(config)
    }

    suspend fun refreshProfiles() {
        profilesLoading = true
        profilesError = null
        val result = runCatching { withContext(Dispatchers.IO) { ServerProfilesApi().load(serverUrl.trim()) } }
        result.onSuccess { loaded ->
            servers = loaded
            profileStore.saveProfiles(loaded)
            val selected = loaded.firstOrNull { it.id == selectedServerId } ?: loaded.firstOrNull()
            if (selected != null) applyServer(selected)
            profilesError = if (loaded.isEmpty()) "The JSON did not contain any valid server profiles." else null
        }.onFailure { throwable ->
            profilesError = throwable.message ?: "Could not load server profiles"
            servers = profileStore.loadProfiles()
            val selected = servers.firstOrNull { it.id == selectedServerId } ?: servers.firstOrNull()
            if (selected != null) applyServer(selected)
        }
        profilesLoading = false
    }

    LaunchedEffect(Unit) {
        val initialServer = servers.firstOrNull { it.id == selectedServerId } ?: servers.firstOrNull()
        if (initialServer != null) applyServer(initialServer)
        if (servers.isEmpty()) refreshProfiles()
        appsLoading = true
        val loadedApps = withContext(Dispatchers.IO) { InstalledAppsRepository(context).loadInstalledApps() }
        apps = loadedApps
        val validPackages = loadedApps.mapTo(mutableSetOf()) { it.packageName }
        config = config.copy(selectedApps = config.selectedApps.filterTo(mutableSetOf()) { it in validPackages })
        appsLoading = false
    }

    LaunchedEffect(profileRefreshToken) {
        if (profileRefreshToken > 0) refreshProfiles()
    }

    DisposableEffect(context) {
        vpnState = VpnStateStore.load(context)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                vpnState = VpnStateStore.fromIntent(intent)
            }
        }
        ContextCompat.registerReceiver(context, receiver, IntentFilter(VPN_STATE_ACTION), ContextCompat.RECEIVER_NOT_EXPORTED)
        onDispose { runCatching { context.unregisterReceiver(receiver) } }
    }

    ModernShell(selectedTab = selectedTab, onTabSelected = { selectedTab = it }) { innerModifier ->
        when (selectedTab) {
            AppTab.Settings -> SettingsPage(
                modifier = innerModifier,
                config = config,
                serverUrl = serverUrl,
                profilesLoading = profilesLoading,
                profilesError = profilesError,
                apps = apps,
                appsLoading = appsLoading,
                appsQuery = appsQuery,
                onAppsQueryChange = { appsQuery = it },
                onServerUrlChange = { value -> serverUrl = value; profileStore.setUrl(value) },
                onRefreshProfiles = { serverUrl = serverUrl.trim(); profileStore.setUrl(serverUrl); profileRefreshToken++ },
                onConfigChange = { config = it; store.save(it) },
                onToggleApp = { pkg ->
                    config = if (pkg in config.selectedApps) config.copy(selectedApps = config.selectedApps - pkg)
                    else config.copy(selectedApps = config.selectedApps + pkg)
                    store.save(config)
                },
                onSelectAllVisible = { visibleApps ->
                    config = config.copy(selectedApps = config.selectedApps + visibleApps.map { it.packageName })
                    store.save(config)
                },
                onClearApps = { config = config.copy(selectedApps = emptySet()); store.save(config) }
            )
            AppTab.Home -> HomePage(
                modifier = innerModifier,
                config = config,
                servers = servers,
                selectedServerId = activeServer?.id,
                installedAppCount = apps.size,
                vpnState = vpnState,
                onConfigChange = { config = it; store.save(it) },
                onServerSelected = { applyServer(it) },
                onPrimaryAction = {
                    when {
                        vpnState.status.isActive || vpnState.status == VpnConnectionStatus.DISCONNECTING -> {
                            onDisconnect()
                            vpnState = VpnUiState(VpnConnectionStatus.DISCONNECTING, "Stopping VPN...")
                        }
                        else -> {
                            val started = onConnect(config)
                            if (started) vpnState = VpnUiState(VpnConnectionStatus.CONNECTING, "Preparing tunnel...")
                        }
                    }
                }
            )
        }
    }
}

@Composable
private fun ModernShell(
    selectedTab: AppTab,
    onTabSelected: (AppTab) -> Unit,
    content: @Composable (Modifier) -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(
                        Color(0xFF050713),
                        Color(0xFF0B1025),
                        Color(0xFF120B2D),
                        Color(0xFF071522)
                    )
                )
            )
    ) {
        GlowOrb(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 26.dp, end = 20.dp),
            size = 210,
            colors = listOf(Color(0x6638BDF8), Color(0x0022D3EE))
        )
        GlowOrb(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(bottom = 86.dp, start = 12.dp),
            size = 230,
            colors = listOf(Color(0x665B21B6), Color(0x00F472B6))
        )

        Scaffold(
            containerColor = Color.Transparent,
            bottomBar = {
                BottomNav(selectedTab = selectedTab, onTabSelected = onTabSelected)
            }
        ) { padding ->
            content(
                Modifier
                    .fillMaxSize()
                    .padding(padding)
            )
        }
    }
}

@Composable
private fun HomePage(
    modifier: Modifier,
    config: VpnConfig,
    servers: List<ServerProfile>,
    selectedServerId: String?,
    installedAppCount: Int,
    vpnState: VpnUiState,
    onConfigChange: (VpnConfig) -> Unit,
    onServerSelected: (ServerProfile) -> Unit,
    onPrimaryAction: () -> Unit
) {
    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Header()
        HeroCard(
            config = config,
            installedAppCount = installedAppCount,
            vpnState = vpnState,
            onPrimaryAction = onPrimaryAction
        )

        ModernCard {
            SectionHeader(
                eyebrow = "SSH credentials",
                title = "Connection login",
                subtitle = "Enter the SSH username and password used by the selected server."
            )
            TwoColumns {
                WeightedTextField(
                    value = config.sshUsername,
                    label = "Username",
                    placeholder = "SSH username",
                    onValueChange = { onConfigChange(config.copy(sshUsername = it)) }
                )
                PasswordTextField(
                    value = config.sshPassword,
                    label = "Password",
                    placeholder = "SSH password",
                    onValueChange = { onConfigChange(config.copy(sshPassword = it)) }
                )
            }
        }

        ModernCard {
            SectionHeader(
                eyebrow = "Servers",
                title = "Server profiles",
                subtitle = "Profiles are loaded from your JSON URL. Select a server for this SSH VPN connection."
            )
            if (servers.isEmpty()) {
                Text("No server profiles loaded yet. Put your JSON URL in Settings.", color = TextMuted)
            } else {
                servers.forEach { server ->
                    ServerRow(
                        server = server,
                        selected = server.id == selectedServerId,
                        onClick = { onServerSelected(server) }
                    )
                }
            }
        }

        ModernCard {
            SectionHeader(
                eyebrow = "Routing",
                title = "Advanced routing",
                subtitle = "Use the default settings(Recommended)."
            )
            TwoColumns {
                WeightedTextField(
                    value = config.dnsServer,
                    label = "DNS",
                    placeholder = "1.1.1.1",
                    onValueChange = { onConfigChange(config.copy(dnsServer = it)) }
                )
                WeightedTextField(
                    value = config.mtu,
                    label = "MTU",
                    placeholder = "1500",
                    keyboardType = KeyboardType.Number,
                    onValueChange = { onConfigChange(config.copy(mtu = it.filter(Char::isDigit))) }
                )
            }
        }
    }
}
@Composable
private fun SettingsPage(
    modifier: Modifier,
    config: VpnConfig,
    serverUrl: String,
    profilesLoading: Boolean,
    profilesError: String?,
    apps: List<InstalledApp>,
    appsLoading: Boolean,
    appsQuery: String,
    onAppsQueryChange: (String) -> Unit,
    onServerUrlChange: (String) -> Unit,
    onRefreshProfiles: () -> Unit,
    onConfigChange: (VpnConfig) -> Unit,
    onToggleApp: (String) -> Unit,
    onSelectAllVisible: (List<InstalledApp>) -> Unit,
    onClearApps: () -> Unit
) {
    val visibleApps = remember(apps, appsQuery) {
        val query = appsQuery.trim().lowercase()
        if (query.isEmpty()) {
            apps
        } else {
            apps.filter {
                it.label.lowercase().contains(query) || it.packageName.lowercase().contains(query)
            }
        }
    }

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Header()
        ModernCard {
            SectionHeader(
                eyebrow = "Server source",
                title = "Profiles JSON",
                subtitle = "Host a simple JSON file with server location, address and SSH port."
            )
            AppTextField(
                value = serverUrl,
                label = "JSON URL",
                placeholder = "https://example.com/ssh-servers.json",
                onValueChange = onServerUrlChange
            )
            Button(
                onClick = onRefreshProfiles,
                enabled = !profilesLoading,
                modifier = Modifier.fillMaxWidth().height(50.dp),
                shape = RoundedCornerShape(18.dp),
                colors = ButtonDefaults.buttonColors(containerColor = NeonCyan)
            ) {
                if (profilesLoading) CircularProgressIndicator(modifier = Modifier.size(19.dp), strokeWidth = 2.dp)
                else Text("Refresh server profiles", color = Color(0xFF031018), fontWeight = FontWeight.Black)
            }
            if (!profilesError.isNullOrBlank()) {
                Text(profilesError, color = Color(0xFFFFB4B4), style = MaterialTheme.typography.bodySmall)
            }
        }

        ModernCard {
            SectionHeader(
                eyebrow = "Connection",
                title = "Reconnect behavior",
                subtitle = "The VPN will retry automatically when a connection attempt fails. Default is 10 reconnects."
            )
            TwoColumns {
                WeightedTextField(
                    value = config.reconnectAttempts.toString(),
                    label = "Reconnects",
                    placeholder = "10",
                    keyboardType = KeyboardType.Number,
                    onValueChange = { value ->
                        val digits = value.filter(Char::isDigit)
                        val attempts = digits.toIntOrNull()?.coerceIn(0, 100) ?: 0
                        onConfigChange(config.copy(reconnectAttempts = attempts))
                    }
                )
            }
            Text(
                text = "0 disables retries. Values above 100 are limited to 100.",
                color = TextMuted,
                style = MaterialTheme.typography.bodySmall
            )
        }

        ModernCard {
            SectionHeader(
                eyebrow = "Per-app VPN",
                title = "Choose routed apps",
                subtitle = if (config.selectedApps.isEmpty()) {
                    "No app selected: global VPN mode. This VPN app is excluded automatically."
                } else {
                    "Only selected apps will use the VPN tunnel."
                }
            )
            AppTextField(
                value = appsQuery,
                label = "Search installed apps",
                placeholder = "Telegram, Chrome, package name...",
                onValueChange = onAppsQueryChange
            )
            AppSelectorToolbar(
                total = apps.size,
                visible = visibleApps.size,
                selected = config.selectedApps.size,
                onSelectVisible = { onSelectAllVisible(visibleApps) },
                onClear = onClearApps
            )
            AppSelector(
                apps = visibleApps,
                selected = config.selectedApps,
                loading = appsLoading,
                onToggle = onToggleApp
            )
        }
    }
}


@Composable
private fun ServerRow(
    server: ServerProfile,
    selected: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .clickable(onClick = onClick)
            .background(if (selected) Color(0x3315E0C4) else Color(0x44111A2E))
            .border(
                1.dp,
                if (selected) Color(0xAA15E0C4) else Color(0x1FFFFFFF),
                RoundedCornerShape(22.dp)
            )
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier
                .size(46.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(Brush.linearGradient(listOf(NeonPurple, NeonCyan))),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = server.location.take(2).uppercase().ifBlank { "SV" },
                color = Color.White,
                fontWeight = FontWeight.Black
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(server.name, color = TextStrong, fontWeight = FontWeight.Black, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                "${server.location} · ${server.host}:${server.sshPort}",
                color = TextMuted,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        LiveBadge(if (selected) "ACTIVE" else "USE")
    }
}

@Composable
private fun Header() {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Image(
            painter = painterResource(id = R.drawable.logo2),
            contentDescription = "App Logo",
            modifier = Modifier
                .size(58.dp)
                .clip(RoundedCornerShape(20.dp)),
            contentScale = ContentScale.Crop
        )

        Spacer(Modifier.width(14.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                "NewVPNSolution",
                color = Color.White,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Black,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                "High Quality VPN Servers",
                color = TextMuted,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun HeroCard(
    config: VpnConfig,
    installedAppCount: Int,
    vpnState: VpnUiState,
    onPrimaryAction: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, Color(0x4022D3EE), RoundedCornerShape(34.dp)),
        shape = RoundedCornerShape(34.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xCC0F172A)),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.linearGradient(
                        listOf(
                            when (vpnState.status) {
                                VpnConnectionStatus.CONNECTED -> Color(0x4422C55E)
                                VpnConnectionStatus.CONNECTING, VpnConnectionStatus.RECONNECTING -> Color(0x44F59E0B)
                                VpnConnectionStatus.FAILED -> Color(0x44EF4444)
                                else -> Color(0x4415E0C4)
                            },
                            Color(0x332D1B69),
                            when (vpnState.status) {
                                VpnConnectionStatus.CONNECTED -> Color(0x22F59E0B)
                                VpnConnectionStatus.CONNECTING, VpnConnectionStatus.RECONNECTING -> Color(0x225B21B6)
                                VpnConnectionStatus.FAILED -> Color(0x22F472B6)
                                else -> Color(0x22F472B6)
                            }
                        )
                    )
                )
                .padding(20.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = when (vpnState.status) {
                                VpnConnectionStatus.CONNECTED -> "Tunnel active"
                                VpnConnectionStatus.CONNECTING -> "Connecting..."
                                VpnConnectionStatus.RECONNECTING -> "Reconnecting..."
                                VpnConnectionStatus.DISCONNECTING -> "Stopping tunnel..."
                                VpnConnectionStatus.FAILED -> "Connection failed"
                                VpnConnectionStatus.DISCONNECTED -> "Ready to tunnel"
                            },
                            color = TextStrong,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Black
                        )
                        Text(
                            text = when {
                                vpnState.status != VpnConnectionStatus.DISCONNECTED -> vpnState.message
                                config.sshHost.isBlank() -> "Server profile will be assigned by API"
                                else -> "Saved server profile is ready"
                            },
                            color = TextMuted,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    LiveBadge(
                        when (vpnState.status) {
                            VpnConnectionStatus.CONNECTED -> "ONLINE"
                            VpnConnectionStatus.CONNECTING -> "CONNECTING"
                            VpnConnectionStatus.RECONNECTING -> "RECONNECTING"
                            VpnConnectionStatus.DISCONNECTING -> "STOPPING"
                            VpnConnectionStatus.FAILED -> "ERROR"
                            VpnConnectionStatus.DISCONNECTED -> "IDLE"
                        }
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    MetricChip("Mode", if (config.selectedApps.isEmpty()) "Global" else "Per-app")
                    MetricChip("Selected", config.selectedApps.size.toString())
                    MetricChip("Reconnects", config.reconnectAttempts.toString())
                }

                Button(
                    onClick = onPrimaryAction,
                    enabled = vpnState.status != VpnConnectionStatus.DISCONNECTING,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(58.dp),
                    shape = RoundedCornerShape(22.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = when (vpnState.status) {
                            VpnConnectionStatus.CONNECTED -> NeonPink
                            VpnConnectionStatus.CONNECTING, VpnConnectionStatus.RECONNECTING -> Color(0xFFF59E0B)
                            VpnConnectionStatus.FAILED -> NeonPurple
                            else -> NeonCyan
                        },
                        disabledContainerColor = Color(0xFF334155)
                    )
                ) {
                    if (vpnState.status == VpnConnectionStatus.CONNECTING || vpnState.status == VpnConnectionStatus.RECONNECTING) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                            color = Color(0xFF031018)
                        )
                        Spacer(Modifier.width(10.dp))
                    }
                    Text(
                        text = when (vpnState.status) {
                            VpnConnectionStatus.CONNECTED -> "Disconnect"
                            VpnConnectionStatus.CONNECTING -> "Connecting... Tap to stop"
                            VpnConnectionStatus.RECONNECTING -> "Reconnecting... Tap to stop"
                            VpnConnectionStatus.DISCONNECTING -> "Stopping..."
                            VpnConnectionStatus.FAILED -> "Retry connection"
                            VpnConnectionStatus.DISCONNECTED -> "Connect"
                        },
                        color = if (vpnState.status == VpnConnectionStatus.CONNECTED) Color.White else Color(0xFF031018),
                        fontWeight = FontWeight.Black,
                        style = MaterialTheme.typography.titleMedium
                    )
                }
            }
        }
    }
}
@Composable
private fun AppSelectorToolbar(
    total: Int,
    visible: Int,
    selected: Int,
    onSelectVisible: () -> Unit,
    onClear: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            "$selected selected · $visible visible · $total user apps",
            color = TextMuted,
            style = MaterialTheme.typography.bodySmall
        )
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = onSelectVisible) { Text("Select visible") }
            TextButton(onClick = onClear) { Text("Clear") }
        }
    }
}

@Composable
private fun AppSelector(
    apps: List<InstalledApp>,
    selected: Set<String>,
    loading: Boolean,
    onToggle: (String) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 260.dp, max = 480.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(Color(0x66111A2E))
            .border(1.dp, Color(0x1FFFFFFF), RoundedCornerShape(24.dp))
    ) {
        when {
            loading -> Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(260.dp),
                contentAlignment = Alignment.Center
            ) {
                Text("Loading installed apps...", color = TextMuted)
            }

            apps.isEmpty() -> Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(260.dp),
                contentAlignment = Alignment.Center
            ) {
                Text("No apps found", color = TextMuted)
            }

            else -> LazyColumn {
                items(apps, key = { it.packageName }) { app ->
                    AppRow(app = app, checked = app.packageName in selected, onClick = { onToggle(app.packageName) })
                    HorizontalDivider(color = Color(0x12FFFFFF))
                }
            }
        }
    }
}

@Composable
private fun AppRow(app: InstalledApp, checked: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AppAvatar(label = app.label, isSystem = app.isSystemApp)
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    app.label,
                    color = TextStrong,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (app.hasLauncher) {
                    Spacer(Modifier.width(6.dp))
                    TinyTag("APP")
                }
            }
            Text(
                app.packageName,
                color = Color(0xFF7C8AA5),
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Checkbox(
            checked = checked,
            onCheckedChange = { onClick() },
            colors = CheckboxDefaults.colors(checkedColor = NeonCyan, checkmarkColor = Color(0xFF031018))
        )
    }
}

@Composable
private fun BottomNav(selectedTab: AppTab, onTabSelected: (AppTab) -> Unit) {
    Surface(
        color = Color.Transparent,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp
    ) {
        NavigationBar(
            modifier = Modifier
                .padding(horizontal = 18.dp, vertical = 12.dp)
                .clip(RoundedCornerShape(28.dp))
                .border(1.dp, Color(0x22FFFFFF), RoundedCornerShape(28.dp)),
            containerColor = Color(0xE60B1224),
            tonalElevation = 0.dp
        ) {
            AppTab.entries.forEach { tab ->
                NavigationBarItem(
                    selected = selectedTab == tab,
                    onClick = { onTabSelected(tab) },
                    icon = {
                        Text(tab.icon, fontWeight = FontWeight.Black)
                    },
                    label = {
                        Text(tab.label, fontWeight = FontWeight.Bold)
                    },
                    colors = NavigationBarItemDefaults.colors(
                        selectedIconColor = Color(0xFF031018),
                        selectedTextColor = NeonCyan,
                        indicatorColor = NeonCyan,
                        unselectedIconColor = TextMuted,
                        unselectedTextColor = TextMuted
                    )
                )
            }
        }
    }
}

@Composable
private fun ModernCard(content: @Composable ColumnScope.() -> Unit) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, Color(0x1EFFFFFF), RoundedCornerShape(30.dp)),
        shape = RoundedCornerShape(30.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xCC0B1224)),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content
        )
    }
}

@Composable
private fun SectionHeader(eyebrow: String, title: String, subtitle: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(eyebrow.uppercase(), color = NeonCyan, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Black)
        Text(title, color = TextStrong, fontWeight = FontWeight.Black, style = MaterialTheme.typography.titleMedium)
        Text(subtitle, color = TextMuted, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun ModernSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(Color(0x44111A2E))
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = TextStrong, fontWeight = FontWeight.Bold)
            Text(subtitle, color = TextMuted, style = MaterialTheme.typography.bodySmall)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange, colors = switchColors())
    }
}

@Composable
private fun TwoColumns(content: @Composable RowScope.() -> Unit) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), content = content)
}

@Composable
private fun RowScope.PasswordTextField(
    value: String,
    label: String,
    placeholder: String,
    onValueChange: (String) -> Unit
) {
    var visible by rememberSaveable { mutableStateOf(false) }
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier.weight(1f),
        label = { Text(label) },
        placeholder = { Text(placeholder) },
        singleLine = true,
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        trailingIcon = {
            TextButton(onClick = { visible = !visible }) { Text(if (visible) "Hide" else "Show") }
        },
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = NeonCyan,
            unfocusedBorderColor = Color(0xFF334155),
            focusedLabelColor = NeonCyan,
            unfocusedLabelColor = TextMuted,
            cursorColor = NeonCyan,
            focusedTextColor = TextStrong,
            unfocusedTextColor = TextStrong,
            focusedPlaceholderColor = TextMuted,
            unfocusedPlaceholderColor = TextMuted
        )
    )
}

@Composable
private fun RowScope.WeightedTextField(
    value: String,
    label: String,
    placeholder: String = "",
    keyboardType: KeyboardType = KeyboardType.Text,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    onValueChange: (String) -> Unit
) {
    AppTextField(
        value = value,
        label = label,
        placeholder = placeholder,
        keyboardType = keyboardType,
        visualTransformation = visualTransformation,
        onValueChange = onValueChange,
        modifier = Modifier.weight(1f)
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppTextField(
    value: String,
    label: String,
    placeholder: String = "",
    keyboardType: KeyboardType = KeyboardType.Text,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier.fillMaxWidth()
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        label = { Text(label) },
        placeholder = { Text(placeholder) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        visualTransformation = visualTransformation,
        shape = RoundedCornerShape(18.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = NeonCyan,
            unfocusedBorderColor = Color(0x33475569),
            focusedLabelColor = NeonCyan,
            unfocusedLabelColor = TextMuted,
            cursorColor = NeonCyan,
            focusedTextColor = TextStrong,
            unfocusedTextColor = TextStrong,
            focusedContainerColor = Color(0x55111A2E),
            unfocusedContainerColor = Color(0x33111A2E)
        )
    )
}

@Composable
private fun GlowOrb(modifier: Modifier, size: Int, colors: List<Color>) {
    Box(
        modifier = modifier
            .size(size.dp)
            .clip(CircleShape)
            .background(Brush.radialGradient(colors))
    )
}

@Composable
private fun AppAvatar(label: String, isSystem: Boolean) {
    val text = label.firstOrNull()?.uppercaseChar()?.toString() ?: "?"
    Box(
        modifier = Modifier
            .size(42.dp)
            .clip(RoundedCornerShape(15.dp))
            .background(
                Brush.linearGradient(
                    if (isSystem) listOf(Color(0xFF334155), Color(0xFF475569))
                    else listOf(NeonPurple, NeonCyan)
                )
            ),
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = Color.White, fontWeight = FontWeight.Black)
    }
}

@Composable
private fun TinyTag(text: String) {
    Text(
        text = text,
        color = NeonCyan,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.Black,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(Color(0x2215E0C4))
            .padding(horizontal = 6.dp, vertical = 2.dp)
    )
}

@Composable
private fun NeonPill(text: String) {
    Text(
        text = text,
        color = Color(0xFF031018),
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.Black,
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(NeonCyan)
            .padding(horizontal = 12.dp, vertical = 7.dp)
    )
}

@Composable
private fun LiveBadge(text: String) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(Color(0x2215E0C4))
            .border(1.dp, Color(0x5515E0C4), RoundedCornerShape(999.dp))
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(Color(0xFF22C55E))
        )
        Spacer(Modifier.width(7.dp))
        Text(text, color = Color(0xFFBBF7D0), fontWeight = FontWeight.Black, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun MetricChip(label: String, value: String) {
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(18.dp))
            .background(Color(0x44111A2E))
            .border(1.dp, Color(0x1FFFFFFF), RoundedCornerShape(18.dp))
            .padding(horizontal = 12.dp, vertical = 9.dp)
    ) {
        Text(label, color = TextMuted, style = MaterialTheme.typography.labelSmall)
        Text(value, color = TextStrong, fontWeight = FontWeight.Black, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun switchColors() = SwitchDefaults.colors(
    checkedThumbColor = Color(0xFF031018),
    checkedTrackColor = NeonCyan,
    uncheckedThumbColor = TextMuted,
    uncheckedTrackColor = Color(0xFF1E293B),
    uncheckedBorderColor = Color(0xFF334155)
)


private fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val units = listOf("B", "KB", "MB", "GB", "TB")
    var value = bytes.toDouble()
    var index = 0
    while (value >= 1024.0 && index < units.lastIndex) {
        value /= 1024.0
        index++
    }
    return if (index == 0) {
        "${bytes} ${units[index]}"
    } else {
        String.format("%.1f %s", value, units[index])
    }
}

private val Ink = Color(0xFF050713)
private val Panel = Color(0xFF0B1224)
private val PanelSoft = Color(0xFF111A2E)
private val NeonCyan = Color(0xFF15E0C4)
private val NeonPurple = Color(0xFF7C3AED)
private val NeonPink = Color(0xFFFF4ECD)
private val TextStrong = Color(0xFFF8FAFC)
private val TextSoft = Color(0xFFCBD5E1)
private val TextMuted = Color(0xFF94A3B8)
