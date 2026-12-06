package com.br.androidbenchmark.core.common

/**
 * Cada lab tem duas implementações vivas ao mesmo tempo: a sabotada e a corrigida.
 * Assim o Macrobenchmark compara as duas no MESMO APK, trocando só um extra da Intent.
 * (Em produção, o equivalente é um feature flag / experimento A/B de performance.)
 */
enum class PerfMode {
  JANKY,
  OPTIMIZED;

  fun toggled(): PerfMode = if (this == JANKY) OPTIMIZED else JANKY

  companion object {
    /** Lê o valor vindo de uma Intent (`"janky"` / `"optimized"`). Desconhecido → JANKY. */
    fun parse(value: String?): PerfMode =
      entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: JANKY
  }
}
