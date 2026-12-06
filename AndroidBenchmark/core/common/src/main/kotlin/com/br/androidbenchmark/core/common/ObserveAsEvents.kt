package com.br.androidbenchmark.core.common

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

/**
 * Coleta efeitos one-shot (Channel.receiveAsFlow) só com a tela em STARTED.
 * Main.immediate: o efeito é tratado no mesmo frame em que foi recebido, sem ir para o fim da fila.
 */
@Composable
fun <T> ObserveAsEvents(events: Flow<T>, key: Any? = null, onEvent: (T) -> Unit) {
  val lifecycleOwner = LocalLifecycleOwner.current
  LaunchedEffect(lifecycleOwner.lifecycle, events, key) {
    lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
      withContext(Dispatchers.Main.immediate) {
        events.collect(onEvent)
      }
    }
  }
}
