package com.br.androidbenchmark.core.designsystem

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val LightColors = lightColorScheme(
  primary = Color(0xFF00658E),
  primaryContainer = Color(0xFFC7E7FF),
  secondary = Color(0xFF4F616E),
  tertiary = Color(0xFF8B5000),
  error = Color(0xFFBA1A1A),
)

private val DarkColors = darkColorScheme(
  primary = Color(0xFF84CFFF),
  primaryContainer = Color(0xFF004C6C),
  secondary = Color(0xFFB7C9D8),
  tertiary = Color(0xFFFFB870),
  error = Color(0xFFFFB4AB),
)

/** Cores fixas (sem dynamic color): screenshots e traces comparáveis entre aparelhos. */
@Composable
fun AppTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
  MaterialTheme(colorScheme = if (darkTheme) DarkColors else LightColors, content = content)
}

/** Cores semânticas do lab: vermelho = sabotado, verde = corrigido. */
object LabColors {
  val Janky = Color(0xFFD32F2F)
  val Optimized = Color(0xFF2E7D32)
}
