package com.minxforge.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.util.Base64
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

data class WorkflowRunInfo(
    val id: Long,
    val status: String,
    val conclusion: String?
)

class GitHubEngine {

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val baseUrl = "https://api.github.com"

    suspend fun getUsername(token: String): String = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("$baseUrl/user")
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/vnd.github+json")
            .get()
            .build()

        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw Exception("GitHub login failed: HTTP ${response.code} - $body")
            }
            JSONObject(body).getString("login")
        }
    }

    suspend fun createOrGetRepo(
        token: String,
        owner: String,
        projectName: String,
        isUpdateMode: Boolean = false
    ): Pair<String, String> = withContext(Dispatchers.IO) {
        val repoName = projectName
            .trim()
            .replace(Regex("[^a-zA-Z0-9_-]"), "-")
            .ifEmpty { "minxforge-project" }

        val checkReq = Request.Builder()
            .url("$baseUrl/repos/$owner/$repoName")
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/vnd.github+json")
            .get()
            .build()

        client.newCall(checkReq).execute().use { res ->
            if (res.isSuccessful) {
                val obj = JSONObject(res.body?.string().orEmpty())
                val actualName = obj.optString("name", repoName)
                val htmlUrl = obj.optString("html_url", "https://github.com/$owner/$actualName")
                if (!isUpdateMode) {
                    throw Exception("Repository already exists.")
                }
                return@withContext Pair(actualName, htmlUrl)
            }
        }

        val json = JSONObject()
            .put("name", repoName)
            .put("private", false)
            .put("auto_init", true)

        val createReq = Request.Builder()
            .url("$baseUrl/user/repos")
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/vnd.github+json")
            .post(json.toString().toRequestBody(jsonMediaType))
            .build()

        client.newCall(createReq).execute().use { res ->
            val body = res.body?.string().orEmpty()
            if (!res.isSuccessful) {
                if (res.code == 422 && body.contains("already exists", ignoreCase = true)) {
                    if (isUpdateMode) {
                        return@withContext Pair(repoName, "https://github.com/$owner/$repoName")
                    } else {
                        throw Exception("Repository already exists.")
                    }
                }
                throw Exception("Error creating repo: HTTP ${res.code} - $body")
            }
            val obj = JSONObject(body)
            val actualName = obj.optString("name", repoName)
            val htmlUrl = obj.optString("html_url", "https://github.com/$owner/$actualName")
            Pair(actualName, htmlUrl)
        }
    }

    /**
     * Auto-uploads a reusable generate-key.yml workflow so new Android repos
     * can generate a fixed release keystore easily for seamless in-place updates.
     */
    suspend fun ensureAutoSigningWorkflow(
        token: String,
        owner: String,
        repo: String
    ) {
        val workflowYaml = """
            name: Generate Release Keystore
            on:
              workflow_dispatch:
            jobs:
              generate:
                runs-on: ubuntu-latest
                steps:
                  - name: Set up JDK 17
                    uses: actions/setup-java@v4
                    with:
                      distribution: 'temurin'
                      java-version: '17'
                  - name: Generate Keystore
                    run: |
                      keytool -genkeypair -v -keystore release.keystore \
                        -alias minxkey -keyalg RSA -keysize 2048 -validity 10000 \
                        -storepass minxpass123 -keypass minxpass123 \
                        -dname "CN=Minx, OU=Dev, O=Minx, L=City, S=State, C=IN"
                      base64 -w 0 release.keystore > keystore_base64.txt
                  - name: Upload Keystore Base64
                    uses: actions/upload-artifact@v4
                    with:
                      name: keystore-secrets
                      path: keystore_base64.txt
        """.trimIndent()

        uploadOrUpdateFile(
            token = token,
            owner = owner,
            repo = repo,
            path = ".github/workflows/generate-key.yml",
            content = workflowYaml,
            commitMessage = "Add auto-signing keystore generator workflow"
        )
    }

    /**
     * Fetches existing text files from a GitHub repo for Update Mode.
     */
    suspend fun fetchRepoFiles(
        token: String,
        owner: String,
        repo: String
    ): List<GeneratedFile> = withContext(Dispatchers.IO) {
        val result = mutableListOf<GeneratedFile>()
        val treeReq = Request.Builder()
            .url("$baseUrl/repos/$owner/$repo/git/trees/HEAD?recursive=1")
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/vnd.github+json")
            .get()
            .build()

        val paths = mutableListOf<String>()
        client.newCall(treeReq).execute().use { res ->
            if (!res.isSuccessful) return@withContext emptyList()
            val tree = JSONObject(res.body?.string().orEmpty()).optJSONArray("tree") ?: JSONArray()
            for (i in 0 until tree.length()) {
                val obj = tree.optJSONObject(i) ?: continue
                if (obj.optString("type") == "blob") {
                    val path = obj.optString("path", "")
                    if (path.isNotBlank() &&
                        !path.endsWith(".png") &&
                        !path.endsWith(".jpg") &&
                        !path.endsWith(".jar") &&
                        !path.endsWith(".apk")
                    ) {
                        paths.add(path)
                    }
                }
            }
        }

        for (path in paths.take(25)) {
            val fileReq = Request.Builder()
                .url("$baseUrl/repos/$owner/$repo/contents/$path")
                .header("Authorization", "Bearer $token")
                .header("Accept", "application/vnd.github+json")
                .get()
                .build()

            client.newCall(fileReq).execute().use { res ->
                if (res.isSuccessful) {
                    val json = JSONObject(res.body?.string().orEmpty())
                    val encoded = json.optString("content", "").replace("\n", "").replace("\r", "")
                    if (encoded.isNotBlank()) {
                        try {
                            val decoded = String(Base64.getDecoder().decode(encoded), Charsets.UTF_8)
                            result.add(GeneratedFile(path = path, content = decoded))
                        } catch (_: Exception) {}
                    }
                }
            }
        }
        result
    }

    suspend fun uploadOrUpdateFile(
        token: String,
        owner: String,
        repo: String,
        path: String,
        content: String,
        commitMessage: String = "Update $path"
    ): Unit = withContext(Dispatchers.IO) {
        val cleanPath = path.trimStart('/')
        val url = "$baseUrl/repos/$owner/$repo/contents/$cleanPath"

        var existingSha: String? = null
        val getReq = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/vnd.github+json")
            .get()
            .build()

        client.newCall(getReq).execute().use { res ->
            if (res.isSuccessful) {
                val json = JSONObject(res.body?.string().orEmpty())
                existingSha = json.optString("sha", null)
            }
        }

        val encodedContent = Base64.getEncoder().encodeToString(content.toByteArray(Charsets.UTF_8))
        val bodyJson = JSONObject()
            .put("message", commitMessage)
            .put("content", encodedContent)

        if (!existingSha.isNullOrEmpty()) {
            bodyJson.put("sha", existingSha)
        }

        val putReq = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/vnd.github+json")
            .put(bodyJson.toString().toRequestBody(jsonMediaType))
            .build()

        client.newCall(putReq).execute().use { res ->
            if (!res.isSuccessful) {
                throw Exception("File upload failed ($cleanPath): HTTP ${res.code} - ${res.body?.string().orEmpty()}")
            }
        }
    }

    suspend fun getLatestWorkflowRun(
        token: String,
        owner: String,
        repo: String
    ): WorkflowRunInfo? = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("$baseUrl/repos/$owner/$repo/actions/runs?per_page=1")
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/vnd.github+json")
            .get()
            .build()

        client.newCall(request).execute().use { res ->
            if (!res.isSuccessful) return@withContext null
            val runs = JSONObject(res.body?.string().orEmpty()).optJSONArray("workflow_runs")
            if (runs != null && runs.length() > 0) {
                val obj = runs.getJSONObject(0)
                WorkflowRunInfo(
                    id = obj.optLong("id", 0L),
                    status = obj.optString("status", ""),
                    conclusion = if (obj.isNull("conclusion")) null else obj.optString("conclusion")
                )
            } else {
                null
            }
        }
    }

    suspend fun getArtifactUrl(
        token: String,
        owner: String,
        repo: String,
        runId: Long
    ): String? = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("$baseUrl/repos/$owner/$repo/actions/runs/$runId/artifacts")
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/vnd.github+json")
            .get()
            .build()

        client.newCall(request).execute().use { res ->
            if (!res.isSuccessful) return@withContext null
            val arr = JSONObject(res.body?.string().orEmpty()).optJSONArray("artifacts")
                ?: return@withContext null
            if (arr.length() > 0) {
                arr.getJSONObject(0).optString("archive_download_url", null)
            } else {
                null
            }
        }
    }

    suspend fun getFailedRunLogs(
        token: String,
        owner: String,
        repo: String,
        runId: Long
    ): String = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("$baseUrl/repos/$owner/$repo/actions/runs/$runId/logs")
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/vnd.github+json")
            .get()
            .build()

        client.newCall(request).execute().use { res ->
            if (!res.isSuccessful) {
                return@withContext "GitHub Actions run #$runId failed (HTTP ${res.code} while fetching logs)."
            }
            val bytes = res.body?.bytes() ?: return@withContext "No log bytes returned."
            val sb = StringBuilder()
            try {
                ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
                    var entry = zis.nextEntry
                    while (entry != null) {
                        if (!entry.isDirectory && entry.name.endsWith(".txt")) {
                            val text = zis.bufferedReader().readText()
                            val errorLines = text.lines().filter {
                                it.contains("error", ignoreCase = true) ||
                                    it.contains("failed", ignoreCase = true) ||
                                    it.contains("exception", ignoreCase = true) ||
                                    it.contains("e: file://", ignoreCase = true)
                            }
                            if (errorLines.isNotEmpty()) {
                                sb.appendLine("=== ${entry.name} ===")
                                errorLines.takeLast(60).forEach { sb.appendLine(it) }
                            }
                        }
                        entry = zis.nextEntry
                    }
                }
            } catch (e: Exception) {
                return@withContext "Log unzip error: ${e.message}"
            }
            sb.toString().ifBlank { "Build failed in run #$runId. Check build.yml, imports, and dependencies." }
        }
    }
}
