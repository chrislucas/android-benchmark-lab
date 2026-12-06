package com.br.androidbenchmark.core.designsystem

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.br.androidbenchmark.core.common.PerfMode
import com.br.androidbenchmark.core.common.TestTags

/** Interruptor "JANKY ⇄ OPTIMIZED" da top bar de cada lab. */
@Composable
fun PerfModeSwitch(mode: PerfMode, onToggle: () -> Unit, modifier: Modifier = Modifier) {
  val optimized = mode == PerfMode.OPTIMIZED
  Row(modifier.padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
    Text(
      text = if (optimized) "OPTIMIZED" else "JANKY",
      style = MaterialTheme.typography.labelMedium,
      color = if (optimized) LabColors.Optimized else LabColors.Janky,
      modifier = Modifier.padding(end = 8.dp),
    )
    Switch(
      checked = optimized,
      onCheckedChange = { onToggle() },
      modifier = Modifier.testTag(TestTags.MODE_SWITCH),
      colors = SwitchDefaults.colors(checkedTrackColor = LabColors.Optimized),
    )
  }
}
