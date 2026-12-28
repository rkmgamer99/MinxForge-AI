package com.minxforge.ai

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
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
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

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
                    val auth = remember { FirebaseAuth.getInstance() }
                    var isLoggedIn by remember { mutableStateOf(auth.currentUser != null) }

                    if (!isLoggedIn) {
                        AuthScreen(
                            onAuthSuccess = { isLoggedIn = true }
                        )
                    } else {
                        MinxForgeApp(
                            autoBuildLoop = autoBuildLoop,
                            userDisplayName = auth.currentUser?.displayName
                                ?: auth.currentUser?.email
                                ?: "Developer",
                            onSignOut = {
                                auth.signOut()
                                isLoggedIn = false
                            }
                        )
                    }
                }
            }
        }
    }
}

private fun loadProjectHistory(context: Context): List<ProjectHistoryItem> {
    val prefs = context.getSharedPreferences("minxforge_prefs", Context.MODE_PRIVATE)
    val raw = prefs.getString("project_history_json", "[]") ?: "[]"
    return try {
        val arr = JSONArray(raw)
        val list = mutableListOf<ProjectHistoryItem>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            list.add(
                ProjectHistoryItem(
                    projectName = o.optString("projectName", ""),
                    repoName = o.optString("repoName", ""),
                    repoUrl = o.optString("repoUrl", ""),
                    type = runCatching { ProjectType.valueOf(o.optString("type", "MC_PLUGIN")) }.getOrDefault(ProjectType.MC_PLUGIN),
                    pluginPlatform = runCatching { PluginPlatform.valueOf(o.optString("pluginPlatform", "PAPER")) }.getOrDefault(PluginPlatform.PAPER),
                    pluginVersion = o.optString("pluginVersion", "All Versions (1.21+)"),
                    modLoader = runCatching { ModLoader.valueOf(o.optString("modLoader", "FABRIC")) }.getOrDefault(ModLoader.FABRIC),
                    modVersion = o.optString("modVersion", "1.21.4"),
                    lastStatus = o.optString("lastStatus", "SUCCESS"),
                    lastPrompt = o.optString("lastPrompt", ""),
                    lastUpdated = o.optString("lastUpdated", ""),
                    fileCount = o.optInt("fileCount", 0)
                )
            )
        }
        list
    } catch (_: Exception) {
        emptyList()
    }
}

private fun saveProjectHistory(context: Context, items: List<ProjectHistoryItem>) {
    val arr = JSONArray()
    items.take(30).forEach { item ->
        arr.put(
            JSONObject().apply {
                put("projectName", item.projectName)
                put("repoName", item.repoName)
                put("repoUrl", item.repoUrl)
                put("type", item.type.name)
                put("pluginPlatform", item.pluginPlatform.name)
                put("pluginVersion", item.pluginVersion)
                put("modLoader", item.modLoader.name)
                put("modVersion", item.modVersion)
                put("lastStatus", item.lastStatus)
                put("lastPrompt", item.lastPrompt)
                put("lastUpdated", item.lastUpdated)
                put("fileCount", item.fileCount)
            }
        )
    }
    context.getSharedPreferences("minxforge_prefs", Context.MODE_PRIVATE)
        .edit()
        .putString("project_history_json", arr.toString())
        .apply()
}

private fun buildOneCommand(repoUrl: String): String {
    if (repoUrl.isBlank()) return ""
    val rawBase = repoUrl
        .trimEnd('/')
        .replace("[https://github.com/](https://github.com/)", "[https://raw.githubusercontent.com/](https://raw.githubusercontent.com/)")
    return "curl -sSL $rawBase/main/install.sh | bash"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MinxForgeApp(
    autoBuildLoop: AutoBuildLoop,
    userDisplayName: String,
    onSignOut: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("minxforge_prefs", Context.MODE_PRIVATE) }
    val geminiEngine = remember { GeminiEngine() }

    val buildState by autoBuildLoop.state.collectAsState()
    var selectedTab by remember { mutableIntStateOf(0) } // 0 = Build, 1 = Projects, 2 = Live, 3 = Settings

    var historyList by remember { mutableStateOf(loadProjectHistory(context)) }
    var selectedProjectForSheet by remember { mutableStateOf<ProjectHistoryItem?>(null) }
    var lastLaunchedType by remember { mutableStateOf(ProjectType.MC_PLUGIN) }

    var settings by remember {
        mutableStateOf(
            AppSettings(
                geminiApiKey = prefs.getString("gemini_key", "") ?: "",
                secondaryApiKey = prefs.getString("secondary_key", "") ?: "",
                githubToken = prefs.getString("github_token", "") ?: "",
                githubUsername = prefs.getString("github_user", "") ?: "",
                maxRetries = prefs.getInt("max_retries", 6),
                timeoutMinutes = prefs.getInt("timeout_minutes", 10)
            )
        )
    }

    var availableModels by remember { mutableStateOf<List<String>>(emptyList()) }
    LaunchedEffect(settings.geminiApiKey, settings.secondaryApiKey, settings.timeoutMinutes) {
        if (settings.geminiApiKey.isNotBlank() || settings.secondaryApiKey.isNotBlank()) {
            availableModels = geminiEngine.fetchAllAvailableModels(
                primaryApiKey = settings.geminiApiKey,
                secondaryApiKey = settings.secondaryApiKey,
                timeoutMinutes = settings.timeoutMinutes
            )
        } else {
            availableModels = emptyList()
        }
    }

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
                maxAutoFixRetries = settings.maxRetries,
                isUpdateMode = false
            )
        )
    }

    selectedProjectForSheet?.let { proj ->
        AlertDialog(
            onDismissRequest = { selectedProjectForSheet = null },
            containerColor = CardDark,
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.FolderOpen, contentDescription = null, tint = VoltGreen)
                    Spacer(Modifier.width(8.dp))
                    Text(proj.projectName, color = TextPrimary, fontWeight = FontWeight.Bold)
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Repo: ${proj.repoName}", color = NeonCyan, fontSize = 13.sp)
                    Text("Type: ${proj.type.displayName} • Files: ${proj.fileCount}", color = TextMuted, fontSize = 12.sp)
                    Text(
                        "Last Build: ${proj.lastStatus} (${proj.lastUpdated})",
                        color = if (proj.lastStatus == "SUCCESS") VoltGreen else ErrorRed,
                        fontSize = 12.sp
                    )
                    if (proj.lastPrompt.isNotBlank()) {
                        Text(
                            "Last Prompt: ${proj.lastPrompt}",
                            color = TextMuted,
                            fontSize = 11.sp
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Tap 'Done' to open this project in Update Mode on the Build screen.",
                        color = WarningAmber,
                        fontSize = 12.sp
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        projectConfig = projectConfig.copy(
                            projectName = proj.projectName,
                            type = proj.type,
                            pluginPlatform = proj.pluginPlatform,
                            pluginVersion = proj.pluginVersion,
                            modLoader = proj.modLoader,
                            modVersion = proj.modVersion,
                            prompt = "",
                            isUpdateMode = true
                        )
                        selectedProjectForSheet = null
                        selectedTab = 0
                        Toast.makeText(
                            context,
                            "${proj.projectName} selected! Enter your update prompt.",
                            Toast.LENGTH_SHORT
                        ).show()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = VoltGreen, contentColor = Color.Black)
                ) {
                    Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Done", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { selectedProjectForSheet = null }) {
                    Text("Cancel", color = TextMuted)
                }
            }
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
                                text = if (projectConfig.isUpdateMode) "Update Mode: ${projectConfig.projectName}" else "Autonomous Builder & Auto-Heal Studio",
                                fontSize = 11.sp,
                                color = if (projectConfig.isUpdateMode) WarningAmber else NeonCyan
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
                    icon = { Icon(Icons.Default.Folder, contentDescription = "Projects") },
                    label = { Text("Projects") },
                    colors = NavigationBarItemDefaults.colors(
                        selectedIconColor = Color.Black,
                        selectedTextColor = WarningAmber,
                        indicatorColor = WarningAmber,
                        unselectedIconColor = TextMuted,
                        unselectedTextColor = TextMuted
                    )
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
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
                    selected = selectedTab == 3,
                    onClick = { selectedTab = 3 },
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
        AnimatedContent(
            targetState = selectedTab,
            transitionSpec = {
                (fadeIn(tween(220)) + slideInHorizontally(tween(240)) { if (targetState > initialState) it / 5 else -it / 5 })
                    .togetherWith(
                        fadeOut(tween(180)) + slideOutHorizontally(tween(220)) { if (targetState > initialState) -it / 5 else it / 5 }
                    )
            },
            label = "tab_animation",
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) { tab ->
            when (tab) {
                0 -> BuildTab(
                    config = projectConfig,
                    availableModels = availableModels,
                    isBuilding = buildState.status in listOf(
                        BuildStatus.PLANNING,
                        BuildStatus.GENERATING_CODE,
                        BuildStatus.UPLOADING_GITHUB,
                        BuildStatus.BUILDING,
                        BuildStatus.FIXING_ERROR
                    ),
                    onConfigChange = { projectConfig = it },
                    onClearUpdateMode = {
                        projectConfig = projectConfig.copy(
                            projectName = "",
                            prompt = "",
                            isUpdateMode = false
                        )
                    },
                    onStartBuild = {
                        if ((settings.geminiApiKey.isBlank() && settings.secondaryApiKey.isBlank()) || settings.githubToken.isBlank()) {
                            Toast.makeText(
                                context,
                                "Please save at least one API Key and GitHub Token in Settings first!",
                                Toast.LENGTH_LONG
                            ).show()
                            selectedTab = 3
                            return@BuildTab
                        }
                        if (projectConfig.prompt.isBlank()) {
                            Toast.makeText(
                                context,
                                if (projectConfig.isUpdateMode) "Please write what you want to update!" else "Please describe what to build!",
                                Toast.LENGTH_SHORT
                            ).show()
                            return@BuildTab
                        }

                        val buildConfig = projectConfig.copy(
                            projectName = projectConfig.projectName.trim().ifEmpty { "minxforge-project" },
                            maxAutoFixRetries = settings.maxRetries
                        )
                        lastLaunchedType = buildConfig.type

                        projectConfig = projectConfig.copy(
                            projectName = "",
                            prompt = "",
                            isUpdateMode = false
                        )

                        selectedTab = 2
                        scope.launch {
                            autoBuildLoop.startAutonomousBuild(
                                settings = settings,
                                config = buildConfig,
                                onHistoryUpdate = { newItem ->
                                    val updated = (listOf(newItem) + historyList.filterNot {
                                        it.repoName.equals(newItem.repoName, ignoreCase = true)
                                    }).take(30)
                                    historyList = updated
                                    saveProjectHistory(context, updated)
                                }
                            )
                        }
                    }
                )

                1 -> ProjectsTab(
                    projects = historyList,
                    onSelectProject = { proj -> selectedProjectForSheet = proj },
                    onOpenRepo = { url ->
                        try {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                        } catch (_: Exception) {
                            Toast.makeText(context, "Unable to open link", Toast.LENGTH_SHORT).show()
                        }
                    },
                    onDeleteProject = { proj ->
                        val updated = historyList.filterNot { it.repoName == proj.repoName }
                        historyList = updated
                        saveProjectHistory(context, updated)
                    }
                )

                2 -> LiveTab(
                    state = buildState,
                    projectType = lastLaunchedType,
                    onOpenUrl = { url ->
                        try {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                        } catch (_: Exception) {
                            Toast.makeText(context, "Unable to open link", Toast.LENGTH_SHORT).show()
                        }
                    },
                    onCopyCommand = { cmd ->
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(ClipData.newPlainText("install_command", cmd))
                        Toast.makeText(context, "Install command copied!", Toast.LENGTH_SHORT).show()
                    },
                    onReset = { autoBuildLoop.reset() }
                )

                3 -> SettingsTab(
                    settings = settings,
                    userDisplayName = userDisplayName,
                    onSignOut = onSignOut,
                    onSave = { updated ->
                        settings = updated
                        prefs.edit()
                            .putString("gemini_key", updated.geminiApiKey.trim())
                            .putString("secondary_key", updated.secondaryApiKey.trim())
                            .putString("github_token", updated.githubToken.trim())
                            .putString("github_user", updated.githubUsername.trim())
                            .putInt("max_retries", updated.maxRetries.coerceIn(1, 10))
                            .putInt("timeout_minutes", updated.timeoutMinutes.coerceAtLeast(1))
                            .apply()
                        Toast.makeText(context, "Settings saved successfully!", Toast.LENGTH_SHORT).show()
                    }
                )
            }
        }
    }
}

@Composable
fun ProjectsTab(
    projects: List<ProjectHistoryItem>,
    onSelectProject: (ProjectHistoryItem) -> Unit,
    onOpenRepo: (String) -> Unit,
    onDeleteProject: (ProjectHistoryItem) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = "Saved Projects (${projects.size})",
            fontWeight = FontWeight.Bold,
            fontSize = 18.sp,
            color = WarningAmber
        )

        if (projects.isEmpty()) {
            GlassCard {
                Text(
                    text = "No projects yet. Build a project from the Build tab and it will automatically appear here for future updates!",
                    color = TextMuted,
                    fontSize = 13.sp
                )
            }
        } else {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                items(projects, key = { it.repoName }) { proj ->
                    val statusColor = if (proj.lastStatus == "SUCCESS") VoltGreen else ErrorRed
                    GlassCard {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelectProject(proj) },
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = proj.projectName,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 16.sp,
                                    color = TextPrimary
                                )
                                Text(
                                    text = "${proj.type.displayName} • ${proj.repoName}",
                                    fontSize = 12.sp,
                                    color = NeonCyan
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = "${proj.lastStatus} • ${proj.fileCount} files • ${proj.lastUpdated}",
                                    fontSize = 11.sp,
                                    color = statusColor
                                )
                            }
                            Row {
                                IconButton(onClick = { onOpenRepo(proj.repoUrl) }) {
                                    Icon(Icons.Default.Code, contentDescription = "Repo", tint = NeonCyan)
                                }
                                IconButton(onClick = { onDeleteProject(proj) }) {
                                    Icon(Icons.Default.Delete, contentDescription = "Delete", tint = ErrorRed)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun BuildTab(
    config: ProjectConfig,
    availableModels: List<String>,
    isBuilding: Boolean,
    onConfigChange: (ProjectConfig) -> Unit,
    onClearUpdateMode: () -> Unit,
    onStartBuild: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        if (config.isUpdateMode) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(WarningAmber.copy(alpha = 0.14f))
                    .border(1.dp, WarningAmber, RoundedCornerShape(12.dp))
                    .padding(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Updating: ${config.projectName}",
                        color = WarningAmber,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp
                    )
                    TextButton(onClick = onClearUpdateMode) {
                        Text("Switch to New", color = TextPrimary, fontSize = 11.sp)
                    }
                }
            }
        }

        GlassCard {
            Text("Repository Name (GitHub)", fontWeight = FontWeight.SemiBold, color = NeonCyan, fontSize = 13.sp)
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = config.projectName,
                onValueChange = { onConfigChange(config.copy(projectName = it)) },
                placeholder = { Text("e.g., MinxPanel or MinxBoard") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }

        GlassCard {
            Text("Project Type", fontWeight = FontWeight.SemiBold, color = NeonCyan, fontSize = 13.sp)
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ProjectType.entries.forEach { type ->
                    ChoiceChipBox(
                        label = type.displayName,
                        selected = config.type == type,
                        accent = if (type == ProjectType.SCRIPT) WarningAmber else VoltGreen,
                        onClick = { onConfigChange(config.copy(type = type)) }
                    )
                }
            }
        }

        GlassCard {
            Text("Select AI Model", fontWeight = FontWeight.SemiBold, color = NeonPurple, fontSize = 13.sp)
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AiModelOption.entries
                    .filter { it != AiModelOption.CARBON && it != AiModelOption.ARGON }
                    .forEach { option ->
                        ChoiceChipBox(
                            label = option.displayName,
                            selected = config.aiModel == option,
                            accent = NeonPurple,
                            onClick = { onConfigChange(config.copy(aiModel = option)) }
                        )
                    }
            }
            Spacer(Modifier.height(6.dp))
            Text(text = config.aiModel.description, fontSize = 11.sp, color = TextMuted)

            if (availableModels.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "Available on your API Keys (${availableModels.size}):",
                    fontSize = 11.sp,
                    color = NeonCyan,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(4.dp))
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    availableModels.forEach { modelId ->
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(BgDark)
                                .border(1.dp, CardBorder, RoundedCornerShape(8.dp))
                                .padding(horizontal = 8.dp, vertical = 5.dp)
                        ) {
                            Text(
                                text = modelId,
                                fontSize = 10.sp,
                                color = VoltGreen
                            )
                        }
                    }
                }
            }
        }

        GlassCard {
            Text(
                when {
                    config.isUpdateMode -> "What to Update? (Prompt)"
                    config.type == ProjectType.SCRIPT -> "One-Command Script Requirements"
                    else -> "Features & Commands (Prompt)"
                },
                fontWeight = FontWeight.SemiBold,
                color = if (config.isUpdateMode || config.type == ProjectType.SCRIPT) WarningAmber else NeonCyan,
                fontSize = 13.sp
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = config.prompt,
                onValueChange = { onConfigChange(config.copy(prompt = it)) },
                placeholder = {
                    Text(
                        when {
                            config.isUpdateMode ->
                                "e.g., Add ping color in scoreboard and fix /mb reload permission..."
                            config.type == ProjectType.SCRIPT ->
                                "e.g., Create a one-command web panel installer (install.sh) with Node.js, login dashboard, and auto-start..."
                            else ->
                                "e.g., Create a MinxBoard plugin with animated scoreboard, TAB list, and holograms..."
                        }
                    )
                },
                minLines = 4,
                maxLines = 8,
                modifier = Modifier.fillMaxWidth()
            )
        }

        Button(
            onClick = onStartBuild,
            enabled = !isBuilding,
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp),
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = if (config.isUpdateMode || config.type == ProjectType.SCRIPT) WarningAmber else VoltGreen,
                contentColor = Color.Black
            )
        ) {
            Icon(
                if (config.isUpdateMode) Icons.Default.Update else Icons.Default.RocketLaunch,
                contentDescription = null
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = when {
                    isBuilding -> "BUILDING..."
                    config.isUpdateMode -> "UPDATE EXISTING PROJECT"
                    config.type == ProjectType.SCRIPT -> "GENERATE install.sh SCRIPT"
                    else -> "START AUTONOMOUS BUILD"
                },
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
    onCopyCommand: (String) -> Unit,
    onReset: () -> Unit
) {
    val animatedProgress by animateFloatAsState(
        targetValue = state.progress,
        animationSpec = spring(stiffness = Spring.StiffnessLow),
        label = "progress_anim"
    )
    val oneCommand = remember(state.repoUrl) { buildOneCommand(state.repoUrl) }
    val hasInstallSh = state.files.any { it.path.equals("install.sh", ignoreCase = true) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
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
                progress = { animatedProgress },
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

        if (state.status == BuildStatus.SUCCESS && oneCommand.isNotEmpty() && (projectType == ProjectType.SCRIPT || hasInstallSh)) {
            GlassCard {
                Text(
                    text = "One-Command Installer (Linux Terminal)",
                    fontWeight = FontWeight.Bold,
                    color = WarningAmber,
                    fontSize = 13.sp
                )
                Spacer(Modifier.height(6.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xFF070A10))
                        .border(1.dp, WarningAmber.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
                        .padding(10.dp)
                ) {
                    Text(
                        text = oneCommand,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        color = VoltGreen
                    )
                }
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = { onCopyCommand(oneCommand) },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = WarningAmber,
                        contentColor = Color.Black
                    )
                ) {
                    Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Copy Command", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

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

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(RoundedCornerShape(12.dp))
                .background(Color(0xFF070A10))
                .border(1.dp, CardBorder, RoundedCornerShape(12.dp))
                .padding(12.dp)
        ) {
            if (state.logs.isEmpty()) {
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
    userDisplayName: String,
    onSignOut: () -> Unit,
    onSave: (AppSettings) -> Unit
) {
    var geminiKey by remember { mutableStateOf(settings.geminiApiKey) }
    var secondaryKey by remember { mutableStateOf(settings.secondaryApiKey) }
    var githubToken by remember { mutableStateOf(settings.githubToken) }
    var githubUser by remember { mutableStateOf(settings.githubUsername) }
    var maxRetries by remember { mutableStateOf(settings.maxRetries.toString()) }
    var timeoutMinutes by remember { mutableStateOf(settings.timeoutMinutes.toString()) }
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
                label = { Text("Primary API Key (Gemini AIza...)") },
                placeholder = { Text("AIza...") },
                visualTransformation = if (showKeys) VisualTransformation.None else PasswordVisualTransformation(),
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = secondaryKey,
                onValueChange = { secondaryKey = it },
                label = { Text("Secondary API Key (BANSOS / OpenRouter / Groq)") },
                placeholder = { Text("sk-... or sk-or-... or gsk_...") },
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

            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = timeoutMinutes,
                onValueChange = { if (it.all { ch -> ch.isDigit() }) timeoutMinutes = it },
                label = { Text("Timeout (Minutes, e.g. 10, 20, 100)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }

        Button(
            onClick = {
                onSave(
                    settings.copy(
                        geminiApiKey = geminiKey,
                        secondaryApiKey = secondaryKey,
                        githubToken = githubToken,
                        githubUsername = githubUser,
                        maxRetries = maxRetries.toIntOrNull()?.coerceIn(1, 10) ?: 6,
                        timeoutMinutes = timeoutMinutes.toIntOrNull()?.coerceAtLeast(1) ?: 10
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
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Signed In Account",
                        fontWeight = FontWeight.Bold,
                        color = NeonCyan,
                        fontSize = 14.sp
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = userDisplayName,
                        color = TextPrimary,
                        fontSize = 13.sp
                    )
                }
                OutlinedButton(
                    onClick = onSignOut,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = ErrorRed)
                ) {
                    Icon(Icons.Default.Logout, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Sign Out", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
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
    val scale by animateFloatAsState(
        targetValue = if (selected) 1.02f else 1f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "chip_scale"
    )
    Box(
        modifier = modifier
            .scale(scale)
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
