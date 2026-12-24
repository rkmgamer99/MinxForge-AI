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
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    /**
     * Fallback order when Auto / Helium / Neon is selected
     */
    private fun getModelQueue(selected: AiModelOption): List<String> {
        return when (selected) {
            AiModelOption.AUTO -> listOf("gemini-2.5-flash", "gemini-2.5-pro", "gemini-2.0-flash")
            AiModelOption.HELIUM -> listOf("gemini-2.5-flash", "gemini-2.0-flash", "gemini-2.5-pro")
            AiModelOption.NEON -> listOf("gemini-2.5-pro", "gemini-2.5-flash", "gemini-2.0-flash")
            AiModelOption.FLASH -> listOf("gemini-2.5-flash", "gemini-2.0-flash")
            AiModelOption.PRO -> listOf("gemini-2.5-pro", "gemini-2.5-flash")
        }
    }

    /**
     * Calls Gemini API with automatic fallback across available models.
     * Returns Pair(responseText, modelActuallyUsed)
     */
    suspend fun generateRaw(
        apiKey: String,
        selectedModel: AiModelOption,
        prompt: String,
        onLog: (String) -> Unit
    ): Pair<String, String> = withContext(Dispatchers.IO) {
        val models = getModelQueue(selectedModel)
        var lastError = "No models available"

        for (modelName in models) {
            try {
                onLog("मॉडल ट्राई कर रहा है: $modelName ...")
                val url = "https://generativelanguage.googleapis.com/v1beta/models/$modelName:generateContent?key=$apiKey"

                val bodyJson = JSONObject().apply {
                    put("contents", JSONArray().apply {
                        put(JSONObject().apply {
                            put("parts", JSONArray().apply {
                                put(JSONObject().put("text", prompt))
                            })
                        })
                    })
                    put("generationConfig", JSONObject().apply {
                        put("temperature", 0.2)
                        put("maxOutputTokens", 8192)
                    })
                }

                val request = Request.Builder()
                    .url(url)
                    .post(bodyJson.toString().toRequestBody(jsonMediaType))
                    .build()

                client.newCall(request).execute().use { response ->
                    val responseStr = response.body?.string().orEmpty()
                    if (response.isSuccessful) {
                        val json = JSONObject(responseStr)
                        val candidates = json.optJSONArray("candidates")
                        if (candidates != null && candidates.length() > 0) {
                            val text = candidates.getJSONObject(0)
                                .getJSONObject("content")
                                .getJSONArray("parts")
                                .getJSONObject(0)
                                .getString("text")
                            return@withContext Pair(text, modelName)
                        }
                    } else {
                        lastError = "HTTP ${response.code} ($modelName): ${responseStr.take(200)}"
                        onLog("⚠ $modelName व्यस्त या लिमिट में है, अगले मॉडल पर स्विच कर रहा है...")
                    }
                }
            } catch (e: Exception) {
                lastError = "${e.message} ($modelName)"
                onLog("⚠ $modelName एरर: ${e.message}")
            }
        }
        throw Exception("सभी Gemini मॉडल फ़ेल हो गए। आख़िरी एरर: $lastError")
    }

    /**
     * Generates a complete project (Android App / Minecraft Plugin / Mod) as a list of files.
     */
    suspend fun generateProjectFiles(
        apiKey: String,
        config: ProjectConfig,
        onLog: (String) -> Unit
    ): Pair<List<GeneratedFile>, String> {
        val targetSpec = when (config.type) {
            ProjectType.ANDROID_APP -> """
                Target: Android App (Kotlin + Jetpack Compose + Material 3).
                Include: settings.gradle.kts, build.gradle.kts, app/build.gradle.kts,
                app/src/main/AndroidManifest.xml, app/src/main/java/com/example/app/MainActivity.kt,
                and .github/workflows/build.yml (using Gradle assembleDebug with JDK 17).
            """.trimIndent()

            ProjectType.MC_PLUGIN -> """
                Target: Minecraft Plugin (${config.pluginPlatform.displayName}) for version: ${config.pluginVersion}.
                Build Tool: Maven (pom.xml with Java 21).
                Include: pom.xml, src/main/resources/plugin.yml, src/main/resources/config.yml,
                all Java source files, and .github/workflows/build.yml (running mvn -B package and uploading target/*.jar).
            """.trimIndent()

            ProjectType.MC_MOD -> """
                Target: Minecraft Mod (${config.modLoader.displayName}) for version: ${config.modVersion}.
                Build Tool: Gradle (Java 21).
                Include all required mod metadata, build.gradle, main mod class, and .github/workflows/build.yml.
            """.trimIndent()
        }

        val prompt = """
            You are MinxForge AI, an expert autonomous code builder.
            Build a COMPLETE, compilable, bug-free project based on this specification:
            Project Name: ${config.projectName}
            $targetSpec
            User Requirements:
            ${config.prompt}

            IMPORTANT OUTPUT FORMAT:
            Return ONLY a valid JSON object with a "files" array. No markdown code fences, no extra explanation.
            Format:
            {
              "files": [
                {"path": "pom.xml", "content": "..."},
                {"path": "src/main/java/...", "content": "..."}
              ]
            }
        """.trimIndent()

        val (rawResponse, modelUsed) = generateRaw(apiKey, config.aiModel, prompt, onLog)
        val files = parseFilesFromJson(rawResponse)
        return Pair(files, modelUsed)
    }

    /**
     * Reads GitHub Actions build error logs and returns ONLY the fixed/updated files.
     */
    suspend fun fixBuildErrors(
        apiKey: String,
        config: ProjectConfig,
        existingFiles: List<GeneratedFile>,
        errorLog: String,
        onLog: (String) -> Unit
    ): Pair<List<GeneratedFile>, String> {
        val fileContext = existingFiles.joinToString("\n\n") { file ->
            "=== FILE: ${file.path} ===\n${file.content}"
        }.take(25000)

        val prompt = """
            You are MinxForge AI Auto-Heal Engine.
            The GitHub Actions build for "${config.projectName}" (${config.type.displayName}) FAILED.

            ERROR LOG:
            ${errorLog.take(6000)}

            CURRENT PROJECT FILES:
            $fileContext

            Carefully analyze the exact compilation/build error and fix ONLY the broken file(s).
            Make sure every single bracket, import, dependency, and syntax matches properly.

            Return ONLY a valid JSON object with the updated "files" array (no markdown fences, no commentary):
            {
              "files": [
                {"path": "exact/path/to/fixed/file", "content": "FULL fixed file content"}
              ]
            }
        """.trimIndent()

        val (rawResponse, modelUsed) = generateRaw(apiKey, config.aiModel, prompt, onLog)
        val fixedFiles = parseFilesFromJson(rawResponse)
        return Pair(fixedFiles, modelUsed)
    }

    private fun parseFilesFromJson(raw: String): List<GeneratedFile> {
        val cleaned = raw
            .replace("```json", "")
            .replace("```", "")
            .trim()

        val startIdx = cleaned.indexOf('{')
        val endIdx = cleaned.lastIndexOf('}')
        if (startIdx == -1 || endIdx == -1 || endIdx <= startIdx) {
            throw Exception("Gemini ने सही JSON फ़ॉर्मेट में फ़ाइलें नहीं भेजीं।")
        }

        val jsonObj = JSONObject(cleaned.substring(startIdx, endIdx + 1))
        val filesArray = jsonObj.getJSONArray("files")
        val result = mutableListOf<GeneratedFile>()

        for (i in 0 until filesArray.length()) {
            val item = filesArray.getJSONObject(i)
            val path = item.getString("path").trim()
            val content = item.getString("content")
            if (path.isNotEmpty()) {
                result.add(GeneratedFile(path, content))
            }
        }
        return result
    }
}
