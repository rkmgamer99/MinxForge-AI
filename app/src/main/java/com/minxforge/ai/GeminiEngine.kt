package com.minxforge.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class GeminiEngine {

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    private fun buildClient(timeoutMinutes: Int): OkHttpClient {
        val safeMins = timeoutMinutes.coerceAtLeast(1).toLong()
        return OkHttpClient.Builder()
            .connectTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(120, TimeUnit.SECONDS)
            .readTimeout(safeMins, TimeUnit.MINUTES)
            .callTimeout(safeMins, TimeUnit.MINUTES)
            .retryOnConnectionFailure(true)
            .build()
    }

    // Carbon aur Argon dono band hain
    private val blockedKeywords = listOf(
        "argon", "carbon", "embedding", "imagen", "veo", "aqa", "tts", "whisper", "moderation"
    )

    private val geminiFallbackModels = listOf(
        "gemini-4-helium",
        "gemini-4-hydrogen",
        "gemini-3.8-flash",
        "gemini-3.5-pro-flash-lite",
        "gemini-3.1-pro-preview",
        "gemini-4-neon",
        "gemini-3.0-flash",
        "gemini-2.5-flash",
        "gemini-2.5-pro",
        "gemini-2.0-flash"
    )

    private val q = '"'

    // प्रॉम्प्ट से सभी YouTube लिंक (watch, shorts, youtu.be) निकालने के लिए Regex
    private val youtubeUrlRegex = Regex(
        """https?://(?:www\.|m\.)?(?:youtube\.com/(?:watch\?v=|shorts/)|youtu\.be/)[A-Za-z0-9_-]{11}(?:[?&][^\s]*)?"""
    )

    private fun extractYouTubeLinks(text: String): List<String> {
        return youtubeUrlRegex.findAll(text)
            .map { it.value.trimEnd('.', ',', ';', ')', ']') }
            .distinct()
            .toList()
    }

    private fun buildUserParts(userPrompt: String, youtubeLinks: List<String>, includeVideos: Boolean): JSONArray {
        val partsArray = JSONArray()
        if (includeVideos && youtubeLinks.isNotEmpty()) {
            for (videoUrl in youtubeLinks) {
                partsArray.put(
                    JSONObject().apply {
                        put("fileData", JSONObject().apply {
                            put("fileUri", videoUrl)
                            put("mimeType", "video/*")
                        })
                    }
                )
            }
        }
        partsArray.put(JSONObject().put("text", userPrompt))
        return partsArray
    }

    private fun isAllowedModel(name: String): Boolean {
        val lower = name.lowercase()
        return blockedKeywords.none { lower.contains(it) }
    }

    // Exact line-by-line priority order
    private fun modelPriority(id: String): Int {
        val lower = id.lowercase()
        return when {
            lower.contains("helium") -> 1
            lower.contains("hydrogen") -> 2
            lower.contains("3.8-flash") -> 3
            lower.contains("3.5-pro") && lower.contains("flash") -> 4
            lower.contains("3.5-flashlight") -> 4
            lower.contains("3.1-pro-preview") -> 5
            lower.contains("3.1-flash-pro") -> 5
            lower.contains("neon") -> 6
            lower.contains("gemini-3.0-flash") -> 7
            lower.contains("gemini-3") -> 8
            lower.contains("gemini-2.5-flash") -> 9
            lower.contains("gemini-2.5-pro") -> 10
            lower.contains("gemini-2.0") -> 11
            lower.contains("flash-lite") -> 96
            lower.contains("flash") -> 99
            else -> 50
        }
    }

    private suspend fun fetchModelsForSingleKey(
        apiKey: String,
        timeoutMinutes: Int
    ): List<String> = withContext(Dispatchers.IO) {
        val cleanKey = apiKey.trim()
        if (cleanKey.isBlank()) return@withContext emptyList()

        val client = buildClient(timeoutMinutes)
        val baseUrl = "https://generativelanguage.googleapis.com/v1beta"

        try {
            val url = "$baseUrl/models?key=$cleanKey"
            val request = Request.Builder().url(url).get().build()
            client.newCall(request).execute().use { res ->
                if (!res.isSuccessful) return@withContext emptyList()
                val arr = JSONObject(res.body?.string().orEmpty()).optJSONArray("models")
                    ?: return@withContext emptyList()
                val list = mutableListOf<String>()
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val methods = obj.optJSONArray("supportedGenerationMethods")
                    val canGenerate = (0 until (methods?.length() ?: 0)).any {
                        methods?.optString(it) == "generateContent"
                    }
                    if (canGenerate) {
                        val name = obj.optString("name", "").removePrefix("models/")
                        if (name.startsWith("gemini-") && isAllowedModel(name)) {
                            list.add(name)
                        }
                    }
                }
                list
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    suspend fun fetchAllAvailableModels(
        primaryApiKey: String,
        timeoutMinutes: Int = 10
    ): List<String> = withContext(Dispatchers.IO) {
        val combined = mutableListOf<String>()
        if (primaryApiKey.isNotBlank()) {
            combined.addAll(fetchModelsForSingleKey(primaryApiKey, timeoutMinutes))
        }
        combined
            .filter { isAllowedModel(it) }
            .distinct()
            .sortedWith(compareBy<String> { modelPriority(it) }.thenBy { it })
    }

    suspend fun generateProjectFiles(
        apiKey: String,
        config: ProjectConfig,
        timeoutMinutes: Int = 10,
        onLog: (String) -> Unit
    ): Pair<List<GeneratedFile>, String> {
        val isScriptMode = config.type == ProjectType.SCRIPT
        val safeArtifactName = config.projectName.trim().replace(Regex("[^a-zA-Z0-9._-]"), "-").ifEmpty { "App" }

        val systemPrompt = buildString {
            appendLine("You are MinxForge AI, a senior software architect and autonomous build engineer.")
            appendLine("If YouTube video(s) are attached via fileData, analyze every visual UI element, animation, screen, voice feature, permission, and workflow shown in the video(s) carefully and implement them completely.")
            appendLine("Plan the architecture carefully before writing code.")
            if (isScriptMode) {
                appendLine("Generate a complete, production-ready, self-contained ONE-COMMAND Linux installer script named 'install.sh'.")
                appendLine("The script must start with '#!/usr/bin/env bash' and 'set -e', include colored status logs, dependency checks/installation, folder creation, complete backend/frontend/config code written via heredocs, proper permissions (chmod +x), and auto-start or systemd setup where appropriate.")
                appendLine("Also generate a clean 'README.md' with the single curl install command and a lightweight '.github/workflows/build.yml' that runs 'bash -n install.sh' to verify bash syntax.")
                appendLine("NO placeholders, NO TODOs.")
            } else {
                appendLine("Generate a complete, compilable, production-ready project with NO placeholders, NO TODOs, and a working .github/workflows/build.yml that builds and uploads the final artifact (${config.type.extension}) using actions/upload-artifact@v4.")
            }
            appendLine()
            appendLine("STRICT OUTPUT FORMAT:")
            appendLine("Return ONLY a valid JSON object matching this exact schema (no extra commentary):")
            appendLine("{")
            appendLine("  ${q}files${q}: [")
            appendLine("    {")
            appendLine("      ${q}path${q}: ${q}relative/path/to/file${q},")
            appendLine("      ${q}content${q}: ${q}full complete file content${q}")
            appendLine("    }")
            appendLine("  ]")
            appendLine("}")
        }

        val platformDetails = when (config.type) {
            ProjectType.MC_PLUGIN -> "Platform: " + config.pluginPlatform.displayName + " Version: " + config.pluginVersion
            ProjectType.MC_MOD -> "Mod Loader: " + config.modLoader.displayName + " Version: " + config.modVersion
            ProjectType.ANDROID_APP -> "Platform: Android Jetpack Compose Material 3"
            ProjectType.SCRIPT -> "Platform: Linux Bash One-Command Installer (install.sh)"
        }

        val userPrompt = buildString {
            appendLine("Project Name: " + config.projectName)
            appendLine("Project Type: " + config.type.displayName + " " + config.type.extension)
            appendLine(platformDetails)
            appendLine("Description & Requirements:")
            appendLine(config.prompt)
            appendLine()
            if (isScriptMode) {
                appendLine("Include:")
                appendLine("1. install.sh (complete, runnable, professional bash installer that sets up the entire panel/tool/server from a single command).")
                appendLine("2. README.md (usage instructions and requirements).")
                appendLine("3. .github/workflows/build.yml (lightweight workflow running 'bash -n install.sh' syntax check on push/workflow_dispatch).")
            } else {
                appendLine("Include:")
                appendLine("1. All build configuration files (pom.xml or build.gradle.kts, settings.gradle.kts, gradle.properties).")
                appendLine("2. All complete source code files with proper imports and error handling.")
                appendLine("3. Resource/config files (plugin.yml, fabric.mod.json, AndroidManifest.xml, etc. as needed).")
                appendLine("4. .github/workflows/build.yml configured with the correct Java version (Java 21 for Paper/Minecraft 1.20.5+/1.21+ or Java 17 for Android), building the artifact and uploading it via actions/upload-artifact@v4.")
                appendLine("5. In .github/workflows/build.yml, BEFORE actions/upload-artifact@v4, rename the built output file to match the Project Name (e.g., 'mv app/build/outputs/apk/debug/*.apk app/build/outputs/apk/debug/$safeArtifactName.apk' for Android APKs, or rename the built jar to '$safeArtifactName.jar' for Minecraft Plugins/Mods) so unzipping never produces generic 'app-debug.apk' names.")
                if (config.type == ProjectType.ANDROID_APP) {
                    appendLine()
                    appendLine("MANDATORY AUTO-SIGNING & SEAMLESS IN-PLACE UPDATE SETUP:")
                    appendLine("- Use a clean, fixed applicationId derived directly from the Project Name (e.g. 'com.minx.<sanitized_lowercase_name>'). Do NOT include any Firebase/google-services.json unless explicitly requested.")
                    appendLine("- In app/build.gradle.kts, configure dynamic versionCode using System.getenv(\"GITHUB_RUN_NUMBER\")?.toIntOrNull() ?: 1 and versionName = \"1.0.\${versionCode}\".")
                    appendLine("- In app/build.gradle.kts, add signingConfigs.create(\"fixed\") reading KEYSTORE_FILE, KEYSTORE_PASSWORD, KEY_ALIAS, and KEY_PASSWORD from System.getenv(), and assign it to both release and debug buildTypes when KEYSTORE_FILE is set.")
                    appendLine("- In .github/workflows/build.yml, add a step BEFORE Gradle build that decodes secrets.KEYSTORE_BASE64 to release.keystore (and exports KEYSTORE_FILE, KEYSTORE_PASSWORD, KEY_ALIAS, KEY_PASSWORD to GITHUB_ENV) whenever secrets.KEYSTORE_BASE64 is present, so every future update installs over the previous APK without uninstalling.")
                }
            }
        }

        val (rawResponse, usedModel) = callGeminiModels(
            apiKey = apiKey,
            preferredModel = config.aiModel.id,
            systemPrompt = systemPrompt,
            userPrompt = userPrompt,
            timeoutMinutes = timeoutMinutes,
            onLog = onLog
        )

        val files = parseFilesFromResponse(rawResponse)
        return Pair(files, usedModel)
    }

    suspend fun updateProjectFiles(
        apiKey: String,
        config: ProjectConfig,
        existingFiles: List<GeneratedFile>,
        timeoutMinutes: Int = 10,
        onLog: (String) -> Unit
    ): Pair<List<GeneratedFile>, String> {
        val systemPrompt = buildString {
            appendLine("You are MinxForge AI, a senior software engineer updating an existing project.")
            appendLine("If YouTube video(s) are attached via fileData, analyze them carefully and apply the requested features/UI changes from the video(s).")
            appendLine("Read the existing project files carefully and apply ONLY the requested updates while keeping all other working features intact.")
            appendLine("Return the FULL updated content for every file you modify or add.")
            appendLine("If this is an Android app, preserve the existing applicationId and signingConfigs so updates install seamlessly without uninstalling.")
            appendLine()
            appendLine("STRICT OUTPUT FORMAT:")
            appendLine("Return ONLY a valid JSON object matching this exact schema (no extra commentary):")
            appendLine("{")
            appendLine("  ${q}files${q}: [")
            appendLine("    {")
            appendLine("      ${q}path${q}: ${q}relative/path/to/file${q},")
            appendLine("      ${q}content${q}: ${q}complete updated file content${q}")
            appendLine("    }")
            appendLine("  ]")
            appendLine("}")
        }

        val nl = '\n'
        val fileSummary = existingFiles.joinToString("$nl$nl") { file ->
            "--- FILE: " + file.path + " ---" + nl + file.content.take(4500)
        }

        val userPrompt = buildString {
            appendLine("Project Name: " + config.projectName)
            appendLine("Project Type: " + config.type.displayName)
            appendLine()
            appendLine("UPDATE REQUEST FROM USER:")
            appendLine(config.prompt)
            appendLine()
            appendLine("EXISTING PROJECT FILES:")
            appendLine(fileSummary)
            appendLine()
            appendLine("Return ONLY the modified or newly added files with complete, compilable code.")
        }

        val (rawResponse, usedModel) = callGeminiModels(
            apiKey = apiKey,
            preferredModel = config.aiModel.id,
            systemPrompt = systemPrompt,
            userPrompt = userPrompt,
            timeoutMinutes = timeoutMinutes,
            onLog = onLog
        )

        val updatedFiles = parseFilesFromResponse(rawResponse)
        return Pair(updatedFiles, usedModel)
    }

    suspend fun fixBuildErrors(
        apiKey: String,
        config: ProjectConfig,
        existingFiles: List<GeneratedFile>,
        errorLog: String,
        timeoutMinutes: Int = 10,
        onLog: (String) -> Unit
    ): Pair<List<GeneratedFile>, String> {
        val systemPrompt = buildString {
            appendLine("You are MinxForge AI, an expert debugging and build-repair engineer.")
            appendLine("Analyze the GitHub Actions failure log and the existing project files.")
            if (config.type == ProjectType.SCRIPT) {
                appendLine("Fix ALL bash syntax errors, quoting issues, missing packages, or workflow issues in install.sh.")
            } else {
                appendLine("Fix ALL compilation errors, missing imports, dependency/version mismatches, and workflow issues.")
            }
            appendLine("Always return the FULL updated content for every file you modify or add.")
            appendLine()
            appendLine("STRICT OUTPUT FORMAT:")
            appendLine("Return ONLY a valid JSON object matching this exact schema (no extra commentary):")
            appendLine("{")
            appendLine("  ${q}files${q}: [")
            appendLine("    {")
            appendLine("      ${q}path${q}: ${q}relative/path/to/file${q},")
            appendLine("      ${q}content${q}: ${q}complete fixed file content${q}")
            appendLine("    }")
            appendLine("  ]")
            appendLine("}")
        }

        val nl = '\n'
        val fileSummary = existingFiles.joinToString("$nl$nl") { file ->
            "--- FILE: " + file.path + " ---" + nl + file.content.take(4000)
        }

        val userPrompt = buildString {
            appendLine("Project Name: " + config.projectName)
            appendLine("Project Type: " + config.type.displayName)
            appendLine()
            appendLine("ERROR LOG FROM GITHUB ACTIONS:")
            appendLine(errorLog.take(6000))
            appendLine()
            appendLine("CURRENT PROJECT FILES:")
            appendLine(fileSummary)
            appendLine()
            appendLine("Return only the complete fixed/new files needed to make GitHub Actions pass with a green check.")
        }

        val (rawResponse, usedModel) = callGeminiModels(
            apiKey = apiKey,
            preferredModel = config.aiModel.id,
            systemPrompt = systemPrompt,
            userPrompt = userPrompt,
            timeoutMinutes = timeoutMinutes,
            onLog = onLog
        )

        val fixedFiles = parseFilesFromResponse(rawResponse)
        return Pair(fixedFiles, usedModel)
    }

    private suspend fun callGeminiModels(
        apiKey: String,
        preferredModel: String,
        systemPrompt: String,
        userPrompt: String,
        timeoutMinutes: Int,
        onLog: (String) -> Unit
    ): Pair<String, String> = withContext(Dispatchers.IO) {
        val cleanKey = apiKey.trim()
        val client = buildClient(timeoutMinutes)
        val baseUrl = "https://generativelanguage.googleapis.com/v1beta"

        // प्रॉम्प्ट में मौजूद सभी YouTube लिंक्स निकालना
        val youtubeLinks = extractYouTubeLinks(userPrompt)
        if (youtubeLinks.isNotEmpty()) {
            onLog("Detected ${youtubeLinks.size} YouTube video link(s):${youtubeLinks.joinToString(", ")}")
        }

        val live = fetchModelsForSingleKey(cleanKey, timeoutMinutes)
        val candidates = buildList {
            addAll(live)
            geminiFallbackModels.forEach { if (!contains(it) && isAllowedModel(it)) add(it) }
        }
            .filter { isAllowedModel(it) }
            .distinct()
            .sortedWith(
                compareBy<String> { model ->
                    if (preferredModel.isNotBlank() && preferredModel != "auto" && model == preferredModel) 0
                    else modelPriority(model)
                }.thenBy { it }
            )

        var lastError: Exception? = null

        for (model in candidates) {
            try {
                val videoTag = if (youtubeLinks.isNotEmpty()) " + ${youtubeLinks.size} video(s)" else ""
                onLog("Connecting to model: $model$videoTag (timeout:${timeoutMinutes}m)")

                val url = "$baseUrl/models/$model:generateContent?key=$cleanKey"
                val userParts = buildUserParts(
                    userPrompt = userPrompt,
                    youtubeLinks = youtubeLinks,
                    includeVideos = youtubeLinks.isNotEmpty()
                )
                val payload = JSONObject().apply {
                    put("system_instruction", JSONObject().apply {
                        put("parts", JSONArray().put(JSONObject().put("text", systemPrompt)))
                    })
                    put("contents", JSONArray().put(JSONObject().apply {
                        put("role", "user")
                        put("parts", userParts)
                    }))
                    put("generationConfig", JSONObject().apply {
                        put("temperature", 0.2)
                        put("responseMimeType", "application/json")
                    })
                }
                val request = Request.Builder()
                    .url(url)
                    .post(payload.toString().toRequestBody(jsonMediaType))
                    .build()

                val text = client.newCall(request).execute().use { response ->
                    val body = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        throw Exception("HTTP " + response.code + ": " + body.take(300))
                    }
                    JSONObject(body)
                        .optJSONArray("candidates")
                        ?.optJSONObject(0)
                        ?.optJSONObject("content")
                        ?.optJSONArray("parts")
                        ?.optJSONObject(0)
                        ?.optString("text", "")
                        .orEmpty()
                }

                if (text.isBlank()) {
                    throw Exception("$model returned an empty response.")
                }

                return@withContext Pair(text, model)
            } catch (e: Exception) {
                lastError = e
                onLog("$model failed: " + (e.message ?: "Unknown error"))
            }
        }

        throw lastError ?: Exception("Failed to connect to all Gemini models.")
    }

    private fun parseFilesFromResponse(raw: String): List<GeneratedFile> {
        val cleaned = raw
            .trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()

        val jsonStart = cleaned.indexOf('{')
        val jsonEnd = cleaned.lastIndexOf('}')
        if (jsonStart == -1 || jsonEnd <= jsonStart) {
            return emptyList()
        }

        return try {
            val jsonString = cleaned.substring(jsonStart, jsonEnd + 1)
            val root = JSONObject(jsonString)
            val arr = root.optJSONArray("files") ?: return emptyList()

            val result = mutableListOf<GeneratedFile>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val path = obj.optString("path", "").trim().trimStart('/')
                val content = obj.optString("content", "")
                if (path.isNotEmpty() && content.isNotEmpty()) {
                    result.add(GeneratedFile(path = path, content = content))
                }
            }
            result
        } catch (e: Exception) {
            emptyList()
        }
    }
}
