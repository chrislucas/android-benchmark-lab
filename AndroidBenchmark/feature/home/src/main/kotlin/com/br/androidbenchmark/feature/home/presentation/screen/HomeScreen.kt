package com.br.androidbenchmark.feature.home.presentation.screen

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.br.androidbenchmark.core.designsystem.AppTheme
import com.br.androidbenchmark.feature.home.presentation.state.LabItem
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf

/**
 * A Home não tem ViewModel: lista fixa, clique navega. Criar VM aqui seria cerimônia.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(labs: ImmutableList<LabItem>, onLabClick: (String) -> Unit, modifier: Modifier = Modifier) {
  Scaffold(modifier, topBar = { TopAppBar(title = { Text("JankyPulse — Performance Lab") }) }) { padding ->
    LazyColumn(Modifier.padding(padding).fillMaxSize()) {
      items(labs, key = { it.id }) { lab ->
        ListItem(
          modifier = Modifier.clickable { onLabClick(lab.id) },
          headlineContent = { Text(lab.title) },
          supportingContent = {
            Text("${lab.problem}\n🔧 ${lab.tools}", style = MaterialTheme.typography.bodySmall)
          },
        )
        HorizontalDivider()
      }
    }
  }
}

@Preview(showBackground = true)
@Composable
private fun HomeScreenPreview() {
  AppTheme {
    HomeScreen(
      labs = persistentListOf(LabItem("dashboard", "1. Dashboard", "Jank em listas", "Layout Inspector, Macrobenchmark")),
      onLabClick = {},
    )
  }
}
