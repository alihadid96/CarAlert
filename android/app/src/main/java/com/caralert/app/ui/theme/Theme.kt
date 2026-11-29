package com.caralert.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val Brand = Color(0xFF2563EB)
val Brand2 = Color(0xFF7C3AED)
val Ok = Color(0xFF16A34A)
val Warn = Color(0xFFF59E0B)
val Danger = Color(0xFFDC2626)

private val Light = lightColorScheme(
    primary = Brand, onPrimary = Color.White, primaryContainer = Color(0xFFDBEAFE), onPrimaryContainer = Color(0xFF1E3A8A),
    secondary = Brand2, secondaryContainer = Color(0xFFEDE9FE), onSecondaryContainer = Color(0xFF4C1D95),
    background = Color(0xFFF1F5F9), surface = Color.White, surfaceVariant = Color(0xFFF1F5F9), onSurfaceVariant = Color(0xFF64748B),
    surfaceContainer = Color.White, surfaceContainerLow = Color.White, surfaceContainerHigh = Color(0xFFF8FAFC),
    error = Danger, outlineVariant = Color(0xFFE2E8F0),
)
private val Dark = darkColorScheme(
    primary = Color(0xFF60A5FA), onPrimary = Color(0xFF0B1120), primaryContainer = Color(0xFF1E3A8A), onPrimaryContainer = Color(0xFFDBEAFE),
    secondary = Color(0xFFA78BFA), secondaryContainer = Color(0xFF4C1D95), onSecondaryContainer = Color(0xFFEDE9FE),
    background = Color(0xFF0B1120), surface = Color(0xFF111827), surfaceVariant = Color(0xFF1F2937), onSurfaceVariant = Color(0xFF94A3B8),
    surfaceContainer = Color(0xFF111827), surfaceContainerLow = Color(0xFF111827), surfaceContainerHigh = Color(0xFF1F2937),
    error = Color(0xFFF87171), outlineVariant = Color(0xFF1F2937),
)

@Composable
fun CarAlertTheme(theme: String, content: @Composable () -> Unit) {
    val dark = when (theme) { "dark" -> true; "light" -> false; else -> isSystemInDarkTheme() }
    MaterialTheme(colorScheme = if (dark) Dark else Light, content = content)
}
