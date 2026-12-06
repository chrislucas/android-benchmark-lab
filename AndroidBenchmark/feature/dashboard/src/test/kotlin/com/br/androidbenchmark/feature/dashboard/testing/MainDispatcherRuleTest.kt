package com.br.androidbenchmark.feature.dashboard.testing

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Teste "fumaça" do esqueleto: prova que a regra troca o Dispatchers.Main (que não existe na JVM)
 * por um dispatcher de teste. O DashboardViewModelTest do passo 9 depende disso.
 */
class MainDispatcherRuleTest {

  @get:Rule
  val mainDispatcherRule = MainDispatcherRule()

  @Test
  fun `Dispatchers Main roda no dispatcher de teste`() = runTest {
    var ran = false
    launch(Dispatchers.Main) { ran = true } // Unconfined: executa na hora, sem precisar avançar o relógio
    assertTrue(ran)
  }
}
