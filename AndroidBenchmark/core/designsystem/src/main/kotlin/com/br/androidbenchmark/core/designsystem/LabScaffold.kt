package com.br.androidbenchmark.core.designsystem

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import com.br.androidbenchmark.core.common.PerfMode

/**
 * Esqueleto comum a todos os labs: top bar com "Voltar", título e o seletor Janky/Optimized.
 * O conteúdo NÃO é envolvido em verticalScroll: vários labs usam LazyColumn (rolagem aninhada quebra).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LabScaffold(
  title: String,
  mode: PerfMode?,
  onToggleMode: () -> Unit,
  onBack: () -> Unit,
  modifier: Modifier = Modifier,
  snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
  content: @Composable () -> Unit,
) {
  Scaffold(
    modifier = modifier,
    topBar = {
      TopAppBar(
        title = { Text(title) },
        navigationIcon = { TextButton(onClick = onBack) { Text("Voltar") } },
        actions = { if (mode != null) PerfModeSwitch(mode = mode, onToggle = onToggleMode) },
      )
    },
    snackbarHost = { SnackbarHost(snackbarHostState) },
  ) { padding ->
    Box(Modifier.padding(padding).fillMaxSize()) { content() }
  }
}
