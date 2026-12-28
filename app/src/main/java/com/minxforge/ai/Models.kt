package com.minxforge.ai

enum class ProjectType(val displayName: String, val extension: String) {
    ANDROID_APP("Android App", ".apk"),
    MC_PLUGIN("Minecraft Plugin", ".jar"),
    MC_MOD("Minecraft Mod", ".jar"),
    SCRIPT("Script / install.sh", ".sh")
}

enum class PluginPlatform(val displayName: String) {
    PAPER("Paper"),
    SPIGOT("Spigot"),
    PURPUR("Purpur")
}

enum class ModLoader(val displayName: String) {
    FABRIC("Fabric"),
    FORGE("Forge"),
    NEOFORGE("NeoForge")
}

enum class AiModelOption(val id: String, val displayName: String, val description: String) {
    AUTO("auto", "Auto (Smart Fallback)", "Automatically selects the best available model across both keys"),
    OPUS_55("claude-opus-5.5", "Claude Opus 5.5", "Most powerful model for complex coding"),
    ASTRA_63("gpt-6.3-astra", "GPT-6.3 Astra", "Top-tier coding and agentic architecture"),
    CARBON("gemini-4-carbon", "Gemini 4 Carbon", "Deep reasoning and complex debugging"),
    HELIUM("gemini-4-helium", "Gemini 4 Helium", "Balanced speed and intelligence (65K output)"),
    HYDROGEN("gemini-4-hydrogen", "Gemini 4 Hydrogen", "Fast and reliable flagship coding model"),
    FLASH_38("gemini-3.8-flash", "Gemini 3.8 Flash", "Super fast backup model for coding and auto-fix"),
    PRO_31("gemini-3.1-pro-preview", "Gemini 3.1 Pro", "Powerful pro model with 65K output limit"),
    NEON("gemini-4-neon", "Gemini 4 Neon", "Heavy reasoning model (used last to save quota)"),
    ARGON("gemini-4-argon", "Gemini 4 Argon", "Removed")
}

enum class BuildStatus {
    IDLE,
    PLANNING,
    GENERATING_CODE,
    UPLOADING_GITHUB,
    BUILDING,
    FIXING_ERROR,
    SUCCESS,
    FAILED
}

data class GeneratedFile(
    val path: String,
    val content: String
)

data class LogEntry(
    val timestamp: String,
    val message: String,
    val level: LogLevel = LogLevel.INFO
)

enum class LogLevel {
    INFO,
    SUCCESS,
    WARNING,
    ERROR,
    FIX
}

data class ProjectConfig(
    val projectName: String = "MyMinxProject",
    val prompt: String = "",
    val type: ProjectType = ProjectType.MC_PLUGIN,
    val pluginPlatform: PluginPlatform = PluginPlatform.PAPER,
    val pluginVersion: String = "All Versions (1.21+)",
    val modLoader: ModLoader = ModLoader.FABRIC,
    val modVersion: String = "1.21.4",
    val aiModel: AiModelOption = AiModelOption.AUTO,
    val maxAutoFixRetries: Int = 6,
    val isUpdateMode: Boolean = false
)

data class ProjectHistoryItem(
    val projectName: String,
    val repoName: String,
    val repoUrl: String,
    val type: ProjectType,
    val pluginPlatform: PluginPlatform = PluginPlatform.PAPER,
    val pluginVersion: String = "All Versions (1.21+)",
    val modLoader: ModLoader = ModLoader.FABRIC,
    val modVersion: String = "1.21.4",
    val lastStatus: String = "SUCCESS",
    val lastPrompt: String = "",
    val lastUpdated: String = "",
    val fileCount: Int = 0
)

data class AppSettings(
    val geminiApiKey: String = "",
    val secondaryApiKey: String = "",
    val githubToken: String = "",
    val githubUsername: String = "",
    val defaultModel: AiModelOption = AiModelOption.AUTO,
    val maxRetries: Int = 6,
    val timeoutMinutes: Int = 10
)

data class BuildState(
    val status: BuildStatus = BuildStatus.IDLE,
    val progress: Float = 0f,
    val currentStep: String = "Ready",
    val attempt: Int = 0,
    val maxAttempts: Int = 6,
    val repoName: String = "",
    val repoUrl: String = "",
    val runId: Long = 0L,
    val artifactUrl: String = "",
    val activeModelUsed: String = "",
    val files: List<GeneratedFile> = emptyList(),
    val logs: List<LogEntry> = emptyList(),
    val livePreviewCode: String = ""
)
