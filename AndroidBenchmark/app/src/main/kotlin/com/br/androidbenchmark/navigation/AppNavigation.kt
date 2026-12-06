package com.br.androidbenchmark.navigation

import androidx.compose.runtime.Composable
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import com.br.androidbenchmark.core.common.PerfMode
import com.br.androidbenchmark.core.designsystem.LabPlaceholder
import com.br.androidbenchmark.di.AppContainer
import com.br.androidbenchmark.feature.home.presentation.screen.HomeScreen
import com.br.androidbenchmark.feature.home.presentation.state.LabItem
import kotlinx.collections.immutable.persistentListOf

private val labs = persistentListOf(
  LabItem(LabIds.DASHBOARD, "1. Dashboard ao vivo", "Jank em lista: recomposição, cálculo na UI, alocação no draw", "Layout Inspector, Compose reports, Macrobenchmark (FrameTimingMetric)"),
  LabItem(LabIds.ANIMATION, "2. Animações e fases", "Estado lido na fase errada (composição × layout × desenho)", "Recomposition counts, TraceSectionMetric, Perfetto"),
  LabItem(LabIds.PORTFOLIO, "3. Banco de dados", "Main thread, transações, índices, N+1", "Microbenchmark, EXPLAIN QUERY PLAN, Database Inspector"),
  LabItem(LabIds.LEAKS, "4. Vazamento de memória", "Listener em singleton segurando a Activity", "LeakCanary, Memory Profiler (heap dump)"),
  LabItem(LabIds.SYNC, "5. Bateria e rede", "WorkManager duplicado, WakeLock, requisições repetidas", "Background Task Inspector, dumpsys, Perfetto"),
)

@Composable
fun AppNavigation(container: AppContainer, initialKeys: List<NavKey>) {
  val backStack = rememberNavBackStack(*initialKeys.toTypedArray())
  val back: () -> Unit = { backStack.removeLastOrNull() }

  NavDisplay(
    backStack = backStack,
    onBack = back,
    entryDecorators = listOf(
      rememberSaveableStateHolderNavEntryDecorator(),
      rememberViewModelStoreNavEntryDecorator(), // ViewModel por entrada, limpo ao sair da pilha
    ),
    entryProvider = entryProvider {
      entry<HomeKey> {
        HomeScreen(labs = labs, onLabClick = { id -> LabIds.keyFor(id, PerfMode.JANKY)?.let(backStack::add) })
      }
      // Cada placeholder é trocado pela Route da feature no passo indicado.
      entry<DashboardKey> { LabPlaceholder("Dashboard", "passos 8 e 9", onBack = back) }
      entry<AnimationKey> { LabPlaceholder("Animações e fases", "passo 11", onBack = back) }
      entry<PortfolioKey> { LabPlaceholder("Banco de dados", "passo 7", onBack = back) }
      entry<LeakKey> { LabPlaceholder("Vazamento de memória", "passo 14", onBack = back) }
      entry<SyncKey> { LabPlaceholder("Bateria e rede", "passos 15 e 16", onBack = back) }
    },
  )
}
