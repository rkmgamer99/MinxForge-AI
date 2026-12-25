package com.minxforge.ai

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.UserProfileChangeRequest

enum class AuthMode { SIGN_IN, SIGN_UP, FORGOT_PASSWORD }

@Composable
fun AuthScreen(
    onAuthSuccess: () -> Unit
) {
    val context = LocalContext.current
    val auth = remember { FirebaseAuth.getInstance() }

    var mode by remember { mutableStateOf(AuthMode.SIGN_IN) }
    var firstName by remember { mutableStateOf("") }
    var lastName by remember { mutableStateOf("") }
    var username by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }
    var isLoading by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var successMessage by remember { mutableStateOf<String?>(null) }

    val bgBrush = Brush.verticalGradient(
        colors = listOf(Color(0xFF0B0E14), Color(0xFF141A26), Color(0xFF0B0E14))
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(bgBrush)
            .padding(20.dp),
        contentAlignment = Alignment.Center
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = Color(0xFF1A2232).copy(alpha = 0.95f))
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "MinxForge AI",
                    fontSize = 28.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF5CE1E6)
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = when (mode) {
                        AuthMode.SIGN_IN -> "Welcome back! Sign in to continue"
                        AuthMode.SIGN_UP -> "Create your developer account"
                        AuthMode.FORGOT_PASSWORD -> "Reset password via Gmail link"
                    },
                    fontSize = 14.sp,
                    color = Color(0xFF9AA5B8)
                )

                Spacer(modifier = Modifier.height(20.dp))

                if (mode == AuthMode.SIGN_UP) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedTextField(
                            value = firstName,
                            onValueChange = { firstName = it },
                            label = { Text("First Name") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                            colors = authTextFieldColors()
                        )
                        OutlinedTextField(
                            value = lastName,
                            onValueChange = { lastName = it },
                            label = { Text("Last Name") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                            colors = authTextFieldColors()
                        )
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedTextField(
                        value = username,
                        onValueChange = { username = it },
                        label = { Text("Username") },
                        leadingIcon = {
                            Icon(Icons.Default.Person, contentDescription = null, tint = Color(0xFF5CE1E6))
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        colors = authTextFieldColors()
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                }

                OutlinedTextField(
                    value = email,
                    onValueChange = { email = it },
                    label = { Text("Email Address") },
                    leadingIcon = {
                        Icon(Icons.Default.Email, contentDescription = null, tint = Color(0xFF5CE1E6))
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = authTextFieldColors()
                )

                if (mode != AuthMode.FORGOT_PASSWORD) {
                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text("Password") },
                        leadingIcon = {
                            Icon(Icons.Default.Lock, contentDescription = null, tint = Color(0xFF5CE1E6))
                        },
                        trailingIcon = {
                            IconButton(onClick = { passwordVisible = !passwordVisible }) {
                                Icon(
                                    imageVector = if (passwordVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = "Toggle password",
                                    tint = Color(0xFF9AA5B8)
                                )
                            }
                        },
                        visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        colors = authTextFieldColors()
                    )
                }

                if (mode == AuthMode.SIGN_IN) {
                    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                        TextButton(onClick = {
                            mode = AuthMode.FORGOT_PASSWORD
                            errorMessage = null
                            successMessage = null
                        }) {
                            Text("Forgot Password?", color = Color(0xFF5CE1E6), fontSize = 13.sp)
                        }
                    }
                } else {
                    Spacer(modifier = Modifier.height(12.dp))
                }

                errorMessage?.let {
                    Text(it, color = Color(0xFFFF6B6B), fontSize = 13.sp, modifier = Modifier.padding(bottom = 8.dp))
                }
                successMessage?.let {
                    Text(it, color = Color(0xFF4ADE80), fontSize = 13.sp, modifier = Modifier.padding(bottom = 8.dp))
                }

                Button(
                    onClick = {
                        errorMessage = null
                        successMessage = null
                        val cleanEmail = email.trim()

                        if (cleanEmail.isEmpty()) {
                            errorMessage = "Please enter your email address."
                            return@Button
                        }

                        when (mode) {
                            AuthMode.SIGN_IN -> {
                                if (password.length < 6) {
                                    errorMessage = "Password must be at least 6 characters."
                                    return@Button
                                }
                                isLoading = true
                                auth.signInWithEmailAndPassword(cleanEmail, password)
                                    .addOnCompleteListener { task ->
                                        isLoading = false
                                        if (task.isSuccessful) {
                                            Toast.makeText(context, "Login successful!", Toast.LENGTH_SHORT).show()
                                            onAuthSuccess()
                                        } else {
                                            errorMessage = task.exception?.localizedMessage ?: "Sign in failed."
                                        }
                                    }
                            }

                            AuthMode.SIGN_UP -> {
                                if (firstName.isBlank() || username.isBlank()) {
                                    errorMessage = "Please fill First Name and Username."
                                    return@Button
                                }
                                if (password.length < 6) {
                                    errorMessage = "Password must be at least 6 characters."
                                    return@Button
                                }
                                isLoading = true
                                auth.createUserWithEmailAndPassword(cleanEmail, password)
                                    .addOnCompleteListener { task ->
                                        if (task.isSuccessful) {
                                            val displayName = "${firstName.trim()} ${lastName.trim()}".trim()
                                            val profileUpdates = UserProfileChangeRequest.Builder()
                                                .setDisplayName("$displayName (@${username.trim()})")
                                                .build()
                                            auth.currentUser?.updateProfile(profileUpdates)
                                                ?.addOnCompleteListener {
                                                    isLoading = false
                                                    Toast.makeText(context, "Account created!", Toast.LENGTH_SHORT).show()
                                                    onAuthSuccess()
                                                }
                                        } else {
                                            isLoading = false
                                            errorMessage = task.exception?.localizedMessage ?: "Sign up failed."
                                        }
                                    }
                            }

                            AuthMode.FORGOT_PASSWORD -> {
                                isLoading = true
                                auth.sendPasswordResetEmail(cleanEmail)
                                    .addOnCompleteListener { task ->
                                        isLoading = false
                                        if (task.isSuccessful) {
                                            successMessage = "Reset link sent! Check your Gmail inbox or spam folder."
                                        } else {
                                            errorMessage = task.exception?.localizedMessage ?: "Could not send reset email."
                                        }
                                    }
                            }
                        }
                    },
                    enabled = !isLoading,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFF5CE1E6),
                        contentColor = Color(0xFF0B0E14)
                    )
                ) {
                    if (isLoading) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(22.dp),
                            color = Color(0xFF0B0E14),
                            strokeWidth = 2.dp
                        )
                    } else {
                        Text(
                            text = when (mode) {
                                AuthMode.SIGN_IN -> "Sign In"
                                AuthMode.SIGN_UP -> "Create Account"
                                AuthMode.FORGOT_PASSWORD -> "Send Reset Link"
                            },
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp
                        )
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = when (mode) {
                            AuthMode.SIGN_IN -> "Don't have an account?"
                            AuthMode.SIGN_UP -> "Already have an account?"
                            AuthMode.FORGOT_PASSWORD -> "Remembered your password?"
                        },
                        color = Color(0xFF9AA5B8),
                        fontSize = 13.sp
                    )
                    TextButton(onClick = {
                        mode = if (mode == AuthMode.SIGN_IN) AuthMode.SIGN_UP else AuthMode.SIGN_IN
                        errorMessage = null
                        successMessage = null
                    }) {
                        Text(
                            text = if (mode == AuthMode.SIGN_IN) "Sign Up" else "Sign In",
                            color = Color(0xFF5CE1E6),
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun authTextFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = Color(0xFF5CE1E6),
    unfocusedBorderColor = Color(0xFF334155),
    focusedLabelColor = Color(0xFF5CE1E6),
    unfocusedLabelColor = Color(0xFF9AA5B8),
    focusedTextColor = Color.White,
    unfocusedTextColor = Color.White,
    cursorColor = Color(0xFF5CE1E6)
)
