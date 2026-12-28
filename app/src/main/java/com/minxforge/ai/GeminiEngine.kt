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

    // सिर्फ़ Argon बंद है — Carbon और बाकी सारे मॉडल्स चालू हैं
    private val blockedKeywords = listOf(
        "argon", "embedding", "imagen", "veo", "aqa", "tts", "whisper", "moderation"
    )

    private val geminiFallbackModels = listOf(
        "gemini-4-carbon",
        "gemini-4-helium",
        "gemini-4-hydrogen",
        "gemini-3.8-flash",
        "gemini-3.5-pro-flash-lite",
        "gemini-3.1-pro-preview",
        "gemini-3.0-flash",
        "gemini-2.5-flash",
        "gemini-2.5-pro",
        "gemini-2.0-flash",
        "gemini-4-neon"
    )

    private val bansosFallbackModels = listOf(
        "claude-opus-5.5",
        "claude-fable-5.2",
        "gpt-6.3-astra",
        "gpt-6.2-sol",
        "gemini-4-carbon",
        "qwen4-max",
        "kimi-k3.1-pro",
        "glm-5.4",
        "minimax-m4",
        "deepseek-v4.1-flash-1214",
        "deepseek-v4.1-flash-1017"
    )

    private val q = '"'

    private fun isAllowedModel(name: String): Boolean {
        val lower = name.lowercase()
        return blockedKeywords.none { lower.contains(it) }
    }

    // Power -> Fast क्रम (Claude Opus 5.5 सबसे पहले, Neon और Flash सबसे नीचे)
    private fun modelPriority(id: String): Int {
        val lower = id.lowercase()
        return when {
            lower.contains("claude-opus-5.5") -> 1
            lower.contains("claude-fable-5.2") -> 2
            lower.contains("gpt-6.3-astra") -> 3
            lower.contains("gpt-6.2-sol") -> 4
            lower.contains("carbon") -> 5
            lower.contains("helium") -> 6
            lower.contains("hydrogen") -> 7
            lower.contains("qwen4-max") -> 8
            lower.contains("kimi-k3.1-pro") -> 9
            lower.contains("glm-5.4") -> 10
            lower.contains("minimax-m4") -> 11
            lower.contains("3.8-flash") -> 12
            lower.contains("3.5-pro") && lower.contains("flash") -> 13
            lower.contains("3.1-pro-preview") -> 14
            lower.contains("gemini-3") -> 15
            lower.contains("gemini-2.5-pro") -> 20
            lower.contains("gemini-2.5-flash") -> 21
            lower.contains("gemini-2.0") -> 22
            lower.contains("neon") -> 85
            lower.contains("deepseek-v4.1-flash-1214") -> 90
            lower.contains("deepseek-v4.1-flash-1017") -> 91
            lower.contains("flash-lite") -> 96
            lower.contains("flash") -> 99
            else -> 50
        }
    }

    private fun detectProviderBaseUrl(apiKey: String): Pair<String, String> {
        val key = apiKey.trim()
        return when {
            key.startsWith("AIza") -> Pair("gemini", "https://generativelanguage.googleapis.com/v1beta")
            key.startsWith("sk-or-") -> Pair("openai", "https://openrouter.ai/api/v1")
            key.startsWith("gsk_") -> Pair("openai", "https://api.groq.com/openai/v1")
            key.startsWith("sk-") -> Pair("openai", "https://bansos.gratis/v1")
            else -> Pair("gemini", "https://generativelanguage.googleapis.com/v1beta")
        }
    }

    private suspend fun fetchModelsForSingleKey(
        apiKey: String,
        timeoutMinutes: Int
    ): List<String> = withContext(Dispatchers.IO) {
        val cleanKey = apiKey.trim()
        if (cleanKey.isBlank()) return@withContext emptyList()

        val client = buildClient(timeoutMinutes)
        val (providerType, baseUrl) = detectProviderBaseUrl(cleanKey)

        try {
            if (providerType == "gemini") {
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
            } else {
                val url = "$baseUrl/models"
                val request = Request.Builder()
                    .url(url)
                    .addHeader("Authorization", "Bearer $cleanKey")
                    .get()
                    .build()
                client.newCall(request).execute().use { res ->
                    if (!res.isSuccessful) return@withContext emptyList()
                    val arr = JSONObject(res.body?.string().orEmpty()).optJSONArray("data")
                        ?: return@withContext emptyList()
                    val list = mutableListOf<String>()
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val id = obj.optString("id", "").trim()
                        if (id.isNotBlank() && isAllowedModel(id)) {
                            list.add(id)
                        }
                    }
                    list
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    suspend fun fetchAllAvailableModels(
        primaryApiKey: String,
        secondaryApiKey: String = "",
        timeoutMinutes: Int = 10
    ): List<String> = withContext(Dispatchers.IO) {
        val combined = mutableListOf<String>()
        if (primaryApiKey.isNotBlank()) {
            combined.addAll(fetchModelsForSingleKey(primaryApiKey, timeoutMinutes))
        }
        if (secondaryApiKey.isNotBlank()) {
            combined.addAll(fetchModelsForSingleKey(secondaryApiKey, timeoutMinutes))
        }
        combined
            .filter { isAllowedModel(it) }
            .distinct()
            .sortedWith(compareBy<String> { modelPriority(it) }.thenBy { it })
    }

    suspend fun generateProjectFiles(
        apiKey: String,
        secondaryApiKey: String = "",
        config: ProjectConfig,
        timeoutMinutes: Int = 10,
        onLog: (String) -> Unit
    ): Pair<List<GeneratedFile>, String> {
        val isScriptMode = config.type == ProjectType.SCRIPT
        val safeArtifactName = config.projectName.trim().replace(Regex("[^a-zA-Z0-9._-]"), "-").ifEmpty { "App" }

        val systemPrompt = buildString {
            appendLine("You are MinxForge AI, a senior software architect and autonomous build engineer.")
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

        val (rawResponse, usedModel) = callAcrossAllKeys(
            primaryApiKey = apiKey,
            secondaryApiKey = secondaryApiKey,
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
        secondaryApiKey: String = "",
        config: ProjectConfig,
        existingFiles: List<GeneratedFile>,
        timeoutMinutes: Int = 10,
        onLog: (String) -> Unit
    ): Pair<List<GeneratedFile>, String> {
        val systemPrompt = buildString {
            appendLine("You are MinxForge AI, a senior software engineer updating an existing project.")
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

        val (rawResponse, usedModel) = callAcrossAllKeys(
            primaryApiKey = apiKey,
            secondaryApiKey = secondaryApiKey,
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
        secondaryApiKey: String = "",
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

        val (rawResponse, usedModel) = callAcrossAllKeys(
            primaryApiKey = apiKey,
            secondaryApiKey = secondaryApiKey,
            preferredModel = config.aiModel.id,
            systemPrompt = systemPrompt,
            userPrompt = userPrompt,
            timeoutMinutes = timeoutMinutes,
            onLog = onLog
        )

        val fixedFiles = parseFilesFromResponse(rawResponse)
        return Pair(fixedFiles, usedModel)
    }

    private suspend fun callAcrossAllKeys(
        primaryApiKey: String,
        secondaryApiKey: String,
        preferredModel: String,
        systemPrompt: String,
        userPrompt: String,
        timeoutMinutes: Int,
        onLog: (String) -> Unit
    ): Pair<String, String> = withContext(Dispatchers.IO) {
        val client = buildClient(timeoutMinutes)
        val keys = listOf(primaryApiKey.trim(), secondaryApiKey.trim()).filter { it.isNotBlank() }.distinct()
        val keyModels = mutableListOf<Pair<String, String>>()

        for (k in keys) {
            val (pType, _) = detectProviderBaseUrl(k)
            val live = fetchModelsForSingleKey(k, timeoutMinutes)
            val candidates = if (pType == "gemini") {
                buildList {
                    addAll(live)
                    geminiFallbackModels.forEach { if (!contains(it) && isAllowedModel(it)) add(it) }
                }
            } else {
                buildList {
                    addAll(live)
                    bansosFallbackModels.forEach { if (!contains(it) && isAllowedModel(it)) add(it) }
                }
            }
            candidates.filter { isAllowedModel(it) }.distinct().forEach { model ->
                keyModels.add(Pair(k, model))
            }
        }

        val sortedCandidates = keyModels
            .sortedWith(
                compareBy<Pair<String, String>> { (_, model) ->
                    if (preferredModel.isNotBlank() && preferredModel != "auto" && model == preferredModel) 0
                    else modelPriority(model)
                }.thenBy { it.second }
            )

        var lastError: Exception? = null

        for ((k, model) in sortedCandidates) {
            val (providerType, baseUrl) = detectProviderBaseUrl(k)
            try {
                onLog("Connecting to model: $model (timeout:${timeoutMinutes}m)")

                val text = if (providerType == "gemini") {
                    val url = "$baseUrl/models/$model:generateContent?key=$k"
                    val payload = JSONObject().apply {
                        put("system_instruction", JSONObject().apply {
                            put("parts", JSONArray().put(JSONObject().put("text", systemPrompt)))
                        })
                        put("contents", JSONArray().put(JSONObject().apply {
                            put("role", "user")
                            put("parts", JSONArray().put(JSONObject().put("text", userPrompt)))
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

                    client.newCall(request).execute().use { response ->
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
                } else {
                    val url = "$baseUrl/chat/completions"
                    val payload = JSONObject().apply {
                        put("model", model)
                        put("temperature", 0.2)
                        put("messages", JSONArray().apply {
                            put(JSONObject().put("role", "system").put("content", systemPrompt))
                            put(JSONObject().put("role", "user").put("content", userPrompt))
                        })
                    }
                    val request = Request.Builder()
                        .url(url)
                        .addHeader("Authorization", "Bearer $k")
                        .post(payload.toString().toRequestBody(jsonMediaType))
                        .build()

                    client.newCall(request).execute().use { response ->
                        val body = response.body?.string().orEmpty()
                        if (!response.isSuccessful) {
                            throw Exception("HTTP " + response.code + ": " + body.take(300))
                        }
                        JSONObject(body)
                            .optJSONArray("choices")
                            ?.optJSONObject(0)
                            ?.optJSONObject("message")
                            ?.optString("content", "")
                            .orEmpty()
                    }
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

        throw lastError ?: Exception("Failed to connect to all models across both API keys.")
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
