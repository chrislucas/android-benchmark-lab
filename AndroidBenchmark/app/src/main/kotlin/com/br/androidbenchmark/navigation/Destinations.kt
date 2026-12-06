package com.br.androidbenchmark.navigation

import androidx.navigation3.runtime.NavKey
import com.br.androidbenchmark.core.common.PerfMode
import kotlinx.serialization.Serializable

/**
 * Chaves de navegação. Ficam no :app porque só ele conhece todas as features:
 * as features expõem Routes (@Composable) e não sabem que existe navegação.
 * @Serializable: o back stack sobrevive à morte de processo.
 */
@Serializable data object HomeKey : NavKey
@Serializable data class DashboardKey(val mode: PerfMode) : NavKey
@Serializable data class AnimationKey(val mode: PerfMode) : NavKey
@Serializable data class PortfolioKey(val mode: PerfMode) : NavKey
@Serializable data class LeakKey(val mode: PerfMode) : NavKey
@Serializable data class SyncKey(val mode: PerfMode) : NavKey

/** Ids dos labs: usados pela Home e pelos extras da Intent (Macrobenchmark abre um lab direto). */
object LabIds {
  const val DASHBOARD = "dashboard"
  const val ANIMATION = "animation"
  const val PORTFOLIO = "portfolio"
  const val LEAKS = "leaks"
  const val SYNC = "sync"

  fun keyFor(id: String, mode: PerfMode): NavKey? = when (id) {
    DASHBOARD -> DashboardKey(mode)
    ANIMATION -> AnimationKey(mode)
    PORTFOLIO -> PortfolioKey(mode)
    LEAKS -> LeakKey(mode)
    SYNC -> SyncKey(mode)
    else -> null
  }
}
