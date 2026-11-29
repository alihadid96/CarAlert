package com.caralert.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.caralert.app.R
import com.caralert.app.data.Api
import com.caralert.app.data.Prefs
import com.caralert.app.data.model.AuthResponse
import com.caralert.app.ui.AppState
import com.caralert.app.ui.theme.Brand
import com.caralert.app.ui.theme.Brand2
import kotlinx.coroutines.launch
import java.util.Locale

@Composable
private fun Logo() {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
        Box(
            Modifier.size(84.dp).background(Brush.linearGradient(listOf(Brand, Brand2)), RoundedCornerShape(26.dp)),
            contentAlignment = Alignment.Center,
        ) { Text("🚗", fontSize = 42.sp) }
        Spacer(Modifier.height(12.dp))
        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.ExtraBold)
        Text(stringResource(R.string.tagline), color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun saveSession(r: AuthResponse) {
    Prefs.token = r.token
    Prefs.user = r.user
    AppState.loggedIn = true
}

@Composable
fun LoginScreen(onDone: () -> Unit, onRegister: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var server by remember { mutableStateOf(Prefs.serverUrl) }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    Column(
        Modifier.fillMaxSize().systemBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Spacer(Modifier.height(24.dp))
        Logo()
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(server, { server = it }, label = { Text(stringResource(R.string.server_url)) }, placeholder = { Text(stringResource(R.string.server_hint)) },
            singleLine = true, modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
        OutlinedTextField(email, { email = it }, label = { Text(stringResource(R.string.email)) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
        OutlinedTextField(password, { password = it }, label = { Text(stringResource(R.string.password)) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Button(
            onClick = {
                busy = true; error = null
                Prefs.serverUrl = server
                scope.launch {
                    try {
                        saveSession(Api.service.login(mapOf("email" to email.trim(), "password" to password)))
                        onDone()
                    } catch (e: Exception) { error = Api.errorMessage(e, ctx.getString(R.string.error_network)) }
                    busy = false
                }
            },
            enabled = !busy && server.isNotBlank() && email.isNotBlank() && password.isNotBlank(),
            modifier = Modifier.fillMaxWidth().height(54.dp), shape = RoundedCornerShape(16.dp),
        ) { if (busy) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp) else Text(stringResource(R.string.login), fontSize = 17.sp) }
        TextButton(onClick = { Prefs.serverUrl = server; onRegister() }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.no_account)) }
    }
}

@Composable
fun RegisterScreen(onDone: () -> Unit, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var server by remember { mutableStateOf(Prefs.serverUrl) }
    var name by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    Column(
        Modifier.fillMaxSize().systemBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Logo()
        OutlinedTextField(server, { server = it }, label = { Text(stringResource(R.string.server_url)) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
        OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.name)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(email, { email = it }, label = { Text(stringResource(R.string.email)) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
        OutlinedTextField(phone, { phone = it }, label = { Text(stringResource(R.string.phone)) }, placeholder = { Text("+9639XXXXXXXX") }, singleLine = true,
            modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
            supportingText = { Text(stringResource(R.string.phone_help)) })
        OutlinedTextField(password, { password = it }, label = { Text(stringResource(R.string.password)) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Button(
            onClick = {
                busy = true; error = null
                Prefs.serverUrl = server
                scope.launch {
                    try {
                        val lang = if (Locale.getDefault().language == "en") "en" else "ar"
                        saveSession(Api.service.register(mapOf("name" to name.trim(), "email" to email.trim(), "password" to password,
                            "phone" to phone.trim().ifEmpty { null }, "lang" to lang)))
                        onDone()
                    } catch (e: Exception) { error = Api.errorMessage(e, ctx.getString(R.string.error_network)) }
                    busy = false
                }
            },
            enabled = !busy && server.isNotBlank() && name.isNotBlank() && email.isNotBlank() && password.length >= 8,
            modifier = Modifier.fillMaxWidth().height(54.dp), shape = RoundedCornerShape(16.dp),
        ) { if (busy) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp) else Text(stringResource(R.string.register), fontSize = 17.sp) }
        TextButton(onClick = onBack, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.have_account)) }
    }
}
