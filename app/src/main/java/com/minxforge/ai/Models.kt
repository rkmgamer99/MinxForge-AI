package com.minxforge.ai

enum class ProjectType(val displayName: String, val extension: String) {
    ANDROID_APP("Android App", ".apk"),
    MC_PLUGIN("Minecraft Plugin", ".jar"),
    MC_MOD("Minecraft Mod", ".jar")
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
    AUTO("auto", "Auto (Smart Fallback)", "जो मॉडल खाली/फ़ास्ट हो खुद चुनेगा"),
    HELIUM("helium", "Helium", "हाई-स्पीड और स्मार्ट कोडिंग"),
    NEON("neon", "Neon", "गहरी रीज़निंग और कॉम्प्लेक्स फ़िक्स"),
    FLASH("gemini-2.5-flash", "Gemini Flash", "तेज़ और लाइटवेट"),
    PRO("gemini-2.5-pro", "Gemini Pro", "पावरफुल और सटीक")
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
    val maxAutoFixRetries: Int = 6
)

data class AppSettings(
    val geminiApiKey: String = "",
    val githubToken: String = "",
    val githubUsername: String = "",
    val defaultModel: AiModelOption = AiModelOption.AUTO,
    val maxRetries: Int = 6
)

data class BuildState(
    val status: BuildStatus = BuildStatus.IDLE,
    val progress: Float = 0f,
    val currentStep: String = "तैयार है",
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
