package com.minxforge.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.Base64
import java.util.concurrent.TimeUnit

data class BuildArtifact(
    val name: String,
    val downloadUrl: String,
    val sizeBytes: Long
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
                throw Exception("GitHub लॉगिन फ़ेल: HTTP ${response.code} - $body")
            }
            JSONObject(body).getString("login")
        }
    }

    suspend fun createRepoIfMissing(
        token: String,
        owner: String,
        repoName: String
    ): Unit = withContext(Dispatchers.IO) {
        val checkReq = Request.Builder()
            .url("$baseUrl/repos/$owner/$repoName")
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/vnd.github+json")
            .get()
            .build()

        client.newCall(checkReq).execute().use { res ->
            if (res.isSuccessful) return@withContext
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
            if (!res.isSuccessful) {
                throw Exception("Repo बनाने में एरर: HTTP ${res.code} - ${res.body?.string().orEmpty()}")
            }
        }
    }

    suspend fun uploadOrUpdateFile(
        token: String,
        owner: String,
        repoName: String,
        filePath: String,
        content: String,
        commitMessage: String = "Update $filePath"
    ): Unit = withContext(Dispatchers.IO) {
        val url = "$baseUrl/repos/$owner/$repoName/contents/$filePath"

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
                throw Exception("फ़ाइल अपलोड फ़ेल ($filePath): HTTP ${res.code} - ${res.body?.string().orEmpty()}")
            }
        }
    }

    suspend fun getLatestWorkflowRun(
        token: String,
        owner: String,
        repoName: String
    ): JSONObject? = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("$baseUrl/repos/$owner/$repoName/actions/runs?per_page=1")
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/vnd.github+json")
            .get()
            .build()

        client.newCall(request).execute().use { res ->
            if (!res.isSuccessful) return@withContext null
            val runs = JSONObject(res.body?.string().orEmpty()).optJSONArray("workflow_runs")
            if (runs != null && runs.length() > 0) runs.getJSONObject(0) else null
        }
    }

    suspend fun getRunArtifacts(
        token: String,
        owner: String,
        repoName: String,
        runId: Long
    ): List<BuildArtifact> = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("$baseUrl/repos/$owner/$repoName/actions/runs/$runId/artifacts")
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/vnd.github+json")
            .get()
            .build()

        client.newCall(request).execute().use { res ->
            if (!res.isSuccessful) return@withContext emptyList()
            val arr = JSONObject(res.body?.string().orEmpty()).optJSONArray("artifacts")
                ?: return@withContext emptyList()
            val list = mutableListOf<BuildArtifact>()
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                list.add(
                    BuildArtifact(
                        name = obj.optString("name", "build-output"),
                        downloadUrl = obj.optString("archive_download_url", ""),
                        sizeBytes = obj.optLong("size_in_bytes", 0L)
                    )
                )
            }
            list
        }
    }
}
