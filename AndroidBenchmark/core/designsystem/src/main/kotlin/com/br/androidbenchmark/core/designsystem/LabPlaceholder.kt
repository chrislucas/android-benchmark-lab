package com.br.androidbenchmark.core.designsystem

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Tela provisória de um lab que ainda não foi implementado. Some à medida que você segue o GUIA. */
@Composable
fun LabPlaceholder(title: String, guideStep: String, onBack: () -> Unit) {
  LabScaffold(title = title, mode = null, onToggleMode = {}, onBack = onBack) {
    Column(
      Modifier.fillMaxSize().padding(24.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
      horizontalAlignment = Alignment.CenterHorizontally,
    ) {
      Text("🚧 Ainda não implementado", style = MaterialTheme.typography.titleLarge)
      Text("Siga o GUIA.md, $guideStep.", style = MaterialTheme.typography.bodyLarge)
    }
  }
}
