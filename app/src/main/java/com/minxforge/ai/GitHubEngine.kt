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

data class ProjectFile(
    val path: String,
    val content: String
)

class GeminiEngine {

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    private fun getModelQueue(selected: AiModelOption): List<String> {
        return when (selected) {
            AiModelOption.AUTO -> listOf("gemini-3.8-flash", "gemini-3.8-pro", "gemini-3.5-flash")
            AiModelOption.HELIUM -> listOf("gemini-3.8-flash", "gemini-3.5-flash", "gemini-3.8-pro")
            AiModelOption.NEON -> listOf("gemini-3.8-pro", "gemini-3.8-flash", "gemini-3.5-flash")
            AiModelOption.FLASH -> listOf("gemini-3.8-flash", "gemini-3.5-flash")
            AiModelOption.PRO -> listOf("gemini-3.8-pro", "gemini-3.8-flash")
        }
    }

    suspend fun generateProjectFiles(
        apiKey: String,
        config: ProjectConfig,
        onLog: (String) -> Unit
    ): Pair<List<ProjectFile>, String> = withContext(Dispatchers.IO) {
        val prompt = buildGenerationPrompt(config)
        val (responseText, modelUsed) = callWithFallback(
            apiKey = apiKey,
            selectedModel = config.aiModel,
            prompt = prompt,
            onLog = onLog
        )
        val files = parseFilesFromResponse(responseText)
        Pair(files, modelUsed)
    }

    suspend fun fixBuildErrors(
        apiKey: String,
        config: ProjectConfig,
        existingFiles: List<ProjectFile>,
        errorLog: String,
        onLog: (String) -> Unit
    ): Pair<List<ProjectFile>, String> = withContext(Dispatchers.IO) {
        val prompt = buildFixPrompt(config, existingFiles, errorLog)
        val (responseText, modelUsed) = callWithFallback(
            apiKey = apiKey,
            selectedModel = config.aiModel,
            prompt = prompt,
            onLog = onLog
        )
        val fixedFiles = parseFilesFromResponse(responseText)
        Pair(fixedFiles, modelUsed)
    }

    private fun callWithFallback(
        apiKey: String,
        selectedModel: AiModelOption,
        prompt: String,
        onLog: (String) -> Unit
    ): Pair<String, String> {
        val models = getModelQueue(selectedModel)
        var lastError = ""

        for (model in models) {
            try {
                onLog("मॉडल ट्राई कर रहा है: $model ...")
                val result = callGeminiApi(apiKey, model, prompt)
                return Pair(result, model)
            } catch (e: Exception) {
                lastError = e.message ?: "Unknown error"
                onLog("⚠ $model व्यस्त या लिमिट में है, अगले मॉडल पर स्विच कर रहा है...")
            }
        }

        throw Exception("सभी Gemini मॉडल फ़ेल हो गए। आखिरी एरर: $lastError")
    }

    private fun callGeminiApi(apiKey: String, model: String, prompt: String): String {
        val url = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$apiKey"

        val partsArray = JSONArray().put(JSONObject().put("text", prompt))
        val contentsArray = JSONArray().put(JSONObject().put("parts", partsArray))
        val generationConfig = JSONObject()
            .put("temperature", 0.2)
            .put("maxOutputTokens", 8192)

        val requestJson = JSONObject()
            .put("contents", contentsArray)
            .put("generationConfig", generationConfig)

        val body = requestJson.toString().toRequestBody(jsonMediaType)
        val request = Request.Builder()
            .url(url)
            .post(body)
            .build()

        client.newCall(request).execute().use { response ->
            val responseBody = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw Exception("HTTP ${response.code} ($model):$responseBody")
            }

            val json = JSONObject(responseBody)
            val candidates = json.optJSONArray("candidates")
                ?: throw Exception("Gemini से कोई उत्तर नहीं मिला।")
            val content = candidates.getJSONObject(0).getJSONObject("content")
            val parts = content.getJSONArray("parts")
            return parts.getJSONObject(0).getString("text")
        }
    }

    private fun buildGenerationPrompt(config: ProjectConfig): String {
        val targetDetails = when (config.type) {
            ProjectType.ANDROID_APP -> """
                Project Type: Android App (Kotlin + Jetpack Compose + Material 3)
                Must include:
                - .github/workflows/build.yml (builds debug APK with Gradle 8.10.2 & JDK 17 and uploads artifact)
                - settings.gradle.kts, build.gradle.kts, gradle.properties (android.useAndroidX=true)
                - app/build.gradle.kts
                - app/src/main/AndroidManifest.xml
                - app/src/main/java/com/minxforge/generated/MainActivity.kt (complete working UI)
            """.trimIndent()

            ProjectType.MC_PLUGIN -> """
                Project Type: Minecraft Plugin
                Platform: ${config.pluginPlatform.displayName}
                Target Version: ${config.pluginVersion}
                Must include:
                - .github/workflows/build.yml (builds plugin jar with Gradle/Maven & JDK 21 and uploads artifact)
                - build.gradle or pom.xml
                - src/main/resources/plugin.yml
                - src/main/resources/config.yml
                - Complete Java source files under src/main/java/
            """.trimIndent()

            ProjectType.MC_MOD -> """
                Project Type: Minecraft Mod
                Mod Loader: ${config.modLoader.displayName}
                Target Version: ${config.modVersion}
                Must include:
                - .github/workflows/build.yml (builds mod jar with Gradle & JDK 21 and uploads artifact)
                - build.gradle, settings.gradle, gradle.properties
                - fabric.mod.json / mods.toml
                - Complete Java source files
            """.trimIndent()
        }

        return """
            You are an expert autonomous software engineer. Generate a COMPLETE, ready-to-compile project.
            Project Name: ${config.projectName}$targetDetails

            User Requirements:
            ${config.prompt}

            IMPORTANT OUTPUT FORMAT:
            Return ONLY a valid JSON object (no markdown outside JSON, no explanations) in this exact format:
            {
              "files": [
                { "path": "exact/file/path.ext", "content": "full file content" }
              ]
            }
        """.trimIndent()
    }

    private fun buildFixPrompt(
        config: ProjectConfig,
        existingFiles: List<ProjectFile>,
        errorLog: String
    ): String {
        val fileSummary = existingFiles.joinToString("\n\n") { file ->
            "=== FILE: ${file.path} ===\n${file.content}"
        }.take(24000)

        return """
            A GitHub Actions build FAILED for project "${config.projectName}" (${config.type.displayName}).
            Analyze the exact error log and fix the broken file(s).

            ERROR LOG:
            ${errorLog.take(6000)}

            EXISTING FILES:
            $fileSummary

            IMPORTANT OUTPUT FORMAT:
            Return ONLY a valid JSON object with the FIXED (or newly needed) files:
            {
              "files": [
                { "path": "exact/file/path.ext", "content": "complete fixed file content" }
              ]
            }
        """.trimIndent()
    }

    private fun parseFilesFromResponse(rawText: String): List<ProjectFile> {
        val cleaned = rawText
            .trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()

        val startIdx = cleaned.indexOf('{')
        val endIdx = cleaned.lastIndexOf('}')
        if (startIdx == -1 || endIdx == -1 || endIdx <= startIdx) {
            throw Exception("Gemini के उत्तर से JSON पार्स नहीं हो पाया।")
        }

        val jsonText = cleaned.substring(startIdx, endIdx + 1)
        val json = JSONObject(jsonText)
        val filesArray = json.getJSONArray("files")

        val result = mutableListOf<ProjectFile>()
        for (i in 0 until filesArray.length()) {
            val obj = filesArray.getJSONObject(i)
            val path = obj.getString("path").trim()
            val content = obj.getString("content")
            if (path.isNotEmpty()) {
                result.add(ProjectFile(path = path, content = content))
            }
        }
        return result
    }
}
