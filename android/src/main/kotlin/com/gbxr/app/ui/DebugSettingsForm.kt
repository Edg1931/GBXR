package com.gbxr.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gbxr.app.data.DebugDraft

/** Debug-only fields for the backend URL, Supabase project, and panel size. */
@Composable
fun DebugSettingsForm(
    draft: DebugDraft,
    onChange: (DebugDraft) -> Unit,
    onSave: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Debug settings", fontSize = 22.sp)
        Text(
            "Cleartext is allowed only to localhost and 127.0.0.1 (adb reverse tcp:8787 tcp:8787). " +
                "A dev user id sends dev:<id> and only works with a local backend started with DEV_AUTH=1. " +
                "Leave it blank to use Supabase. Release builds ignore all of this.",
            fontSize = 16.sp,
        )
        Field("Backend URL", draft.backendUrl) { onChange(draft.copy(backendUrl = it)) }
        Field("Supabase URL", draft.supabaseUrl) { onChange(draft.copy(supabaseUrl = it)) }
        OutlinedTextField(
            value = draft.supabaseAnonKey,
            onValueChange = { onChange(draft.copy(supabaseAnonKey = it)) },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Supabase anon key") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
        )
        Field("Local dev user id", draft.devUserId) { onChange(draft.copy(devUserId = it)) }
        Field("Panel width dp", draft.panelWidth, KeyboardType.Number) { onChange(draft.copy(panelWidth = it)) }
        Field("Panel height dp", draft.panelHeight, KeyboardType.Number) { onChange(draft.copy(panelHeight = it)) }
        Button(onClick = onSave) { Text("Save settings", fontSize = 18.sp) }
    }
}

@Composable
private fun Field(
    label: String,
    value: String,
    keyboard: KeyboardType = KeyboardType.Uri,
    onChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        modifier = Modifier.fillMaxWidth(),
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard),
    )
}
