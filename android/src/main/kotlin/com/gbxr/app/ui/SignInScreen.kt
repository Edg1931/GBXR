package com.gbxr.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gbxr.app.data.DebugDraft

@Composable
fun SignInScreen(
    showDebug: Boolean,
    draft: DebugDraft,
    onDraft: (DebugDraft) -> Unit,
    busy: Boolean,
    message: String?,
    onSignIn: (email: String, password: String) -> Unit,
    onSignUp: (email: String, password: String) -> Unit,
    onDevUser: () -> Unit,
    onSaveDebug: () -> Unit,
    email: String,
    password: String,
    onEmail: (String) -> Unit,
    onPassword: (String) -> Unit,
) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Sign in", fontSize = 32.sp)
        Text("Use the email and password for your GBXR account.", fontSize = 18.sp)
        OutlinedTextField(
            value = email,
            onValueChange = onEmail,
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Email") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
        )
        OutlinedTextField(
            value = password,
            onValueChange = onPassword,
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Password") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(enabled = !busy, onClick = { onSignIn(email.trim(), password) }) {
                Text("Sign in", fontSize = 18.sp)
            }
            OutlinedButton(enabled = !busy, onClick = { onSignUp(email.trim(), password) }) {
                Text("Create account", fontSize = 18.sp)
            }
        }
        if (!message.isNullOrBlank()) Text(message, fontSize = 18.sp)
        if (showDebug) {
            OutlinedButton(enabled = !busy, onClick = onDevUser) {
                Text("Continue as local dev user", fontSize = 18.sp)
            }
            DebugSettingsForm(draft = draft, onChange = onDraft, onSave = onSaveDebug)
        }
    }
}
