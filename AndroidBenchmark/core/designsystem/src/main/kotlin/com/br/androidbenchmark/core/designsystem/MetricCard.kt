package com.br.androidbenchmark.core.designsystem

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp

/** Cartão com título, descrição e linhas monoespaçadas (resultados de medição, logs). */
@Composable
fun MetricCard(
  title: String,
  lines: List<String>,
  modifier: Modifier = Modifier,
  description: String? = null,
  footer: @Composable () -> Unit = {},
) {
  Card(modifier.fillMaxWidth()) {
    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
      Text(title, style = MaterialTheme.typography.titleSmall)
      if (description != null) Text(description, style = MaterialTheme.typography.bodySmall)
      lines.forEach { Text(it, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) }
      footer()
    }
  }
}
