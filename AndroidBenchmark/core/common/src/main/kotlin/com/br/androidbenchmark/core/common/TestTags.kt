package com.br.androidbenchmark.core.common

/**
 * testTags usados pelo UiAutomator no :benchmark:macro (via testTagsAsResourceId).
 * Ficam num só lugar porque são um CONTRATO entre o app e os testes de outro módulo.
 */
object TestTags {
  const val TICKER_LIST = "ticker_list"
  const val MODE_SWITCH = "mode_switch"
  const val ANIMATION_LAB = "animation_lab"
}
