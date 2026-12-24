package com.delusional.nowplaying

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.delusional.nowplaying.data.*
import com.delusional.nowplaying.discord.DiscordBridge
import com.delusional.nowplaying.service.PresenceService
import com.delusional.nowplaying.util.ReleaseUpdate
import com.delusional.nowplaying.util.SystemChecks
import com.delusional.nowplaying.util.UpdateChecker
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val notifPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        DiscordBridge.attachActivity(this)
        val prefs = PrefsStore(this)
        DiscordBridge.init(prefs.discordAppId)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        setContent {
            NowPlayingTheme {
                NowPlayingApp(prefs)
            }
        }
    }
}

@Composable
private fun NowPlayingTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val darkTheme = isSystemInDarkTheme()
    val colorScheme = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> darkColorScheme()
        else -> lightColorScheme()
    }
    MaterialTheme(
        colorScheme = colorScheme,
        content = content
    )
}

@Composable
private fun NowPlayingApp(prefs: PrefsStore) {
    var selectedTab by remember { mutableIntStateOf(0) }
    var availableUpdate by remember { mutableStateOf<ReleaseUpdate?>(null) }

    LaunchedEffect(Unit) {
        availableUpdate = UpdateChecker.checkForUpdate()
    }

    val cs = MaterialTheme.colorScheme
    val navColors = NavigationBarItemDefaults.colors(
        selectedIconColor = cs.onPrimaryContainer,
        selectedTextColor = cs.primary,
        indicatorColor = cs.primaryContainer,
        unselectedIconColor = cs.onSurfaceVariant,
        unselectedTextColor = cs.onSurfaceVariant
    )

    Scaffold(
        containerColor = cs.background,
        bottomBar = {
            NavigationBar(containerColor = cs.surfaceContainer) {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = { Icon(Icons.Default.Home, contentDescription = "Home") },
                    label = { Text("Home") },
                    colors = navColors
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = { Icon(Icons.Default.Apps, contentDescription = "Apps") },
                    label = { Text("Apps & Games") },
                    colors = navColors
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    icon = { Icon(Icons.Default.Settings, contentDescription = "Settings") },
                    label = { Text("Settings") },
                    colors = navColors
                )
            }
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            when (selectedTab) {
                0 -> DashboardScreen(prefs, availableUpdate)
                1 -> AppsScreen(prefs)
                2 -> SettingsScreen(
                    prefs = prefs,
                    availableUpdate = availableUpdate,
                    onUpdateFound = { availableUpdate = it }
                )
            }
        }
    }
}

@Composable
private fun UpdateBannerCard(update: ReleaseUpdate) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    var downloading by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    var errorMsg by remember { mutableStateOf("") }

    Card(
        colors = CardDefaults.cardColors(containerColor = cs.primaryContainer),
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.SystemUpdate,
                    contentDescription = null,
                    tint = cs.onPrimaryContainer
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Update Available • v${update.versionName}",
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp,
                        color = cs.onPrimaryContainer
                    )
                    Text(
                        text = "Tap below to download and install directly.",
                        fontSize = 12.sp,
                        color = cs.onPrimaryContainer.copy(alpha = 0.8f)
                    )
                }
            }

            if (downloading) {
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)),
                    color = cs.primary,
                    trackColor = cs.surfaceContainerHigh
                )
            } else {
                Button(
                    onClick = {
                        downloading = true
                        errorMsg = ""
                        scope.launch {
                            val file = UpdateChecker.downloadApk(context, update) { p ->
                                progress = p
                            }
                            downloading = false
                            if (file != null) {
                                UpdateChecker.installApk(context, file)
                            } else {
                                errorMsg = "Download failed. Please try again."
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = cs.primary,
                        contentColor = cs.onPrimary
                    ),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Update Now")
                }
            }

            if (errorMsg.isNotEmpty()) {
                Text(errorMsg, fontSize = 12.sp, color = cs.error)
            }
        }
    }
}

@Composable
private fun DashboardScreen(prefs: PrefsStore, availableUpdate: ReleaseUpdate?) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val isRunning by RuntimeState.isRunning.collectAsState()
    val current by RuntimeState.currentActivity.collectAsState()
    val sessionsVersion by RuntimeState.sessionsVersion.collectAsState()

    var hasUsage by remember { mutableStateOf(SystemChecks.hasUsageAccess(context)) }
    var hasNotif by remember { mutableStateOf(SystemChecks.hasNotificationListener(context)) }
    var hasOverlay by remember { mutableStateOf(SystemChecks.hasOverlayPermission(context)) }
    var batteryOk by remember { mutableStateOf(SystemChecks.isBatteryUnrestricted(context)) }
    val discordInstalled = remember { SystemChecks.isDiscordInstalled(context) }

    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }

    LaunchedEffect(Unit) {
        while (true) {
            hasUsage = SystemChecks.hasUsageAccess(context)
            hasNotif = SystemChecks.hasNotificationListener(context)
            hasOverlay = SystemChecks.hasOverlayPermission(context)
            batteryOk = SystemChecks.isBatteryUnrestricted(context)
            nowMs = System.currentTimeMillis()
            delay(1000L)
        }
    }

    val sessions = remember(sessionsVersion) { prefs.getSessions() }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(vertical = 16.dp)
    ) {
        item {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "NowPlaying",
                    fontSize = 26.sp,
                    fontWeight = FontWeight.Bold,
                    color = cs.onBackground
                )
                if (!BuildConfig.HAS_MEDIA_LISTENER) {
                    Surface(
                        color = cs.secondaryContainer,
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(
                            text = "Play-Safe",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = cs.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
            }
        }

        if (availableUpdate != null) {
            item {
                UpdateBannerCard(availableUpdate)
            }
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = cs.surfaceContainerLow),
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Box(
                                modifier = Modifier
                                    .size(10.dp)
                                    .clip(CircleShape)
                                    .background(if (isRunning) cs.primary else cs.outline)
                            )
                            Text(
                                text = if (isRunning) "Active" else "Stopped",
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 16.sp,
                                color = cs.onSurface
                            )
                        }

                        Button(
                            onClick = {
                                if (isRunning) {
                                    PresenceService.stop(context)
                                } else {
                                    if (!hasUsage) {
                                        SystemChecks.openUsageSettings(context)
                                    } else {
                                        PresenceService.start(context)
                                    }
                                }
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (isRunning) cs.secondaryContainer else cs.primary,
                                contentColor = if (isRunning) cs.onSecondaryContainer else cs.onPrimary
                            ),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(
                                imageVector = if (isRunning) Icons.Default.Stop else Icons.Default.PlayArrow,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(if (isRunning) "Stop" else "Start")
                        }
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(cs.surfaceContainerHigh)
                            .padding(12.dp)
                    ) {
                        if (current != null) {
                            val act = current!!
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = "${act.kind.verb.uppercase()} ${act.displayName.uppercase()}",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = cs.primary
                                )
                                Text(
                                    text = act.displayName,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = cs.onSurface
                                )
                                if (act.details.isNotBlank() && act.details != act.displayName) {
                                    Text(
                                        text = act.details,
                                        fontSize = 13.sp,
                                        color = cs.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                if (act.state.isNotBlank()) {
                                    Text(
                                        text = act.state,
                                        fontSize = 12.sp,
                                        color = cs.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Text(
                                    text = "${SystemChecks.formatDuration(nowMs - act.startTimeMs)} elapsed",
                                    fontSize = 12.sp,
                                    color = cs.primary,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        } else {
                            Text(
                                text = if (isRunning) "Open a game or app to share your activity on Discord…" else "Tap Start to begin tracking your games and apps.",
                                fontSize = 13.sp,
                                color = cs.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = cs.surfaceContainerLow),
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Setup Checklist",
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp,
                        color = cs.onSurface
                    )

                    PermissionRow(
                        title = "Discord App Installed",
                        subtitle = if (discordInstalled) "Discord app detected" else "Install & sign in to Discord first",
                        granted = discordInstalled,
                        onClick = {}
                    )
                    PermissionRow(
                        title = "Usage Access (Required)",
                        subtitle = "Detects open games and apps",
                        granted = hasUsage,
                        onClick = { SystemChecks.openUsageSettings(context) }
                    )
                    if (BuildConfig.HAS_MEDIA_LISTENER) {
                        PermissionRow(
                            title = "Notification Access (YouTube & Music)",
                            subtitle = "Reads active video & song titles",
                            granted = hasNotif,
                            onClick = { SystemChecks.openNotificationListenerSettings(context) }
                        )
                    }
                    PermissionRow(
                        title = "Floating Pill Overlay (Optional)",
                        subtitle = "Shows a mini live timer pill on screen",
                        granted = hasOverlay,
                        onClick = { SystemChecks.openOverlaySettings(context) }
                    )
                    PermissionRow(
                        title = "Unrestricted Battery",
                        subtitle = "Keeps background tracking running smoothly",
                        granted = batteryOk,
                        onClick = { SystemChecks.openBatterySettings(context) }
                    )
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Recent Sessions",
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 15.sp,
                    color = cs.onBackground
                )
                if (sessions.isNotEmpty()) {
                    TextButton(onClick = {
                        prefs.clearSessions()
                        RuntimeState.notifySessionsUpdated()
                    }) {
                        Text("Clear", color = cs.primary)
                    }
                }
            }
        }

        if (sessions.isEmpty()) {
            item {
                Text(
                    text = "No completed sessions yet today.",
                    fontSize = 13.sp,
                    color = cs.onSurfaceVariant
                )
            }
        } else {
            items(sessions) { rec ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = cs.surfaceContainerLow),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(rec.displayName, fontWeight = FontWeight.Medium, fontSize = 15.sp, color = cs.onSurface)
                            Text(rec.kind.verb, fontSize = 12.sp, color = cs.onSurfaceVariant)
                        }
                        Text(
                            text = SystemChecks.formatDuration(rec.durationMs),
                            fontWeight = FontWeight.SemiBold,
                            color = cs.primary,
                            fontSize = 14.sp
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PermissionRow(
    title: String,
    subtitle: String,
    granted: Boolean,
    onClick: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable { onClick() }
            .padding(vertical = 6.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(
            imageVector = if (granted) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
            contentDescription = null,
            tint = if (granted) cs.primary else cs.onSurfaceVariant,
            modifier = Modifier.size(22.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = cs.onSurface)
            Text(subtitle, fontSize = 12.sp, color = cs.onSurfaceVariant)
        }
    }
}

private data class InstalledApp(
    val packageName: String,
    val label: String,
    val isSystemGame: Boolean
)

@Composable
private fun AppsScreen(prefs: PrefsStore) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    var query by remember { mutableStateOf("") }
    var overrides by remember { mutableStateOf(prefs.getOverrides()) }
    var editingApp by remember { mutableStateOf<InstalledApp?>(null) }

    val installed = remember {
        val pm = context.packageManager
        val launchIntent = android.content.Intent(android.content.Intent.ACTION_MAIN).apply {
            addCategory(android.content.Intent.CATEGORY_LAUNCHER)
        }
        pm.queryIntentActivities(launchIntent, 0)
            .mapNotNull { ri ->
                val pkg = ri.activityInfo?.packageName ?: return@mapNotNull null
                if (pkg == context.packageName) return@mapNotNull null
                val info = runCatching { pm.getApplicationInfo(pkg, 0) }.getOrNull() ?: return@mapNotNull null
                val label = pm.getApplicationLabel(info).toString()
                InstalledApp(
                    packageName = pkg,
                    label = label,
                    isSystemGame = SystemChecks.isSystemGame(info)
                )
            }
            .distinctBy { it.packageName }
            .sortedWith(compareByDescending<InstalledApp> { it.isSystemGame }.thenBy { it.label.lowercase() })
    }

    val filtered = remember(query, installed) {
        if (query.isBlank()) installed
        else installed.filter {
            it.label.contains(query, ignoreCase = true) || it.packageName.contains(query, ignoreCase = true)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Text(
            text = "Apps & Games",
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
            color = cs.onBackground
        )
        Text(
            text = "Toggle tracking or customize how any game/app appears on Discord.",
            fontSize = 13.sp,
            color = cs.onSurfaceVariant
        )
        Spacer(Modifier.height(10.dp))

        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text("Search installed apps or games…") },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(Modifier.height(10.dp))

        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(filtered, key = { it.packageName }) { app ->
                val ov = overrides[app.packageName] ?: AppOverride(app.packageName)
                val isGame = app.isSystemGame || ov.forceGame

                Card(
                    colors = CardDefaults.cardColors(containerColor = cs.surfaceContainerLow),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = ov.customName.ifBlank { app.label },
                                fontWeight = FontWeight.Medium,
                                fontSize = 15.sp,
                                color = cs.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = buildString {
                                    append(if (isGame) "Game" else "App")
                                    if (ov.customDetails.isNotBlank()) append(" • ${ov.customDetails}")
                                },
                                fontSize = 12.sp,
                                color = if (isGame) cs.primary else cs.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        IconButton(onClick = { editingApp = app }) {
                            Icon(Icons.Default.Edit, contentDescription = "Customize", tint = cs.onSurfaceVariant)
                        }
                        Switch(
                            checked = ov.enabled,
                            onCheckedChange = { checked ->
                                val updated = ov.copy(enabled = checked)
                                prefs.saveOverride(updated)
                                overrides = prefs.getOverrides()
                            }
                        )
                    }
                }
            }
        }
    }

    editingApp?.let { app ->
        val currentOv = overrides[app.packageName] ?: AppOverride(app.packageName)
        var forceGame by remember(app.packageName) { mutableStateOf(currentOv.forceGame || app.isSystemGame) }
        var customName by remember(app.packageName) { mutableStateOf(currentOv.customName) }
        var customDetails by remember(app.packageName) { mutableStateOf(currentOv.customDetails) }
        var customImage by remember(app.packageName) { mutableStateOf(currentOv.customImageUrl) }

        AlertDialog(
            onDismissRequest = { editingApp = null },
            title = { Text("Customize ${app.label}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Treat as Game")
                        Switch(checked = forceGame, onCheckedChange = { forceGame = it })
                    }
                    OutlinedTextField(
                        value = customName,
                        onValueChange = { customName = it },
                        label = { Text("Custom Discord Name (optional)") },
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = customDetails,
                        onValueChange = { customDetails = it },
                        label = { Text("Custom Subtitle (optional)") },
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = customImage,
                        onValueChange = { customImage = it },
                        label = { Text("Cover Image URL (optional)") },
                        singleLine = true
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    val updated = currentOv.copy(
                        forceGame = forceGame,
                        customName = customName.trim(),
                        customDetails = customDetails.trim(),
                        customImageUrl = customImage.trim()
                    )
                    prefs.saveOverride(updated)
                    overrides = prefs.getOverrides()
                    editingApp = null
                }) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { editingApp = null }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun SettingsScreen(
    prefs: PrefsStore,
    availableUpdate: ReleaseUpdate?,
    onUpdateFound: (ReleaseUpdate?) -> Unit
) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()

    var trackAll by remember { mutableStateOf(prefs.trackAllApps) }
    var showPill by remember { mutableStateOf(prefs.showFloatingPill) }
    var bgMedia by remember { mutableStateOf(prefs.trackBackgroundMedia) }
    var ignoreBrowsers by remember { mutableStateOf(prefs.ignoreBrowsers) }
    var officialGameIds by remember { mutableStateOf(prefs.useOfficialGameIds) }
    var appIdText by remember { mutableStateOf(prefs.discordAppId.toString()) }
    var savedNote by remember { mutableStateOf("") }

    var checkingUpdate by remember { mutableStateOf(false) }
    var updateStatus by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text("Settings", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = cs.onBackground)

        Card(
            colors = CardDefaults.cardColors(containerColor = cs.surfaceContainerLow),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                ToggleRow(
                    title = "Official Discord Game IDs",
                    subtitle = "Matches games to Discord's catalog for official game icons",
                    checked = officialGameIds,
                    onCheckedChange = {
                        officialGameIds = it
                        prefs.useOfficialGameIds = it
                    }
                )
                ToggleRow(
                    title = "Ignore Browsers (Private Tab Safety)",
                    subtitle = "Never detect Firefox, Chrome, Brave, Edge, etc. or their media tabs",
                    checked = ignoreBrowsers,
                    onCheckedChange = {
                        ignoreBrowsers = it
                        prefs.ignoreBrowsers = it
                    }
                )
                ToggleRow(
                    title = "Track All Apps",
                    subtitle = "Off = Games & media apps only. On = Every app.",
                    checked = trackAll,
                    onCheckedChange = {
                        trackAll = it
                        prefs.trackAllApps = it
                    }
                )
                ToggleRow(
                    title = "Floating 'Now Playing' Pill",
                    subtitle = "Show a compact draggable timer pill while active",
                    checked = showPill,
                    onCheckedChange = {
                        if (it && !SystemChecks.hasOverlayPermission(context)) {
                            SystemChecks.openOverlaySettings(context)
                        }
                        showPill = it
                        prefs.showFloatingPill = it
                    }
                )
                if (BuildConfig.HAS_MEDIA_LISTENER) {
                    ToggleRow(
                        title = "Background Music Detection",
                        subtitle = "Show Spotify / YouTube Music even when screen is off or on Home",
                        checked = bgMedia,
                        onCheckedChange = {
                            bgMedia = it
                            prefs.trackBackgroundMedia = it
                        }
                    )
                }
            }
        }

        Card(
            colors = CardDefaults.cardColors(containerColor = cs.surfaceContainerLow),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Discord Application ID", fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = cs.onSurface)
                OutlinedTextField(
                    value = appIdText,
                    onValueChange = { appIdText = it.filter { c -> c.isDigit() } },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(onClick = {
                        val parsed = appIdText.toLongOrNull()
                        if (parsed != null && parsed > 0) {
                            prefs.discordAppId = parsed
                            DiscordBridge.init(parsed)
                            savedNote = "Saved!"
                        } else {
                            savedNote = "Enter a valid numeric ID"
                        }
                    }) {
                        Text("Save App ID")
                    }
                    if (savedNote.isNotEmpty()) {
                        Text(savedNote, color = cs.primary, fontSize = 13.sp)
                    }
                }
            }
        }

        Card(
            colors = CardDefaults.cardColors(containerColor = cs.surfaceContainerLow),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val editionLabel = if (BuildConfig.HAS_MEDIA_LISTENER) "Full Edition" else "Play-Safe Edition"
                Text("App Updates", fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = cs.onSurface)
                Text(
                    text = "Installed: v${BuildConfig.VERSION_NAME} ($editionLabel)",
                    fontSize = 13.sp,
                    color = cs.onSurfaceVariant
                )

                if (availableUpdate != null) {
                    UpdateBannerCard(availableUpdate)
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Button(
                            enabled = !checkingUpdate,
                            onClick = {
                                checkingUpdate = true
                                updateStatus = ""
                                scope.launch {
                                    val found = UpdateChecker.checkForUpdate()
                                    checkingUpdate = false
                                    if (found != null) {
                                        onUpdateFound(found)
                                        updateStatus = "Update v${found.versionName} found!"
                                    } else {
                                        updateStatus = "You're on the latest version."
                                    }
                                }
                            }
                        ) {
                            Text(if (checkingUpdate) "Checking…" else "Check for Updates")
                        }
                        if (updateStatus.isNotEmpty()) {
                            Text(updateStatus, fontSize = 13.sp, color = cs.primary)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, fontWeight = FontWeight.Medium, fontSize = 15.sp, color = cs.onSurface)
            Text(subtitle, fontSize = 12.sp, color = cs.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
