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

    /**
     * Runs the complete autonomous build + smart auto-fix loop
     * with empty-fix protection and bounded retries.
     */
    suspend fun startAutonomousBuild(
        settings: AppSettings,
        config: ProjectConfig
    ) {
        val geminiKey = settings.geminiApiKey.trim()
        val ghToken = settings.githubToken.trim()

        if (geminiKey.isEmpty() || ghToken.isEmpty()) {
            updateStatus(BuildStatus.FAILED, "API Key or GitHub Token is missing!", 0f)
            addLog("ERROR: Please save both Gemini API Key and GitHub Token in Settings.", LogLevel.ERROR)
            return
        }

        val maxAttempts = settings.maxRetries.coerceIn(1, 10)

        _state.value = BuildState(
            status = BuildStatus.PLANNING,
            progress = 0.05f,
            currentStep = "Connecting to GitHub...",
            attempt = 0,
            maxAttempts = maxAttempts
        )

        try {
            // Step 1: Verify GitHub Token & Username
            val owner = settings.githubUsername.trim().ifEmpty {
                github.getUsername(ghToken)
            }
            addLog("GitHub login successful: $owner", LogLevel.SUCCESS)

            // Step 2: Generate Project Code using Gemini
            updateStatus(BuildStatus.GENERATING_CODE, "Gemini AI is generating project code...", 0.15f)
            addLog("Selecting model: ${config.aiModel.displayName}", LogLevel.INFO)

            val (initialFiles, modelUsed) = gemini.generateProjectFiles(
                apiKey = geminiKey,
                config = config,
                onLog = { msg -> addLog(msg, LogLevel.INFO) }
            )

            if (initialFiles.isEmpty()) {
                throw Exception("Gemini did not return any project files.")
            }

            // Pick a main file for Live Preview
            val previewFile = initialFiles.firstOrNull {
                it.path.contains("MainActivity", ignoreCase = true) ||
                    it.path.endsWith(".kt") ||
                    it.path.endsWith(".java")
            } ?: initialFiles.first()

            _state.value = _state.value.copy(
                activeModelUsed = modelUsed,
                files = initialFiles,
                livePreviewCode = previewFile.content
            )
            addLog("${initialFiles.size} files generated! (Model: $modelUsed)", LogLevel.SUCCESS)

            // Step 3: Create / Get GitHub Repo
            updateStatus(BuildStatus.UPLOADING_GITHUB, "Preparing GitHub repository...", 0.30f)
            val (repoName, repoUrl) = github.createOrGetRepo(ghToken, owner, config.projectName)
            _state.value = _state.value.copy(repoName = repoName, repoUrl = repoUrl)
            addLog("Repo ready: $repoUrl", LogLevel.SUCCESS)

            // Step 4: Upload all generated files to GitHub
            val currentFiles = initialFiles.toMutableList()
            for ((index, file) in currentFiles.withIndex()) {
                val uploadProgress = 0.30f + (0.25f * (index + 1) / currentFiles.size)
                updateStatus(BuildStatus.UPLOADING_GITHUB, "Uploading: ${file.path}", uploadProgress)
                github.uploadOrUpdateFile(
                    token = ghToken,
                    owner = owner,
                    repo = repoName,
                    path = file.path,
                    content = file.content,
                    commitMessage = "MinxForge AI: Add ${file.path}"
                )
                addLog("Uploaded: ${file.path}", LogLevel.INFO)
                delay(150)
            }

            // Step 5: Autonomous Build & Smart Auto-Fix Loop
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

                // Wait for the new workflow run to appear (fast 3s polling)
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
                    return
                }

                previousRunId = runInfo.id
                _state.value = _state.value.copy(runId = runInfo.id)
                addLog("Actions Run #${runInfo.id} found (${runInfo.status})", LogLevel.INFO)

                // Poll until build completes (fast 3s polling)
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

                // Check result!
                if (completedRun.conclusion == "success") {
                    val artifactUrl = github.getArtifactUrl(ghToken, owner, repoName, completedRun.id).orEmpty()
                    _state.value = _state.value.copy(artifactUrl = artifactUrl)
                    updateStatus(BuildStatus.SUCCESS, "Build succeeded! Ready to download.", 1f)
                    addLog("GREEN CHECK! Build succeeded on attempt #$attempt!", LogLevel.SUCCESS)
                    if (artifactUrl.isNotEmpty()) {
                        addLog("Artifact ready: Tap the Download button.", LogLevel.SUCCESS)
                    }
                    return
                }

                // Stop if we reached maxAttempts
                if (attempt >= maxAttempts) {
                    addLog("Build failed after $maxAttempts attempts. Please check the logs on GitHub.", LogLevel.ERROR)
                    updateStatus(BuildStatus.FAILED, "Build failed (max retries reached).", 0.85f)
                    return
                }

                // Build FAILED -> Fast Auto-Fix with Empty-Fix Guard!
                addLog("Build #$attempt failed (${completedRun.conclusion ?: "unknown"}). Starting auto-fix...", LogLevel.ERROR)
                updateStatus(
                    BuildStatus.FIXING_ERROR,
                    "Reading error logs and fixing code (Fix #$attempt)...",
                    0.82f
                )
                val errorLog = github.getFailedRunLogs(ghToken, owner, repoName, completedRun.id)
                addLog("Error log fetched. Sending to Gemini for auto-fix...", LogLevel.FIX)

                var fixedFiles: List<GeneratedFile> = emptyList()
                var fixModel = ""

                // Empty-Fix Guard: Retry Gemini up to 3 times directly without re-polling GitHub
                for (fixTry in 1..3) {
                    if (!currentCoroutineContext().isActive) return
                    val (filesResult, modelResult) = gemini.fixBuildErrors(
                        apiKey = geminiKey,
                        config = config,
                        existingFiles = currentFiles,
                        errorLog = errorLog,
                        onLog = { msg -> addLog(msg, LogLevel.FIX) }
                    )
                    fixModel = modelResult
                    if (filesResult.isNotEmpty()) {
                        fixedFiles = filesResult
                        break
                    } else {
                        addLog("Gemini returned no fix files (try $fixTry/3). Retrying in 2s...", LogLevel.WARNING)
                        delay(2000)
                    }
                }

                _state.value = _state.value.copy(activeModelUsed = fixModel)

                if (fixedFiles.isEmpty()) {
                    addLog("Auto-fix could not generate updated files after 3 tries. Stopping loop.", LogLevel.ERROR)
                    updateStatus(BuildStatus.FAILED, "Auto-fix returned no files. Check GitHub logs.", 0.82f)
                    return
                }

                // Update local list and push fixed files to GitHub (triggers next build)
                for (fixed in fixedFiles) {
                    val idx = currentFiles.indexOfFirst { it.path == fixed.path }
                    if (idx >= 0) {
                        currentFiles[idx] = fixed
                    } else {
                        currentFiles.add(fixed)
                    }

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

                // Update state with latest files & preview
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
        }
    }
}
