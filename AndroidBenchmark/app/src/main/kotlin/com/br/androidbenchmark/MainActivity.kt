package com.br.androidbenchmark

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.navigation3.runtime.NavKey
import com.br.androidbenchmark.core.common.PerfMode
import com.br.androidbenchmark.core.designsystem.AppTheme
import com.br.androidbenchmark.navigation.AppNavigation
import com.br.androidbenchmark.navigation.HomeKey
import com.br.androidbenchmark.navigation.LabIds

// [START activity]
class MainActivity : ComponentActivity() {

  override fun onCreate(savedInstanceState: Bundle?) {
    enableEdgeToEdge()
    super.onCreate(savedInstanceState)
    val container = (application as JankyPulseApp).container
    val initialKeys = initialBackStack(intent)
    setContent {
      AppTheme {
        // Expõe os testTag como resource-id: o UiAutomator do Macrobenchmark encontra By.res("ticker_list").
        Box(Modifier.semantics { testTagsAsResourceId = true }) {
          AppNavigation(container, initialKeys)
        }
      }
    }
  }

  /** Macrobenchmark abre um lab direto: `--es lab dashboard --es mode optimized`. Sem extras: só a Home. */
  private fun initialBackStack(intent: Intent?): List<NavKey> {
    val lab = intent?.getStringExtra(EXTRA_LAB) ?: return listOf(HomeKey)
    val key = LabIds.keyFor(lab, PerfMode.parse(intent.getStringExtra(EXTRA_MODE))) ?: return listOf(HomeKey)
    return listOf(HomeKey, key)
  }

  companion object {
    const val EXTRA_LAB = "lab"
    const val EXTRA_MODE = "mode"
  }
}
// [END activity]
