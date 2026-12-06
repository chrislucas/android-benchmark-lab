package com.br.androidbenchmark.feature.home.presentation.state

import androidx.compose.runtime.Immutable

/**
 * Um item do catálogo de labs. A Home não conhece as outras features (nem as chaves de navegação):
 * recebe `id` e devolve o `id` clicado. Quem traduz id → destino é o :app.
 */
@Immutable
data class LabItem(
  val id: String,
  val title: String,
  val problem: String,
  val tools: String,
)
