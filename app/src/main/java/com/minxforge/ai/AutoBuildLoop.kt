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
            logs = (_state.value.logs + entry).takeLast(120)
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
     * Runs the complete autonomous build + unlimited fast auto-fix loop
     * until GitHub Actions returns a GREEN CHECK (success).
     */
    suspend fun startAutonomousBuild(
        settings: AppSettings,
        config: ProjectConfig
    ) {
        val geminiKey = settings.geminiApiKey.trim()
        val ghToken = settings.githubToken.trim()

        if (geminiKey.isEmpty() || ghToken.isEmpty()) {
            updateStatus(BuildStatus.FAILED, "API Key या GitHub Token खाली है!", 0f)
            addLog("❌ कृपया Settings में Gemini API Key और GitHub Token दोनों सेव करें।", LogLevel.ERROR)
            return
        }

        _state.value = BuildState(
            status = BuildStatus.PLANNING,
            progress = 0.05f,
            currentStep = "GitHub से कनेक्ट हो रहा है...",
            attempt = 0,
            maxAttempts = Int.MAX_VALUE
        )

        try {
            // Step 1: Verify GitHub Token & Username
            val owner = settings.githubUsername.trim().ifEmpty {
                github.getUsername(ghToken)
            }
            addLog("✅ GitHub लॉगिन सफल: $owner", LogLevel.SUCCESS)

            // Step 2: Generate Project Code using Gemini
            updateStatus(BuildStatus.GENERATING_CODE, "Gemini AI पूरा कोड लिख रहा है...", 0.15f)
            addLog("🧠 मॉडल चुन रहा है: ${config.aiModel.displayName}", LogLevel.INFO)

            val (initialFiles, modelUsed) = gemini.generateProjectFiles(
                apiKey = geminiKey,
                config = config,
                onLog = { msg -> addLog(msg, LogLevel.INFO) }
            )

            if (initialFiles.isEmpty()) {
                throw Exception("Gemini ने कोई भी फ़ाइल जनरेट नहीं की।")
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
            addLog("✅ ${initialFiles.size} फ़ाइलें तैयार! (मॉडल: $modelUsed)", LogLevel.SUCCESS)

            // Step 3: Create / Get GitHub Repo
            updateStatus(BuildStatus.UPLOADING_GITHUB, "GitHub Repo तैयार कर रहा है...", 0.30f)
            val (repoName, repoUrl) = github.createOrGetRepo(ghToken, owner, config.projectName)
            _state.value = _state.value.copy(repoName = repoName, repoUrl = repoUrl)
            addLog("📦 Repo तैयार: $repoUrl", LogLevel.SUCCESS)

            // Step 4: Upload all generated files to GitHub
            val currentFiles = initialFiles.toMutableList()
            for ((index, file) in currentFiles.withIndex()) {
                val uploadProgress = 0.30f + (0.25f * (index + 1) / currentFiles.size)
                updateStatus(BuildStatus.UPLOADING_GITHUB, "अपलोड: ${file.path}", uploadProgress)
                github.uploadOrUpdateFile(
                    token = ghToken,
                    owner = owner,
                    repo = repoName,
                    path = file.path,
                    content = file.content,
                    commitMessage = "MinxForge AI: Add ${file.path}"
                )
                addLog("⬆ अपलोड हुआ: ${file.path}", LogLevel.INFO)
                delay(150) // Fast pacing for GitHub API
            }

            // Step 5: Unlimited Autonomous Build & Fast Auto-Fix Loop
            var previousRunId = 0L
            var attempt = 1

            while (currentCoroutineContext().isActive) {
                _state.value = _state.value.copy(attempt = attempt)
                updateStatus(
                    BuildStatus.BUILDING,
                    "GitHub Actions बिल्ड चल रहा है (कोशिश #$attempt)...",
                    0.65f
                )
                addLog("⚙ बिल्ड शुरू होने का इंतज़ार (Attempt #$attempt)...", LogLevel.INFO)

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
                    addLog("⚠ नया Workflow Run अभी नहीं मिला। दोबारा चेक कर रहा है...", LogLevel.WARNING)
                    attempt++
                    continue
                }

                previousRunId = runInfo.id
                _state.value = _state.value.copy(runId = runInfo.id)
                addLog("▶ Actions Run #${runInfo.id} मिला (${runInfo.status})", LogLevel.INFO)

                // Poll until build completes (fast 3s polling)
                var completedRun: WorkflowRunInfo = runInfo
                while (currentCoroutineContext().isActive && completedRun.status != "completed") {
                    delay(3000)
                    val updated = github.getLatestWorkflowRun(ghToken, owner, repoName)
                    if (updated != null && updated.id == runInfo.id) {
                        completedRun = updated
                        updateStatus(
                            BuildStatus.BUILDING,
                            "बिल्ड स्टेटस: ${completedRun.status} (कोशिश #$attempt)",
                            0.75f
                        )
                    }
                }

                if (!currentCoroutineContext().isActive) return

                // Check result!
                if (completedRun.conclusion == "success") {
                    val artifactUrl = github.getArtifactUrl(ghToken, owner, repoName, completedRun.id).orEmpty()
                    _state.value = _state.value.copy(artifactUrl = artifactUrl)
                    updateStatus(BuildStatus.SUCCESS, "बिल्ड सफल! डाउनलोड के लिए तैयार 🎉", 1f)
                    addLog("🎉 GREEN CHECK! #$attempt कोशिश में बिल्ड 100% सफल हो गया!", LogLevel.SUCCESS)
                    if (artifactUrl.isNotEmpty()) {
                        addLog("⬇ Artifact तैयार है: डाउनलोड बटन दबाओ।", LogLevel.SUCCESS)
                    }
                    return
                }

                // Build FAILED -> Fast Auto-Fix!
                addLog("❌ बिल्ड #$attempt फ़ेल (${completedRun.conclusion ?: "unknown"})! तुरंत ऑटो-फिक्स शुरू...", LogLevel.ERROR)

                updateStatus(
                    BuildStatus.FIXING_ERROR,
                    "एरर लॉग पढ़कर कोड ठीक कर रहा है (Fix #$attempt)...",
                    0.82f
                )
                val errorLog = github.getFailedRunLogs(ghToken, owner, repoName, completedRun.id)
                addLog("📋 एरर लॉग पढ़ लिया गया। Gemini को फिक्स के लिए भेज रहा है...", LogLevel.FIX)

                val (fixedFiles, fixModel) = gemini.fixBuildErrors(
                    apiKey = geminiKey,
                    config = config,
                    existingFiles = currentFiles,
                    errorLog = errorLog,
                    onLog = { msg -> addLog(msg, LogLevel.FIX) }
                )

                _state.value = _state.value.copy(activeModelUsed = fixModel)

                if (fixedFiles.isEmpty()) {
                    addLog("⚠ Gemini ने कोई फिक्स फ़ाइल नहीं लौटाई। 1 सेकंड बाद दोबारा कोशिश...", LogLevel.WARNING)
                    delay(1000)
                    attempt++
                    continue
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
                    addLog("🛠 फ़िक्स अपलोड: ${fixed.path}", LogLevel.FIX)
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
                addLog("🔁 दोबारा GitHub Actions बिल्ड ट्रिगर कर दिया गया है...", LogLevel.INFO)
                attempt++
            }

        } catch (e: Exception) {
            updateStatus(BuildStatus.FAILED, "एरर: ${e.message ?: "अज्ञात समस्या"}", 0f)
            addLog("❌ क्रिटिकल एरर: ${e.message}", LogLevel.ERROR)
        }
    }
}
