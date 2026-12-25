package com.minxforge.ai

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

// Dark Cyberpunk / Volt Theme Colors
private val BgDark = Color(0xFF0A0E17)
private val CardDark = Color(0xFF131A2A)
private val CardBorder = Color(0xFF23304D)
private val VoltGreen = Color(0xFF00E676)
private val NeonCyan = Color(0xFF00E5FF)
private val NeonPurple = Color(0xFFB388FF)
private val ErrorRed = Color(0xFFFF5252)
private val WarningAmber = Color(0xFFFFD740)
private val TextPrimary = Color(0xFFF1F5F9)
private val TextMuted = Color(0xFF94A3B8)

class MainActivity : ComponentActivity() {

    private val autoBuildLoop = AutoBuildLoop()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    background = BgDark,
                    surface = CardDark,
                    primary = VoltGreen,
                    secondary = NeonCyan,
                    onBackground = TextPrimary,
                    onSurface = TextPrimary,
                    onPrimary = Color.Black
                )
            ) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = BgDark
                ) {
                    MinxForgeApp(autoBuildLoop = autoBuildLoop)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MinxForgeApp(autoBuildLoop: AutoBuildLoop) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("minxforge_prefs", Context.MODE_PRIVATE) }

    val buildState by autoBuildLoop.state.collectAsState()
    var selectedTab by remember { mutableIntStateOf(0) } // 0 = Build, 1 = Live, 2 = Settings

    // Load saved settings
    var settings by remember {
        mutableStateOf(
            AppSettings(
                geminiApiKey = prefs.getString("gemini_key", "") ?: "",
                githubToken = prefs.getString("github_token", "") ?: "",
                githubUsername = prefs.getString("github_user", "") ?: "",
                maxRetries = prefs.getInt("max_retries", 6)
            )
        )
    }

    // Project Config State (Starts empty so you can type a fresh repo name every time)
    var projectConfig by remember {
        mutableStateOf(
            ProjectConfig(
                projectName = "",
                prompt = "",
                type = ProjectType.MC_PLUGIN,
                pluginPlatform = PluginPlatform.PAPER,
                pluginVersion = "All Versions (1.21+)",
                modLoader = ModLoader.FABRIC,
                modVersion = "1.21.4",
                aiModel = AiModelOption.AUTO,
                maxAutoFixRetries = settings.maxRetries
            )
        )
    }

    Scaffold(
        containerColor = BgDark,
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.AutoAwesome,
                            contentDescription = null,
                            tint = VoltGreen,
                            modifier = Modifier.size(26.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Column {
                            Text(
                                text = "MinxForge AI",
                                fontWeight = FontWeight.Bold,
                                fontSize = 19.sp,
                                color = TextPrimary
                            )
                            Text(
                                text = "Autonomous Builder & Auto-Heal Studio",
                                fontSize = 11.sp,
                                color = NeonCyan
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = CardDark)
            )
        },
        bottomBar = {
            NavigationBar(containerColor = CardDark) {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = { Icon(Icons.Default.Build, contentDescription = "Build") },
                    label = { Text("Build") },
                    colors = NavigationBarItemDefaults.colors(
                        selectedIconColor = Color.Black,
                        selectedTextColor = VoltGreen,
                        indicatorColor = VoltGreen,
                        unselectedIconColor = TextMuted,
                        unselectedTextColor = TextMuted
                    )
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = { Icon(Icons.Default.Terminal, contentDescription = "Live") },
                    label = { Text("Live") },
                    colors = NavigationBarItemDefaults.colors(
                        selectedIconColor = Color.Black,
                        selectedTextColor = NeonCyan,
                        indicatorColor = NeonCyan,
                        unselectedIconColor = TextMuted,
                        unselectedTextColor = TextMuted
                    )
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    icon = { Icon(Icons.Default.Settings, contentDescription = "Settings") },
                    label = { Text("Settings") },
                    colors = NavigationBarItemDefaults.colors(
                        selectedIconColor = Color.Black,
                        selectedTextColor = NeonPurple,
                        indicatorColor = NeonPurple,
                        unselectedIconColor = TextMuted,
                        unselectedTextColor = TextMuted
                    )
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
                0 -> BuildTab(
                    config = projectConfig,
                    isBuilding = buildState.status in listOf(
                        BuildStatus.PLANNING,
                        BuildStatus.GENERATING_CODE,
                        BuildStatus.UPLOADING_GITHUB,
                        BuildStatus.BUILDING,
                        BuildStatus.FIXING_ERROR
                    ),
                    onConfigChange = { projectConfig = it },
                    onStartBuild = {
                        if (settings.geminiApiKey.isBlank() || settings.githubToken.isBlank()) {
                            Toast.makeText(
                                context,
                                "Please save your Gemini API Key and GitHub Token in Settings first!",
                                Toast.LENGTH_LONG
                            ).show()
                            selectedTab = 2
                            return@BuildTab
                        }
                        if (projectConfig.prompt.isBlank()) {
                            Toast.makeText(
                                context,
                                "Please describe what to build! (Enter a prompt)",
                                Toast.LENGTH_SHORT
                            ).show()
                            return@BuildTab
                        }

                        // Copy current repository name and prompt for the build
                        val buildConfig = projectConfig.copy(
                            projectName = projectConfig.projectName.trim().ifEmpty { "minxforge-project" },
                            maxAutoFixRetries = settings.maxRetries
                        )

                        // Clear Repository Name and Prompt fields immediately from the UI
                        projectConfig = projectConfig.copy(
                            projectName = "",
                            prompt = ""
                        )

                        selectedTab = 1
                        scope.launch {
                            autoBuildLoop.startAutonomousBuild(
                                settings = settings,
                                config = buildConfig
                            )
                        }
                    }
                )

                1 -> LiveTab(
                    state = buildState,
                    projectType = projectConfig.type,
                    onOpenUrl = { url ->
                        try {
                            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                            context.startActivity(intent)
                        } catch (e: Exception) {
                            Toast.makeText(context, "Unable to open link", Toast.LENGTH_SHORT).show()
                        }
                    },
                    onReset = { autoBuildLoop.reset() }
                )

                2 -> SettingsTab(
                    settings = settings,
                    onSave = { updated ->
                        settings = updated
                        prefs.edit()
                            .putString("gemini_key", updated.geminiApiKey.trim())
                            .putString("github_token", updated.githubToken.trim())
                            .putString("github_user", updated.githubUsername.trim())
                            .putInt("max_retries", updated.maxRetries.coerceIn(1, 10))
                            .apply()
                        Toast.makeText(context, "Settings saved successfully!", Toast.LENGTH_SHORT).show()
                    }
                )
            }
        }
    }
}

@Composable
fun BuildTab(
    config: ProjectConfig,
    isBuilding: Boolean,
    onConfigChange: (ProjectConfig) -> Unit,
    onStartBuild: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Repository Name (clears automatically after hitting Build)
        GlassCard {
            Text("Repository Name (GitHub)", fontWeight = FontWeight.SemiBold, color = NeonCyan, fontSize = 13.sp)
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = config.projectName,
                onValueChange = { onConfigChange(config.copy(projectName = it)) },
                placeholder = { Text("e.g., MinxBoard or AuraX (clears after build starts)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }

        // Project Type Selector
        GlassCard {
            Text("Project Type", fontWeight = FontWeight.SemiBold, color = NeonCyan, fontSize = 13.sp)
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ProjectType.entries.forEach { type ->
                    val selected = config.type == type
                    ChoiceChipBox(
                        label = type.displayName,
                        selected = selected,
                        accent = VoltGreen,
                        modifier = Modifier.weight(1f),
                        onClick = { onConfigChange(config.copy(type = type)) }
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            // Dynamic Platform & Version Options
            when (config.type) {
                ProjectType.MC_PLUGIN -> {
                    Text("Plugin Platform", fontSize = 12.sp, color = TextMuted)
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PluginPlatform.entries.forEach { platform ->
                            ChoiceChipBox(
                                label = platform.displayName,
                                selected = config.pluginPlatform == platform,
                                accent = NeonCyan,
                                modifier = Modifier.weight(1f),
                                onClick = { onConfigChange(config.copy(pluginPlatform = platform)) }
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Text("Minecraft Version", fontSize = 12.sp, color = TextMuted)
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf("All Versions (1.21+)", "26.3", "1.21.4", "1.20.6").forEach { ver ->
                            ChoiceChipBox(
                                label = ver,
                                selected = config.pluginVersion == ver,
                                accent = NeonPurple,
                                onClick = { onConfigChange(config.copy(pluginVersion = ver)) }
                            )
                        }
                    }
                }

                ProjectType.MC_MOD -> {
                    Text("Mod Loader", fontSize = 12.sp, color = TextMuted)
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ModLoader.entries.forEach { loader ->
                            ChoiceChipBox(
                                label = loader.displayName,
                                selected = config.modLoader == loader,
                                accent = NeonCyan,
                                modifier = Modifier.weight(1f),
                                onClick = { onConfigChange(config.copy(modLoader = loader)) }
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Text("Minecraft Version", fontSize = 12.sp, color = TextMuted)
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("1.21.4", "1.21.1", "1.20.4").forEach { ver ->
                            ChoiceChipBox(
                                label = ver,
                                selected = config.modVersion == ver,
                                accent = NeonPurple,
                                onClick = { onConfigChange(config.copy(modVersion = ver)) }
                            )
                        }
                    }
                }

                ProjectType.ANDROID_APP -> {
                    Text(
                        "Jetpack Compose + Material 3 + GitHub APK Build (Live Preview On)",
                        fontSize = 12.sp,
                        color = VoltGreen
                    )
                }
            }
        }

        // AI Model Selector (Reads options directly from AiModelOption in Models.kt)
        GlassCard {
            Text("Select AI Model", fontWeight = FontWeight.SemiBold, color = NeonPurple, fontSize = 13.sp)
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AiModelOption.entries.forEach { option ->
                    ChoiceChipBox(
                        label = option.displayName,
                        selected = config.aiModel == option,
                        accent = NeonPurple,
                        onClick = { onConfigChange(config.copy(aiModel = option)) }
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = config.aiModel.description,
                fontSize = 11.sp,
                color = TextMuted
            )
        }

        // Prompt Input
        GlassCard {
            Text("Features & Commands (Prompt)", fontWeight = FontWeight.SemiBold, color = NeonCyan, fontSize = 13.sp)
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = config.prompt,
                onValueChange = { onConfigChange(config.copy(prompt = it)) },
                placeholder = {
                    Text("e.g., Create a MinxBoard plugin with animated scoreboard, TAB list, holograms, and leaderboard GUI...")
                },
                minLines = 4,
                maxLines = 8,
                modifier = Modifier.fillMaxWidth()
            )
        }

        // Build Button
        Button(
            onClick = onStartBuild,
            enabled = !isBuilding,
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp),
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = VoltGreen,
                contentColor = Color.Black
            )
        ) {
            Icon(Icons.Default.RocketLaunch, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text(
                text = if (isBuilding) "BUILDING..." else "START AUTONOMOUS BUILD",
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp
            )
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
fun LiveTab(
    state: BuildState,
    projectType: ProjectType,
    onOpenUrl: (String) -> Unit,
    onReset: () -> Unit
) {
    var showPreviewCode by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Status & Progress Card
        GlassCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = state.currentStep,
                    fontWeight = FontWeight.Bold,
                    color = when (state.status) {
                        BuildStatus.SUCCESS -> VoltGreen
                        BuildStatus.FAILED -> ErrorRed
                        BuildStatus.FIXING_ERROR -> WarningAmber
                        else -> NeonCyan
                    },
                    fontSize = 14.sp,
                    modifier = Modifier.weight(1f)
                )
                if (state.attempt > 0) {
                    Text(
                        text = "Try ${state.attempt}/${state.maxAttempts}",
                        fontSize = 12.sp,
                        color = NeonPurple,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            LinearProgressIndicator(
                progress = { state.progress },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(RoundedCornerShape(4.dp)),
                color = when (state.status) {
                    BuildStatus.SUCCESS -> VoltGreen
                    BuildStatus.FAILED -> ErrorRed
                    BuildStatus.FIXING_ERROR -> WarningAmber
                    else -> NeonCyan
                },
                trackColor = CardBorder
            )
            if (state.activeModelUsed.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "Active Model: ${state.activeModelUsed}  •  Files: ${state.files.size}",
                    fontSize = 11.sp,
                    color = TextMuted
                )
            }
        }

        // Action Buttons when Done or Repo Available
        if (state.repoUrl.isNotEmpty() || state.artifactUrl.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (state.repoUrl.isNotEmpty()) {
                    OutlinedButton(
                        onClick = { onOpenUrl(state.repoUrl) },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Code, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("GitHub Repo", fontSize = 12.sp)
                    }
                }
                if (state.artifactUrl.isNotEmpty() && state.status == BuildStatus.SUCCESS) {
                    Button(
                        onClick = { onOpenUrl(state.repoUrl + "/actions") },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = VoltGreen,
                            contentColor = Color.Black
                        )
                    ) {
                        Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Download", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        // Toggle between Live Console and Live Code Preview (especially for Android App)
        if (projectType == ProjectType.ANDROID_APP && state.livePreviewCode.isNotEmpty()) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ChoiceChipBox(
                    label = "Live Console",
                    selected = !showPreviewCode,
                    accent = NeonCyan,
                    modifier = Modifier.weight(1f),
                    onClick = { showPreviewCode = false }
                )
                ChoiceChipBox(
                    label = "Live App Code",
                    selected = showPreviewCode,
                    accent = VoltGreen,
                    modifier = Modifier.weight(1f),
                    onClick = { showPreviewCode = true }
                )
            }
        }

        // Main Console / Preview Box
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(RoundedCornerShape(12.dp))
                .background(Color(0xFF070A10))
                .border(1.dp, CardBorder, RoundedCornerShape(12.dp))
                .padding(12.dp)
        ) {
            if (showPreviewCode && projectType == ProjectType.ANDROID_APP) {
                Text(
                    text = state.livePreviewCode,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    color = VoltGreen,
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                )
            } else if (state.logs.isEmpty()) {
                Text(
                    text = "Start a project from the Build tab—progress and Auto-Fix logs will appear here live.",
                    color = TextMuted,
                    fontSize = 13.sp,
                    modifier = Modifier.align(Alignment.Center)
                )
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(state.logs) { entry ->
                        val logColor = when (entry.level) {
                            LogLevel.SUCCESS -> VoltGreen
                            LogLevel.ERROR -> ErrorRed
                            LogLevel.WARNING -> WarningAmber
                            LogLevel.FIX -> NeonPurple
                            LogLevel.INFO -> TextPrimary
                        }
                        Text(
                            text = "[${entry.timestamp}] ${entry.message}",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            color = logColor
                        )
                    }
                }
            }
        }

        if (state.status == BuildStatus.SUCCESS || state.status == BuildStatus.FAILED) {
            OutlinedButton(
                onClick = onReset,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.Refresh, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("Reset for New Build")
            }
        }
    }
}

@Composable
fun SettingsTab(
    settings: AppSettings,
    onSave: (AppSettings) -> Unit
) {
    var geminiKey by remember { mutableStateOf(settings.geminiApiKey) }
    var githubToken by remember { mutableStateOf(settings.githubToken) }
    var githubUser by remember { mutableStateOf(settings.githubUsername) }
    var maxRetries by remember { mutableStateOf(settings.maxRetries.toString()) }
    var showKeys by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        GlassCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("API Keys & GitHub Setup", fontWeight = FontWeight.Bold, color = NeonPurple, fontSize = 15.sp)
                TextButton(onClick = { showKeys = !showKeys }) {
                    Text(if (showKeys) "Hide" else "Show", color = NeonCyan, fontSize = 12.sp)
                }
            }

            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = geminiKey,
                onValueChange = { geminiKey = it },
                label = { Text("Gemini API Key") },
                placeholder = { Text("AIza...") },
                visualTransformation = if (showKeys) VisualTransformation.None else PasswordVisualTransformation(),
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = githubToken,
                onValueChange = { githubToken = it },
                label = { Text("GitHub Personal Access Token") },
                placeholder = { Text("ghp_... (repo + workflow)") },
                visualTransformation = if (showKeys) VisualTransformation.None else PasswordVisualTransformation(),
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = githubUser,
                onValueChange = { githubUser = it },
                label = { Text("GitHub Username (Optional)") },
                placeholder = { Text("Leave empty to detect automatically from token") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = maxRetries,
                onValueChange = { if (it.all { ch -> ch.isDigit() }) maxRetries = it },
                label = { Text("Max Auto-Fix Retries (1-10)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }

        Button(
            onClick = {
                onSave(
                    settings.copy(
                        geminiApiKey = geminiKey,
                        githubToken = githubToken,
                        githubUsername = githubUser,
                        maxRetries = maxRetries.toIntOrNull()?.coerceIn(1, 10) ?: 6
                    )
                )
            },
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp),
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = NeonPurple,
                contentColor = Color.Black
            )
        ) {
            Icon(Icons.Default.Save, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("SAVE SETTINGS", fontWeight = FontWeight.Bold)
        }

        GlassCard {
            Text("Important Info", fontWeight = FontWeight.SemiBold, color = WarningAmber, fontSize = 13.sp)
            Spacer(Modifier.height(6.dp))
            Text(
                text = "• When creating your GitHub Token, check both 'repo' and 'workflow' scopes.\n" +
                    "• Auto Mode automatically switches to an available Gemini model.\n" +
                    "• All keys are stored locally on your device only.",
                fontSize = 12.sp,
                color = TextMuted,
                lineHeight = 18.sp
            )
        }
    }
}

@Composable
fun GlassCard(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(CardDark)
            .border(1.dp, CardBorder, RoundedCornerShape(14.dp))
            .padding(14.dp),
        content = content
    )
}

@Composable
fun ChoiceChipBox(
    label: String,
    selected: Boolean,
    accent: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) accent.copy(alpha = 0.2f) else BgDark)
            .border(
                width = 1.dp,
                color = if (selected) accent else CardBorder,
                shape = RoundedCornerShape(10.dp)
            )
            .clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            color = if (selected) accent else TextMuted,
            maxLines = 1
        )
    }
}
