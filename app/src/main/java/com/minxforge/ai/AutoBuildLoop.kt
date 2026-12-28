package com.minxforge.ai

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class AutoBuildLoop(
    private val gemini: GeminiEngine = GeminiEngine(),
    private val github: GitHubEngine = GitHubEngine()
) {

    private val _state = MutableStateFlow(BuildState())
    val state: StateFlow<BuildState> = _state.asStateFlow()

    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
    private val dateTimeFormat = SimpleDateFormat("dd MMM, HH:mm", Locale.getDefault())

    private fun addLog(message: String, level: LogLevel = LogLevel.INFO) {
        val entry = LogEntry(
            timestamp = timeFormat.format(Date()),
            message = message,
            level = level
        )
        _state.value = _state.value.copy(
            logs = (_state.value.logs + entry).takeLast(150)
        )
    }

    private fun updateStatus(
        status: BuildStatus,
        step: String,
        progress: Float
    ) {
        _state.value = _state.value.copy(
            status = status,
            currentStep = step,
            progress = progress.coerceIn(0f, 1f)
        )
    }

    fun reset() {
        _state.value = BuildState()
    }

    suspend fun startAutonomousBuild(
        settings: AppSettings,
        config: ProjectConfig,
        onHistoryUpdate: (ProjectHistoryItem) -> Unit = {}
    ) {
        val primaryKey = settings.geminiApiKey.trim()
        val secondaryKey = settings.secondaryApiKey.trim()
        val ghToken = settings.githubToken.trim()
        val timeoutMins = settings.timeoutMinutes.coerceAtLeast(1)

        if ((primaryKey.isEmpty() && secondaryKey.isEmpty()) || ghToken.isEmpty()) {
            updateStatus(BuildStatus.FAILED, "API Key or GitHub Token is missing!", 0f)
            addLog("ERROR: Please save at least one API Key and GitHub Token in Settings.", LogLevel.ERROR)
            return
        }

        val maxAttempts = settings.maxRetries.coerceIn(1, 10)

        _state.value = BuildState(
            status = BuildStatus.PLANNING,
            progress = 0.05f,
            currentStep = if (config.isUpdateMode) "Connecting to GitHub for Update..." else "Connecting to GitHub...",
            attempt = 0,
            maxAttempts = maxAttempts
        )

        var repoName = config.projectName.trim().replace(Regex("[^a-zA-Z0-9_-]"), "-").ifEmpty { "minxforge-project" }
        var repoUrl = ""
        val currentFiles = mutableListOf<GeneratedFile>()

        try {
            val owner = settings.githubUsername.trim().ifEmpty {
                github.getUsername(ghToken)
            }
            addLog("GitHub login successful: $owner", LogLevel.SUCCESS)

            val (rName, rUrl) = github.createOrGetRepo(ghToken, owner, config.projectName)
            repoName = rName
            repoUrl = rUrl
            _state.value = _state.value.copy(repoName = repoName, repoUrl = repoUrl)
            addLog("Repo ready: $repoUrl", LogLevel.SUCCESS)

            val filesToUpload: List<GeneratedFile>
            val modelUsed: String

            if (config.isUpdateMode) {
                updateStatus(BuildStatus.GENERATING_CODE, "Fetching existing repo files...", 0.15f)
                val existingFiles = github.fetchRepoFiles(ghToken, owner, repoName)
                addLog("Fetched ${existingFiles.size} existing files from $repoName", LogLevel.INFO)

                currentFiles.addAll(existingFiles)
                updateStatus(BuildStatus.GENERATING_CODE, "AI is applying your updates...", 0.25f)
                val (updated, used) = gemini.updateProjectFiles(
                    apiKey = primaryKey,
                    secondaryApiKey = secondaryKey,
                    config = config,
                    existingFiles = existingFiles,
                    timeoutMinutes = timeoutMins,
                    onLog = { msg -> addLog(msg, LogLevel.INFO) }
                )
                if (updated.isEmpty()) {
                    throw Exception("AI did not return any updated files.")
                }
                filesToUpload = updated
                modelUsed = used

                for (u in updated) {
                    val idx = currentFiles.indexOfFirst { it.path == u.path }
                    if (idx >= 0) currentFiles[idx] = u else currentFiles.add(u)
                }
                addLog("${updated.size} files updated! (Model: $modelUsed)", LogLevel.SUCCESS)
            } else {
                updateStatus(BuildStatus.GENERATING_CODE, "AI is generating project code...", 0.15f)
                addLog("Selecting model: ${config.aiModel.displayName} (Timeout: ${timeoutMins}m)", LogLevel.INFO)

                val (initialFiles, used) = gemini.generateProjectFiles(
                    apiKey = primaryKey,
                    secondaryApiKey = secondaryKey,
                    config = config,
                    timeoutMinutes = timeoutMins,
                    onLog = { msg -> addLog(msg, LogLevel.INFO) }
                )
                if (initialFiles.isEmpty()) {
                    throw Exception("AI did not return any project files.")
                }
                filesToUpload = initialFiles
                modelUsed = used
                currentFiles.addAll(initialFiles)
                addLog("${initialFiles.size} files generated! (Model: $modelUsed)", LogLevel.SUCCESS)
            }

            val previewFile = currentFiles.firstOrNull {
                it.path.contains("MainActivity", ignoreCase = true) ||
                    it.path.endsWith(".kt") ||
                    it.path.endsWith(".java")
            } ?: currentFiles.first()

            _state.value = _state.value.copy(
                activeModelUsed = modelUsed,
                files = currentFiles.toList(),
                livePreviewCode = previewFile.content
            )

            for ((index, file) in filesToUpload.withIndex()) {
                val uploadProgress = 0.30f + (0.25f * (index + 1) / filesToUpload.size)
                updateStatus(BuildStatus.UPLOADING_GITHUB, "Uploading: ${file.path}", uploadProgress)
                val commitMsg = if (config.isUpdateMode) {
                    "MinxForge AI Update: ${file.path}"
                } else {
                    "MinxForge AI: Add ${file.path}"
                }
                github.uploadOrUpdateFile(
                    token = ghToken,
                    owner = owner,
                    repo = repoName,
                    path = file.path,
                    content = file.content,
                    commitMessage = commitMsg
                )
                addLog("Uploaded: ${file.path}", LogLevel.INFO)
                delay(150)
            }

            var previousRunId = 0L
            var attempt = 1

            while (currentCoroutineContext().isActive && attempt <= maxAttempts) {
                _state.value = _state.value.copy(attempt = attempt)
                updateStatus(
                    BuildStatus.BUILDING,
                    "GitHub Actions build running (Attempt #$attempt/$maxAttempts)...",
                    0.65f
                )
                addLog("Waiting for workflow run to start (Attempt #$attempt)...", LogLevel.INFO)

                var runInfo: WorkflowRunInfo? = null
                for (waitTry in 1..20) {
                    if (!currentCoroutineContext().isActive) return
                    delay(3000)
                    val latest = github.getLatestWorkflowRun(ghToken, owner, repoName)
                    if (latest != null && latest.id != previousRunId) {
                        runInfo = latest
                        break
                    }
                }

                if (runInfo == null) {
                    addLog("No new Workflow Run detected after 60s. Stopping to prevent an infinite loop.", LogLevel.ERROR)
                    updateStatus(BuildStatus.FAILED, "Workflow run not found. Check GitHub Actions.", 0.65f)
                    saveHistoryItem(onHistoryUpdate, config, repoName, repoUrl, "FAILED", currentFiles.size)
                    return
                }

                previousRunId = runInfo.id
                _state.value = _state.value.copy(runId = runInfo.id)
                addLog("Actions Run #${runInfo.id} found (${runInfo.status})", LogLevel.INFO)

                var completedRun: WorkflowRunInfo = runInfo
                while (currentCoroutineContext().isActive && completedRun.status != "completed") {
                    delay(3000)
                    val updated = github.getLatestWorkflowRun(ghToken, owner, repoName)
                    if (updated != null && updated.id == runInfo.id) {
                        completedRun = updated
                        updateStatus(
                            BuildStatus.BUILDING,
                            "Build status: ${completedRun.status} (Attempt #$attempt/$maxAttempts)",
                            0.75f
                        )
                    }
                }

                if (!currentCoroutineContext().isActive) return

                if (completedRun.conclusion == "success") {
                    val artifactUrl = github.getArtifactUrl(ghToken, owner, repoName, completedRun.id).orEmpty()
                    _state.value = _state.value.copy(artifactUrl = artifactUrl)
                    updateStatus(BuildStatus.SUCCESS, "Build succeeded! Ready to download.", 1f)
                    addLog("GREEN CHECK! Build succeeded on attempt #$attempt!", LogLevel.SUCCESS)
                    if (artifactUrl.isNotEmpty()) {
                        addLog("Artifact ready: Tap the Download button.", LogLevel.SUCCESS)
                    }
                    saveHistoryItem(onHistoryUpdate, config, repoName, repoUrl, "SUCCESS", currentFiles.size)
                    return
                }

                if (attempt >= maxAttempts) {
                    addLog("Build failed after $maxAttempts attempts. Please check the logs on GitHub.", LogLevel.ERROR)
                    updateStatus(BuildStatus.FAILED, "Build failed (max retries reached).", 0.85f)
                    saveHistoryItem(onHistoryUpdate, config, repoName, repoUrl, "FAILED", currentFiles.size)
                    return
                }

                addLog("Build #$attempt failed (${completedRun.conclusion ?: "unknown"}). Starting auto-fix...", LogLevel.ERROR)
                updateStatus(
                    BuildStatus.FIXING_ERROR,
                    "Reading error logs and fixing code (Fix #$attempt)...",
                    0.82f
                )
                val errorLog = github.getFailedRunLogs(ghToken, owner, repoName, completedRun.id)
                addLog("Error log fetched. Sending to AI for auto-fix...", LogLevel.FIX)

                var fixedFiles: List<GeneratedFile> = emptyList()
                var fixModel = ""

                for (fixTry in 1..3) {
                    if (!currentCoroutineContext().isActive) return
                    val (filesResult, modelResult) = gemini.fixBuildErrors(
                        apiKey = primaryKey,
                        secondaryApiKey = secondaryKey,
                        config = config,
                        existingFiles = currentFiles,
                        errorLog = errorLog,
                        timeoutMinutes = timeoutMins,
                        onLog = { msg -> addLog(msg, LogLevel.FIX) }
                    )
                    fixModel = modelResult
                    if (filesResult.isNotEmpty()) {
                        fixedFiles = filesResult
                        break
                    } else {
                        addLog("AI returned no fix files (try $fixTry/3). Retrying in 2s...", LogLevel.WARNING)
                        delay(2000)
                    }
                }

                _state.value = _state.value.copy(activeModelUsed = fixModel)

                if (fixedFiles.isEmpty()) {
                    addLog("Auto-fix could not generate updated files after 3 tries. Stopping loop.", LogLevel.ERROR)
                    updateStatus(BuildStatus.FAILED, "Auto-fix returned no files. Check GitHub logs.", 0.82f)
                    saveHistoryItem(onHistoryUpdate, config, repoName, repoUrl, "FAILED", currentFiles.size)
                    return
                }

                for (fixed in fixedFiles) {
                    val idx = currentFiles.indexOfFirst { it.path == fixed.path }
                    if (idx >= 0) currentFiles[idx] = fixed else currentFiles.add(fixed)

                    github.uploadOrUpdateFile(
                        token = ghToken,
                        owner = owner,
                        repo = repoName,
                        path = fixed.path,
                        content = fixed.content,
                        commitMessage = "MinxForge AI Auto-Fix #$attempt: ${fixed.path}"
                    )
                    addLog("Fix uploaded: ${fixed.path}", LogLevel.FIX)
                    delay(150)
                }

                val updatedPreview = currentFiles.firstOrNull {
                    it.path.contains("MainActivity", ignoreCase = true) ||
                        it.path.endsWith(".kt") ||
                        it.path.endsWith(".java")
                } ?: currentFiles.first()

                _state.value = _state.value.copy(
                    files = currentFiles.toList(),
                    livePreviewCode = updatedPreview.content
                )
                addLog("Triggered new GitHub Actions build with updated files...", LogLevel.INFO)
                attempt++
            }

        } catch (e: Exception) {
            updateStatus(BuildStatus.FAILED, "Error: ${e.message ?: "Unknown error"}", 0f)
            addLog("Critical error: ${e.message}", LogLevel.ERROR)
            if (repoUrl.isNotEmpty()) {
                saveHistoryItem(onHistoryUpdate, config, repoName, repoUrl, "FAILED", currentFiles.size)
            }
        }
    }

    private fun saveHistoryItem(
        callback: (ProjectHistoryItem) -> Unit,
        config: ProjectConfig,
        repoName: String,
        repoUrl: String,
        status: String,
        fileCount: Int
    ) {
        callback(
            ProjectHistoryItem(
                projectName = config.projectName.ifBlank { repoName },
                repoName = repoName,
                repoUrl = repoUrl,
                type = config.type,
                pluginPlatform = config.pluginPlatform,
                pluginVersion = config.pluginVersion,
                modLoader = config.modLoader,
                modVersion = config.modVersion,
                lastStatus = status,
                lastPrompt = config.prompt.take(120),
                lastUpdated = dateTimeFormat.format(Date()),
                fileCount = fileCount
            )
        )
    }
}
