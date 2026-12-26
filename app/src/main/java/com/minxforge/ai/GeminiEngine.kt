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

    private val client = OkHttpClient.Builder()
        .connectTimeout(60, TimeUnit.SECONDS)
        .readTimeout(300, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    // Removed gemini-4-carbon and gemini-4-argon so Auto Fallback never gets stuck on them
    private val fallbackModels = listOf(
        "gemini-4-hydrogen",
        "gemini-4-neon",
        "gemini-4-helium",
        "gemini-3.8-flash",
        "gemini-3.1-pro-preview"
    )

    private val q = '"'

    suspend fun fetchAvailableModels(apiKey: String): List<String> = withContext(Dispatchers.IO) {
        if (apiKey.isBlank()) return@withContext emptyList()
        try {
            val url = "https://generativelanguage.googleapis.com/v1beta/models?key=${apiKey.trim()}"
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
                        if (name.startsWith("gemini-")) {
                            list.add(name)
                        }
                    }
                }
                list.distinct().sorted()
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    suspend fun generateProjectFiles(
        apiKey: String,
        config: ProjectConfig,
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

        val (rawResponse, usedModel) = callGeminiWithFallback(
            apiKey = apiKey,
            preferredModel = config.aiModel.id,
            systemPrompt = systemPrompt,
            userPrompt = userPrompt,
            onLog = onLog
        )

        val files = parseFilesFromResponse(rawResponse)
        return Pair(files, usedModel)
    }

    suspend fun updateProjectFiles(
        apiKey: String,
        config: ProjectConfig,
        existingFiles: List<GeneratedFile>,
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

        val (rawResponse, usedModel) = callGeminiWithFallback(
            apiKey = apiKey,
            preferredModel = config.aiModel.id,
            systemPrompt = systemPrompt,
            userPrompt = userPrompt,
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

        val (rawResponse, usedModel) = callGeminiWithFallback(
            apiKey = apiKey,
            preferredModel = config.aiModel.id,
            systemPrompt = systemPrompt,
            userPrompt = userPrompt,
            onLog = onLog
        )

        val fixedFiles = parseFilesFromResponse(rawResponse)
        return Pair(fixedFiles, usedModel)
    }

    private suspend fun callGeminiWithFallback(
        apiKey: String,
        preferredModel: String,
        systemPrompt: String,
        userPrompt: String,
        onLog: (String) -> Unit
    ): Pair<String, String> = withContext(Dispatchers.IO) {
        val modelsToTry = buildList {
            if (preferredModel.isNotBlank() && preferredModel != "auto") {
                add(preferredModel)
            }
            fallbackModels.forEach { if (!contains(it)) add(it) }
        }

        var lastError: Exception? = null

        for (model in modelsToTry) {
            try {
                onLog("Connecting to model: $model")
                val url = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=${apiKey.trim()}"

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

                    val json = JSONObject(body)
                    val text = json
                        .optJSONArray("candidates")
                        ?.optJSONObject(0)
                        ?.optJSONObject("content")
                        ?.optJSONArray("parts")
                        ?.optJSONObject(0)
                        ?.optString("text", "")
                        .orEmpty()

                    if (text.isBlank()) {
                        throw Exception("$model returned an empty response.")
                    }

                    return@withContext Pair(text, model)
                }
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
