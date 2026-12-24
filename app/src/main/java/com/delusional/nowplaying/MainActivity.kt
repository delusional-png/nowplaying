package com.delusional.nowplaying

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.delusional.nowplaying.data.*
import com.delusional.nowplaying.discord.DiscordBridge
import com.delusional.nowplaying.service.PresenceService
import com.delusional.nowplaying.util.SystemChecks
import kotlinx.coroutines.delay

private val BgDark = Color(0xFF0F1117)
private val CardDark = Color(0xFF1A1D29)
private val Blurple = Color(0xFF5865F2)
private val GreenOnline = Color(0xFF3BA55D)
private val AmberWarn = Color(0xFFFAA61A)
private val TextMuted = Color(0xFF9CA3AF)

class MainActivity : ComponentActivity() {
    private val notifPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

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
            MaterialTheme(
                colorScheme = darkColorScheme(
                    background = BgDark,
                    surface = CardDark,
                    primary = Blurple,
                    onBackground = Color.White,
                    onSurface = Color.White
                )
            ) {
                NowPlayingApp(prefs)
            }
        }
    }
}

@Composable
private fun NowPlayingApp(prefs: PrefsStore) {
    var selectedTab by remember { mutableIntStateOf(0) }

    Scaffold(
        containerColor = BgDark,
        bottomBar = {
            NavigationBar(containerColor = CardDark) {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = { Icon(Icons.Default.Home, contentDescription = "Home") },
                    label = { Text("Home") }
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = { Icon(Icons.Default.Apps, contentDescription = "Apps") },
                    label = { Text("Apps & Games") }
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    icon = { Icon(Icons.Default.Settings, contentDescription = "Settings") },
                    label = { Text("Settings") }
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
                0 -> DashboardScreen(prefs)
                1 -> AppsScreen(prefs)
                2 -> SettingsScreen(prefs)
            }
        }
    }
}

@Composable
private fun DashboardScreen(prefs: PrefsStore) {
    val context = LocalContext.current
    val isRunning by RuntimeState.isRunning.collectAsState()
    val current by RuntimeState.currentActivity.collectAsState()
    val sdkStatus by RuntimeState.sdkStatus.collectAsState()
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
            Text(
                text = "NowPlaying",
                fontSize = 26.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White
            )
            Text(
                text = "Official Discord Social SDK • Android Rich Presence",
                fontSize = 13.sp,
                color = TextMuted
            )
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = CardDark),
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
                                    .background(if (isRunning) GreenOnline else TextMuted)
                            )
                            Text(
                                text = if (isRunning) "Broadcasting Active" else "Stopped",
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 16.sp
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
                                containerColor = if (isRunning) Color(0xFFED4245) else Blurple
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
                            .background(BgDark)
                            .padding(12.dp)
                    ) {
                        if (current != null) {
                            val act = current!!
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = "${act.kind.verb.uppercase()} ${act.displayName.uppercase()}",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Blurple
                                )
                                Text(
                                    text = act.displayName,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color.White
                                )
                                if (act.details.isNotBlank() && act.details != act.displayName) {
                                    Text(
                                        text = act.details,
                                        fontSize = 13.sp,
                                        color = Color(0xFFD1D5DB),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                if (act.state.isNotBlank()) {
                                    Text(
                                        text = act.state,
                                        fontSize = 12.sp,
                                        color = TextMuted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Text(
                                    text = "${SystemChecks.formatDuration(nowMs - act.startTimeMs)} elapsed",
                                    fontSize = 12.sp,
                                    color = GreenOnline,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        } else {
                            Text(
                                text = if (isRunning) "Open a game or YouTube to broadcast to Discord…" else "Tap Start to begin detecting games, YouTube, and apps.",
                                fontSize = 13.sp,
                                color = TextMuted
                            )
                        }
                    }

                    Text(
                        text = "SDK: $sdkStatus",
                        fontSize = 12.sp,
                        color = TextMuted,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = CardDark),
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Setup Checklist", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)

                    PermissionRow(
                        title = "Discord App Installed",
                        subtitle = if (discordInstalled) "Found official Discord app" else "Install & sign in to Discord first",
                        granted = discordInstalled,
                        onClick = {}
                    )
                    PermissionRow(
                        title = "Usage Access (Required)",
                        subtitle = "Detects open games and apps",
                        granted = hasUsage,
                        onClick = { SystemChecks.openUsageSettings(context) }
                    )
                    PermissionRow(
                        title = "Notification Access (YouTube & Music)",
                        subtitle = "Reads active video & song titles",
                        granted = hasNotif,
                        onClick = { SystemChecks.openNotificationListenerSettings(context) }
                    )
                    PermissionRow(
                        title = "Floating Pill Overlay (Optional)",
                        subtitle = "Shows a mini live timer pill on screen",
                        granted = hasOverlay,
                        onClick = { SystemChecks.openOverlaySettings(context) }
                    )
                    PermissionRow(
                        title = "Unrestricted Battery (OnePlus / OPPO)",
                        subtitle = "Stops OxygenOS/ColorOS from pausing background tracking",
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
                Text("Recent Sessions", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                if (sessions.isNotEmpty()) {
                    TextButton(onClick = {
                        prefs.clearSessions()
                        RuntimeState.notifySessionsUpdated()
                    }) {
                        Text("Clear", color = TextMuted)
                    }
                }
            }
        }

        if (sessions.isEmpty()) {
            item {
                Text(
                    text = "No completed sessions yet today.",
                    fontSize = 13.sp,
                    color = TextMuted
                )
            }
        } else {
            items(sessions) { rec ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = CardDark),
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
                            Text(rec.displayName, fontWeight = FontWeight.Medium, fontSize = 15.sp)
                            Text(rec.kind.verb, fontSize = 12.sp, color = TextMuted)
                        }
                        Text(
                            text = SystemChecks.formatDuration(rec.durationMs),
                            fontWeight = FontWeight.SemiBold,
                            color = Blurple,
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
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = !granted, onClick = onClick)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(
            imageVector = if (granted) Icons.Default.CheckCircle else Icons.Default.Warning,
            contentDescription = null,
            tint = if (granted) GreenOnline else AmberWarn,
            modifier = Modifier.size(20.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, fontSize = 12.sp, color = TextMuted)
        }
        if (!granted) {
            Text("Enable", color = Blurple, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun AppsScreen(prefs: PrefsStore) {
    val context = LocalContext.current
    val apps = remember { SystemChecks.getInstalledLaunchableApps(context) }
    var overrides by remember { mutableStateOf(prefs.getOverrides()) }
    var search by remember { mutableStateOf("") }
    var editingApp by remember { mutableStateOf<InstalledAppEntry?>(null) }

    val filtered = remember(apps, search) {
        if (search.isBlank()) apps
        else apps.filter {
            it.label.contains(search, ignoreCase = true) ||
                it.packageName.contains(search, ignoreCase = true)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Apps & Games", fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Text(
            text = "Tag custom/sideloaded APKs as games or set custom Discord names.",
            fontSize = 13.sp,
            color = TextMuted
        )

        OutlinedTextField(
            value = search,
            onValueChange = { search = it },
            placeholder = { Text("Search installed apps…") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp)
        )

        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(filtered, key = { it.packageName }) { app ->
                val ov = overrides[app.packageName] ?: AppOverride(app.packageName)
                val isGame = app.isSystemGame || ov.forceGame

                Card(
                    colors = CardDefaults.cardColors(containerColor = CardDark),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = ov.customName.ifBlank { app.label },
                                fontWeight = FontWeight.Medium,
                                fontSize = 15.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = buildString {
                                    if (isGame) append("Game • ")
                                    else if (app.isMediaApp) append("Media • ")
                                    append(app.packageName)
                                },
                                fontSize = 11.sp,
                                color = if (isGame) GreenOnline else TextMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        IconButton(onClick = { editingApp = app }) {
                            Icon(Icons.Default.Edit, contentDescription = "Customize", tint = Blurple)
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
        var customName by remember(app.packageName) { mutableStateOf(currentOv.customName) }
        var customDetails by remember(app.packageName) { mutableStateOf(currentOv.customDetails) }
        var customImage by remember(app.packageName) { mutableStateOf(currentOv.customImageUrl) }
        var forceGame by remember(app.packageName) { mutableStateOf(currentOv.forceGame || app.isSystemGame) }

        AlertDialog(
            onDismissRequest = { editingApp = null },
            containerColor = CardDark,
            title = { Text("Customize ${app.label}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Mark as Game")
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
private fun SettingsScreen(prefs: PrefsStore) {
    val context = LocalContext.current
    var trackAll by remember { mutableStateOf(prefs.trackAllApps) }
    var showPill by remember { mutableStateOf(prefs.showFloatingPill) }
    var bgMedia by remember { mutableStateOf(prefs.trackBackgroundMedia) }
    var ignoreBrowsers by remember { mutableStateOf(prefs.ignoreBrowsers) }
    var officialGameIds by remember { mutableStateOf(prefs.useOfficialGameIds) }
    var appIdText by remember { mutableStateOf(prefs.discordAppId.toString()) }
    var savedNote by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text("Settings", fontSize = 22.sp, fontWeight = FontWeight.Bold)

        Card(
            colors = CardDefaults.cardColors(containerColor = CardDark),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                ToggleRow(
                    title = "Official Discord Game IDs",
                    subtitle = "Matches games to Discord's catalog for official icons, Streaks, View Game Profile & Play button",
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
                    subtitle = "Off = Games, YouTube & music apps only. On = Every app.",
                    checked = trackAll,
                    onCheckedChange = {
                        trackAll = it
                        prefs.trackAllApps = it
                    }
                )
                ToggleRow(
                    title = "Floating 'Now Playing' Pill",
                    subtitle = "Show a compact draggable timer pill while broadcasting",
                    checked = showPill,
                    onCheckedChange = {
                        if (it && !SystemChecks.hasOverlayPermission(context)) {
                            SystemChecks.openOverlaySettings(context)
                        }
                        showPill = it
                        prefs.showFloatingPill = it
                    }
                )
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

        Card(
            colors = CardDefaults.cardColors(containerColor = CardDark),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Discord Application ID", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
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
                        Text(savedNote, color = GreenOnline, fontSize = 13.sp)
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
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, fontWeight = FontWeight.Medium, fontSize = 15.sp)
            Text(subtitle, fontSize = 12.sp, color = TextMuted)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
