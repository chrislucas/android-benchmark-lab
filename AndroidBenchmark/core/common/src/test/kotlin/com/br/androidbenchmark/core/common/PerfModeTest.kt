package com.br.androidbenchmark.core.common

import org.junit.Assert.assertEquals
import org.junit.Test

/** Teste "fumaça" do esqueleto: prova que a infraestrutura de testes unitários funciona. */
class PerfModeTest {

  @Test
  fun `parse le o extra da Intent sem diferenciar maiusculas`() {
    assertEquals(PerfMode.OPTIMIZED, PerfMode.parse("optimized"))
    assertEquals(PerfMode.JANKY, PerfMode.parse("JANKY"))
  }

  @Test
  fun `valor desconhecido ou ausente cai em JANKY`() {
    assertEquals(PerfMode.JANKY, PerfMode.parse(null))
    assertEquals(PerfMode.JANKY, PerfMode.parse("turbo"))
  }

  @Test
  fun `toggled alterna os dois modos`() {
    assertEquals(PerfMode.OPTIMIZED, PerfMode.JANKY.toggled())
    assertEquals(PerfMode.JANKY, PerfMode.OPTIMIZED.toggled())
  }
}
