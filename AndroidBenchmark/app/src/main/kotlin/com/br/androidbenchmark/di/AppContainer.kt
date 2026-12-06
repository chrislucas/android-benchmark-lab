package com.br.androidbenchmark.di

import android.app.Application
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * Injeção de dependência MANUAL (sem biblioteca na v1). Regras:
 *  - `val ... by lazy` = singleton criado no PRIMEIRO uso (não no startup). É o `single {}` do Koin.
 *  - `fun new...()`    = fábrica, uma instância por chamada. É o `factory {}` do Koin.
 * Você vai acrescentar dependências aqui ao longo do GUIA (banco, repositórios, feed, WorkManager).
 */
class AppContainer(private val app: Application) {

  /** Vive o processo inteiro. SupervisorJob: a falha de um filho não cancela os outros. */
  val applicationScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
}
