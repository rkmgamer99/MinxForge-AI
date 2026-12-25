package com.minxforge.ai

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun SettingsScreen(
    onKeysSaved: (geminiApiKey: String, githubToken: String) -> Unit = { _, _ -> }
) {
    val context = LocalContext.current
    val prefs = remember {
        context.getSharedPreferences("minxforge_prefs", Context.MODE_PRIVATE)
    }

    var geminiApiKey by remember {
        mutableStateOf(prefs.getString("gemini_api_key", "") ?: "")
    }
    var githubToken by remember {
        mutableStateOf(prefs.getString("github_token", "") ?: "")
    }

    var showGeminiKey by remember { mutableStateOf(false) }
    var showGithubToken by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf("") }

    // स्क्रीन खुलते ही सेव की हुई keys को आगे भेज दो
    LaunchedEffect(Unit) {
        if (geminiApiKey.isNotBlank() || githubToken.isNotBlank()) {
            onKeysSaved(geminiApiKey, githubToken)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            text = "API & GitHub Settings",
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold
        )

        Text(
            text = "दोनों Key एक बार सेव करने के बाद फ़ोन में हमेशा सेव रहेंगी। ऐप बंद करने पर भी दोबारा पेस्ट नहीं करनी पड़ेंगी।",
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        // Gemini API Key Box
        OutlinedTextField(
            value = geminiApiKey,
            onValueChange = { geminiApiKey = it },
            label = { Text("Gemini API Key") },
            placeholder = { Text("AIza...") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            visualTransformation = if (showGeminiKey) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = {
                TextButton(onClick = { showGeminiKey = !showGeminiKey }) {
                    Text(if (showGeminiKey) "Hide" else "Show")
                }
            }
        )

        // GitHub Personal Access Token Box
        OutlinedTextField(
            value = githubToken,
            onValueChange = { githubToken = it },
            label = { Text("GitHub Personal Access Token") },
            placeholder = { Text("ghp_...") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            visualTransformation = if (showGithubToken) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = {
                TextButton(onClick = { showGithubToken = !showGithubToken }) {
                    Text(if (showGithubToken) "Hide" else "Show")
                }
            }
        )

        // Save Settings Button
        Button(
            onClick = {
                val cleanGemini = geminiApiKey.trim()
                val cleanGithub = githubToken.trim()

                prefs.edit()
                    .putString("gemini_api_key", cleanGemini)
                    .putString("github_token", cleanGithub)
                    .apply()

                geminiApiKey = cleanGemini
                githubToken = cleanGithub

                onKeysSaved(cleanGemini, cleanGithub)
                statusMessage = "✅ Settings हमेशा के लिए सेव हो गईं!"
            },
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
        ) {
            Text(
                text = "SAVE SETTINGS",
                fontWeight = FontWeight.Bold
            )
        }

        // Clear Button (सिर्फ़ ज़रूरत पड़ने पर)
        OutlinedButton(
            onClick = {
                prefs.edit()
                    .remove("gemini_api_key")
                    .remove("github_token")
                    .apply()

                geminiApiKey = ""
                githubToken = ""
                onKeysSaved("", "")
                statusMessage = "🗑️ सेव की हुई Keys हटा दी गईं।"
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Clear Saved Keys")
        }

        if (statusMessage.isNotEmpty()) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.secondaryContainer
                )
            ) {
                Text(
                    text = statusMessage,
                    modifier = Modifier.padding(12.dp),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }
}
