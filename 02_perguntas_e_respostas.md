# Performance Android: perguntas e respostas (sênior → staff)

> Pré-requisito: `01_teoria.md`. Cada pergunta tem a **resposta de nível sênior**, o que transforma ela numa **resposta staff** (escopo de organização, prevenção, trade-off de negócio) e o **💡 follow-up** mais provável. Sempre que possível, ancore a resposta num número que **você** mediu neste projeto (emulador: comparação relativa).

## Índice

| # | Pergunta |
|---|---|
| Q1 | Como investigar "o app está lento"? |
| Q2 | Micro × Macrobenchmark |
| Q3 | Por que não medir em debug/emulador; profileable |
| Q4 | Como garantir que o benchmark mede o que você acha |
| Q5 | Boxing e GC |
| Q6 | O(N) sempre ganha? (Welford) |
| Q7 | Otimização "esperta" de parser |
| Q8 | Inserts sem transação |
| Q9 | Escolher e validar índice |
| Q10 | N+1 no Room: quando importa |
| Q11 | Medir e reduzir cold start; TTID × TTFD |
| Q12 | Baseline Profiles |
| Q13 | Fases do Compose e leitura adiada |
| Q14 | Estabilidade, skipping, strong skipping |
| Q15 | `derivedStateOf` |
| Q16 | `key` e `contentType` |
| Q17 | Ler `FrameTimingMetric` e Perfetto |
| Q18 | Encontrar e corrigir memory leak (`WeakReference`?) |
| Q19 | Leak × churn |
| Q20 | WorkManager, duplicatas, wakelocks |
| Q21 | Requisições duplicadas, single-flight |
| Q22 | (Staff) Impedir regressões numa org grande |
| Q23 | (Staff) Monitorar em produção |
| Q24 | (Staff) Priorizar o que otimizar |
| Q25 | (Staff) DI, modularização e custo de startup |

---

## Q1 — Como investigar "o app está lento"?

**Sênior:** "lento" não é um problema, é um sintoma. Primeiro **qualifico**: qual tela/jornada, que tipo de lentidão (startup, scroll travando, toque sem resposta, ANR), em que aparelhos, desde qual versão. Depois **reproduzo** em build release/`profileable`, num aparelho parecido com o do usuário, e capturo um **System Trace (Perfetto)**. No trace olho a main thread: fatias longas em `Choreographer#doFrame`, `Recomposer:recompose`, `measure/layout`, I/O (estado **D**), lock contention, GC. Com a hipótese em mãos, escrevo o **benchmark** que reproduz o problema, corrijo **uma coisa** e comparo os números.

**Staff:** começo pelos **dados de campo** antes do trace: Android vitals e telemetria segmentados por aparelho/versão mostram se o problema é geral ou de um segmento, e se surgiu numa release (regressão: bisect de versões/feature flags) ou sempre existiu (dívida). Isso decide prioridade e dono. Termino com **proteção**: teste/benchmark no CI e um orçamento para a jornada.

**💡 Follow-up:** *"E se você não consegue reproduzir?"* Instrumento o campo: `trace` customizados + JankStats com estado da UI, `ApplicationExitInfo` para ANRs, amostragem de traces em usuários beta. Sem reprodução, não otimizo no escuro.

---

## Q2 — Micro × Macrobenchmark

**Sênior:**

| | Microbenchmark | Macrobenchmark |
|---|---|---|
| Mede | Função isolada, no processo de teste | App inteiro, de fora (processo separado + UiAutomator) |
| Granularidade | ns/µs, alocações | ms: startup, frames, seções de trace |
| JIT | Warmup até estabilizar (regime quente) | Controlado por `CompilationMode` |
| Uso | Algoritmo, parser, query, mapeamento | Startup, scroll, animação, navegação |
| Exemplo aqui | Welford 11,8 µs × ingênuo 20,1 ms | Cold start Janky × Optimized; frames do dashboard |

Os dois se complementam: o micro diz **qual implementação** é melhor; o macro diz se isso **aparece para o usuário**. Um parser 44× mais rápido não muda nada se ele roda uma vez em background.

**Staff:** micro é barato e estável o suficiente para rodar com frequência; macro exige aparelho dedicado e é ruidoso, então roda nightly com comparação estatística. Defino quais jornadas merecem macro (as do orçamento de performance) para não transformar o CI num gargalo.

**💡 Follow-up:** *"Dá para fazer microbenchmark de um composable?"* Dá medir composição inicial, mas `measureRepeated` em volta de `setContent` **não exercita recomposição** (erro do PDF). Para recomposição: teste de UI contando recomposições ou macro com `TraceSectionMetric`.

---

## Q3 — Por que não medir em debug/emulador; profileable

**Sênior:** build **debug** é `debuggable`: o ART desliga otimizações e mantém hooks de depuração, o Compose liga live literals e checagens, e não há R8. O custo relativo entre duas implementações em debug não prevê release; o microbenchmark inclusive **falha** se o APK é debuggable. **Emulador** roda numa CPU host com governor, I/O e GPU diferentes do aparelho; serve para comparar A × B na mesma máquina, não para afirmar "o startup leva 400 ms". O meio-termo é **`profileable`**: build release que permite System Trace/CPU Profiler pelo shell, com overhead mínimo. O `benchmarkRelease` do plugin de Baseline Profile já vem `profileable`.

**Staff:** "Tenho um aparelho de referência de entrada no laboratório e no CI, com clocks travados quando possível. Número de emulador nunca entra em relatório para produto, e todo resultado sai com o aparelho no nome." O PDF sugeria `isProfileable` no debug: dá trace, mas de um app que não é o que o usuário roda.

**💡 Follow-up:** *"`profileable` em produção é risco?"* `profileable shell` permite profiling via adb, sem acesso de depuração ao processo. Muitos apps só o habilitam em builds internos/benchmark.

---

## Q4 — Como garantir que o benchmark mede o que você acha

**Sênior:** checklist:
1. Resultado consumido (`BlackHole.consume`): senão o JIT elimina o trabalho.
2. Preparação fora do loop ou em `runWithMeasurementDisabled` (ex.: limpar a tabela antes de cada insert de 500).
3. Entrada determinística (`Random(42)`), realista em tamanho e distribuição.
4. **Uma variável por vez.** O PDF comparava N+1 sem índice com `@Relation` com índice.
5. Validar **correção** junto: o "parser rápido" do PDF devolvia lixo. Um teste de equivalência entre implementações roda antes do benchmark.
6. Olhar **alocações**, não só tempo.
7. No macro, conferir no trace que a ação aconteceu (a lista rolou? a seção apareceu?) e que `setupBlock` contém a navegação.

**Staff:** benchmark também tem bug. Peço o trace de uma iteração no code review do benchmark, e comparo o resultado com uma estimativa de ordem de grandeza ("500 commits a ~0,3 ms de fsync ≈ 150 ms; medimos 180: plausível").

**💡 Follow-up:** *"O resultado tem variância alta. E agora?"* Verifico térmica, bateria, processos em background, `lockClocks`; aumento iterações; e reporto mediana e dispersão, não só o mínimo.

---

## Q5 — Boxing e GC

**Sênior:** `List<Double>` guarda referências para objetos `java.lang.Double` no heap; cada valor custa header + valor + ponteiro, perde localidade de cache e gera trabalho para o GC. `DoubleArray` é um bloco contíguo de primitivos. Na volatilidade ingênua, `subList().map{}.sum()` por janela gerou ~994 mil alocações por chamada (5.000 preços, janela 200); a versão com `DoubleArray` gera **1** (o array de saída). O GC do ART é concorrente, mas alocação em rajada causa *allocation stalls* e disputa CPU com a UI: em aparelho de entrada vira jank.

**Staff:** não saio trocando toda `List` por array: otimizo **caminhos quentes medidos** (loop por frame, por item, por tick de mercado). Em código frio, legibilidade ganha. O `allocationCount` no micro é o melhor sinal para revisar PRs em código quente.

**💡 Follow-up:** *"`inline`/`value class` resolvem boxing?"* `value class` evita alocação quando usada como tipo concreto, mas é boxed em genéricos e nullable. Em coleções, o que resolve é array primitivo.

---

## Q6 — O(N) sempre ganha? (Welford)

**Sênior:** não necessariamente: complexidade não fala de **correção numérica** nem de constantes. A otimização do PDF levou a volatilidade para O(N) com "soma de quadrados": `Var = E[x²] − E[x]²`. Com preços na casa de 130.000 e variações de centavos, os dois termos são enormes e quase iguais; a subtração perde quase todos os dígitos (cancelamento catastrófico) e pode dar variância **negativa**, que o `coerceAtLeast(0.0)` escondia. No teste de estabilidade deste projeto, o erro relativo passou de 200%. O **Welford deslizante** mantém média e M2 = Σ(x − média)² e atualiza em O(1) por passo:

```kotlin
val oldMean = mean
mean += (entering - leaving) / window
m2 += (entering - leaving) * (entering - mean + leaving - oldMean)
```

Erro < 1e-6, custo ~7% maior (11,8 µs × 11,0 µs).

**Staff:** "Rápido e errado é um incidente esperando acontecer: um alerta de volatilidade errado num app financeiro é risco regulatório e de confiança. Exijo teste de propriedade/estabilidade com dados adversariais em código numérico, e o benchmark só é aceito junto com o teste de equivalência."

**💡 Follow-up:** *"E se a janela for enorme e o erro acumular?"* Recalcular do zero a cada K passos (re-ancoragem) ou usar soma compensada (Kahan); medir o desvio no teste.

---

## Q7 — Otimização "esperta" de parser

**Sênior:** o parser original usava `Regex` por linha: 8,57 ms / 68 mil alocações para 1.000 linhas. O PDF propôs ler posições fixas da string, sem validar dígitos: 0,115 ms, mas `VOL:1a0` vira **590** em silêncio e qualquer mudança de ordem dos campos quebra. Medindo os passos separadamente: só trocar Regex por `split` + validação já dá 0,53 ms (**16×**, a maior parte do ganho). Um **single pass** com `indexOf`, `regionMatches` e parsing de inteiro validado (com detecção de overflow) chega a 0,195 ms: 44× sobre o original, ~70% mais lento que o inseguro, **e correto**.

**Staff:** "Decomponho o ganho para saber o que realmente pagou a conta. Aqui 16× vieram de tirar o Regex; a parte 'esperta' trouxe 2,7× a mais e todo o risco. Se o formato vem da rede, a validação é contrato; lixo silencioso num feed de preços é pior que exceção. Se precisar de mais, mudo o **formato** (binário/protobuf) em vez de parsear texto de forma insegura."

**💡 Follow-up:** *"Como você testaria?"* Equivalência entre implementações em entradas válidas, campos reordenados, entradas malformadas que devem lançar `MalformedTickException`, overflow de `Long`.

---

## Q8 — Inserts sem transação

**Sênior:** fora de uma transação explícita, cada `INSERT` é uma transação implícita com seu próprio commit (journal/WAL + `fsync`). 500 inserts = 500 commits. Medido: **180 ms × 0,89 ms** (~200×) numa única transação (`@Insert` de lista ou `withTransaction`/`runInTransaction`). Bônus: atomicidade; ou entram os 500, ou nenhum.

**Staff:** procuro o padrão em sincronizações: "loop chamando o DAO" num sync de 10 mil itens vira minutos e drena bateria. Defino o padrão da equipe (DAO com métodos em lote; sync em transações de tamanho limitado, ex. 500–1.000 linhas, para não segurar o lock de escrita por muito tempo e bloquear leitores em modo não-WAL).

**💡 Follow-up:** *"`REPLACE` ou `@Upsert`?"* `@Upsert`. `REPLACE` é DELETE + INSERT: dispara `ON DELETE CASCADE` e apaga os filhos.

---

## Q9 — Escolher e validar índice

**Sênior:** olho as queries quentes e o `EXPLAIN QUERY PLAN`. Para `WHERE assetSymbol = ? AND timestamp > ? ORDER BY timestamp DESC`, o índice composto `(assetSymbol, timestamp)`: colunas de **igualdade primeiro**, depois intervalo/ordenação (regra do prefixo à esquerda). O plano passa de `SCAN` para `SEARCH trades USING INDEX ... (assetSymbol=? AND timestamp>?)` e o `ORDER BY` sai de graça. Medido com 10 mil linhas: 298 µs → 26 µs. Não é um índice **covering**: com `SELECT *` o SQLite ainda busca a linha na tabela.

**Staff:** índice tem custo (escrita mais lenta, espaço). Valido com as escritas também. E transformo o plano em **teste de regressão** que roda no CI: o PR que remover o índice ou reescrever a query falha. Cuidado: o texto do `EXPLAIN` muda com a versão do SQLite (`SCAN TABLE x` em API ≤ 33, `SCAN x` depois); asserto por partes.

**💡 Follow-up:** *"Por que não indexar tudo?"* Cada índice é atualizado em todo insert/update; num app que sincroniza muito, índices inúteis custam bateria e tempo de sync.

---

## Q10 — N+1 no Room: quando importa

**Sênior:** N+1 é 1 query para a lista + 1 por item. Em **rede** é desastroso (N idas de dezenas de ms). Em **SQLite local com índice**, cada query custa microssegundos: aqui N+1 (4,97 ms) **empatou** com `@Relation` (5,06 ms), que também faz consultas extras e monta os objetos. O PDF mostrava `@Relation` muito melhor porque comparava tabelas com e sem índice. O ganho real (1,44 ms, ~3,5×, 248 alocações em vez de ~25 mil) veio de **mudar a pergunta**: a tela precisava de soma e contagem por ativo, então `JOIN` + `GROUP BY` no SQL.

**Staff:** "Pergunto o que a tela precisa antes de discutir a técnica de carregamento. Carregar 10 mil trades para mostrar 50 totais é o erro, não o N+1." E padronizo projeções/DTOs de leitura por tela em vez de reusar entidades completas.

**💡 Follow-up:** *"`@Relation` precisa de `@Transaction`?"* Sim, para leitura consistente entre as queries que ele dispara.

---

## Q11 — Medir e reduzir cold start; TTID × TTFD

**Sênior:** meço com Macrobenchmark `StartupTimingMetric`, `StartupMode.COLD`, ≥ 10 iterações, `CompilationMode.DEFAULT` (o que o usuário recebe), e abro o trace: `bindApplication`, ContentProviders, `Application.onCreate`, `activityStart`, primeiro `doFrame`. **TTID** é o primeiro frame (o sistema mede); **TTFD** é conteúdo útil, reportado pelo app com `ReportDrawnWhen { state is Content }`. Reduzo: **não fazer** (o "warmup" do parser foi apagado), **lazy** (banco), **adiar** (prefs em IO, uma transação), **inicialização sob demanda** (WorkManager via `Configuration.Provider`, removendo o initializer no manifest), e **Baseline Profile**. StrictMode em debug aponta disco na main.

**Staff:** cold start é onde todo time quer "só uma inicialização". Crio **governança**: lista de quem roda no `onCreate`, revisão obrigatória para adicionar, orçamento de P90 por aparelho de entrada, e o benchmark no CI. TTFD só se o app tem carga assíncrona real: no PDF os dados eram síncronos, TTFD = TTID.

**💡 Follow-up:** *"Por que a flag `isOptimizedMode` no Application do PDF não funcionava?"* Não há como alterá-la antes do `onCreate`, e o Macrobenchmark mata o processo a cada iteração. Variante tem que vir de fora do processo: build flag (aqui `-PjankyStartup=true`) ou argumento do Intent para telas.

---

## Q12 — Baseline Profiles

**Sênior:** sem perfil, o código roda interpretado/JIT até o ART compilar; o primeiro uso após instalar/atualizar é o mais lento. O Baseline Profile é uma lista de classes/métodos (gerada por um teste que percorre startup e jornadas críticas) empacotada no app; na instalação o ART compila AOT esse código. O **startup profile** alimenta o R8 para organizar o dex (classes de startup juntas). Gero com `:app:generateBaselineProfile` (plugin `androidx.baselineprofile`) e **valido** comparando `CompilationMode.None` × `Partial(Require)` no `StartupBenchmark`. `profileinstaller` cobre instalações fora do Play.

**Staff:** "O perfil envelhece: regeneramos a cada release no pipeline e falhamos o build se o benchmark com perfil não superar o sem perfil. Cloud Profiles do Play ajudam semanas depois; o Baseline Profile cobre o dia zero de cada release, que é quando a base inteira atualiza."

**💡 Follow-up:** *"Por que não `CompilationMode.Full` em produção?"* Compilar tudo aumenta tempo de instalação/atualização e armazenamento; o perfil compila só o que importa.

---

## Q13 — Fases do Compose e leitura adiada

**Sênior:** composição → layout → desenho. Uma leitura de `State` invalida a fase em que ocorreu. Ler um valor animado no corpo do composable (`Modifier.offset(y = bounce.value.dp)`) recompõe o escopo **todo frame**; passar uma lambda e ler no layout (`Modifier.offset { IntOffset(0, bounce().dp.roundToPx()) }`) ou no desenho (`graphicsLayer { translationY = ... }`, `drawBehind`) pula a composição. No teste deste projeto, em 60 frames: **≥ 55 recomposições** na versão janky, **≤ 2** na otimizada. Para desenho animado, `drawWithCache` com `Path` reaproveitado e leitura dentro do `onDrawBehind`.

**Staff:** transformo isso em teste: `RecompositionCountTest` com relógio manual (`mainClock.autoAdvance = false`) conta recomposições via `Recomposer.runningRecomposers`; quebra no PR que reintroduzir a leitura na composição. E incluo "valor animado lido na composição" no checklist de review de UI.

**💡 Follow-up:** *"`offset {}` ou `graphicsLayer {}`?"* `graphicsLayer` é mais barato (só desenho), mas não muda o layout/área de toque. Se o elemento precisa ser clicável na posição nova, `offset {}`.

---

## Q14 — Estabilidade, skipping, strong skipping

**Sênior:** um composable é pulado se os parâmetros não mudaram. Tipos **estáveis** são comparados com `equals`. Com **strong skipping** (padrão desde Kotlin 2.0.20), tipos **instáveis** também permitem skip, comparados por **identidade** (`===`), e lambdas são memorizadas automaticamente. Logo, o clássico "`List` é instável" do relatório do compilador (que o PDF mandava corrigir) deixou de ser o problema central. O problema é **criar instâncias novas com o mesmo conteúdo a cada emissão**: o skip falha por identidade. A solução aqui: modelo de UI `@Immutable` mapeado no ViewModel, cache por identidade (ticker que não mudou mantém a mesma instância de `TickerUi`) e `ImmutableList`.

**Staff:** "Os compiler reports continuam úteis para auditoria, mas o review que eu peço é sobre **fluxo de dados**: o ViewModel emite instâncias novas para o que não mudou? O mapeamento está na composição?" E evito `@Stable`/`@Immutable` mentirosos: anotar algo mutável quebra a atualização da UI silenciosamente.

**💡 Follow-up:** *"Quando ainda vale `ImmutableList`?"* Quando a lista é recriada com o mesmo conteúdo (comparação por `equals` como tipo estável) e para documentar o contrato de imutabilidade.

---

## Q15 — `derivedStateOf`

**Sênior:** `derivedStateOf` cria um `State` que só notifica quando o **resultado** muda. Vale quando a entrada muda muito e a saída pouco: `listState.firstVisibleItemIndex > 2` (Boolean) para mostrar o botão "topo"; sem ele, o composable recompõe a cada item rolado. **Não** vale para saída contínua (alpha proporcional ao scroll): a saída muda tão rápido quanto a entrada e você só adicionou custo. Para contínuo, leitura adiada em `graphicsLayer`. E sempre `remember { derivedStateOf { } }`, com as chaves certas se capturar parâmetros.

**Staff:** a regra que passo ao time é uma tabela de decisão (discreto → `derivedStateOf`; contínuo → lambda na fase tardia; derivado de dados → ViewModel).

**💡 Follow-up:** *"`derivedStateOf` × `remember(key)`?"* `remember(key)` recalcula quando a chave muda (pode ser todo frame); `derivedStateOf` lê `State`s e filtra notificações pelo resultado.

---

## Q16 — `key` e `contentType`

**Sênior:** sem `key`, a identidade do item na `LazyColumn` é a **posição**: inserir no topo faz cada slot receber o item de baixo; estado lembrado (expansão, animação) vai para o item errado e tudo recompõe. `key = { it.id }` dá identidade estável, preserva estado, permite animações de item e evita recomposição de quem só mudou de posição. `contentType` agrupa itens por tipo para reuso de composições entre itens diferentes do mesmo tipo (útil em listas heterogêneas). Cuidado com `remember(item.id) { calcula(item) }` (PDF): se o preço muda e o id não, o valor fica velho; o cálculo nem deveria estar na composição.

**Staff:** `key` precisa ser única e estável vinda do domínio (id do servidor), nunca índice nem `hashCode` de objeto mutável; key duplicada crasha a lista.

**💡 Follow-up:** *"E a posição de scroll ao inserir no topo?"* Com `key`, a `LazyColumn` mantém o item visível ancorado pela key.

---

## Q17 — Ler `FrameTimingMetric` e Perfetto

**Sênior:** `FrameTimingMetric` dá `frameDurationCpuMs` (CPU da UI + RenderThread) e `frameOverrunMs` (quanto passou do prazo; negativo é folga). Leio percentis: P50 mostra o típico; jank está em **P90/P95/P99**. Se o overrun do P90 é positivo, há frames perdidos com frequência. No Perfetto, pego um frame longo e desço: `Choreographer#doFrame` → `Recomposer:recompose` (e os nomes dos composables, com `runtime-tracing`) → `measure`/`layout` → `draw`; na RenderThread, `DrawFrame`. Estado da thread: Running (CPU), Runnable (esperando CPU), Sleeping (lock/espera), **D** (I/O). `TraceSectionMetric` com `Mode.Count` conta ocorrências de uma seção; `Mode.Sum` soma as **durações** (o PDF confundia).

**Staff:** "Defino a métrica de sucesso antes: 'P90 de frameOverrun negativo no aparelho de entrada durante fling no dashboard'. E uso Perfetto SQL para extrair métricas de muitos traces em vez de inspecionar um a um."

**💡 Follow-up:** *"CPU do frame baixa, mas há jank. Onde olhar?"* GPU/RenderThread (overdraw, camadas, texturas), `Runnable` longo (CPU disputada por outro processo/thread), GC, ou frames atrasados por bloqueio de binder.

---

## Q18 — Encontrar e corrigir memory leak (`WeakReference`?)

**Sênior:** **Encontrar:** LeakCanary em debug acusa objetos destruídos (Activity, Fragment, ViewModel, View) ainda retidos e mostra o caminho da GC root até eles; no lab, o leak trace aponta `LiveQuoteFeed.listeners` → lambda → `Context` da Activity. Em CI, `LeakAssertions.assertNoLeaks()` num teste instrumentado. **Corrigir:** pelo **ciclo de vida**, não pela referência: `callbackFlow` com `awaitClose { removeListener(l) }` e coleta com `WhileSubscribed(5_000)`; `DisposableEffect` com `onDispose` se o registro estiver na UI. **`WeakReference`** é curativo: o GC até coleta a Activity, mas o listener continua registrado, recebendo eventos e trabalhando para uma tela que não existe, e o objeto pode sumir no meio do uso.

**Staff:** prevenção por arquitetura: APIs de fonte de dados expõem `Flow` (o ciclo de vida vem de graça) em vez de `addListener`; regra de lint/review contra `Context` em singletons; teste de leak nas jornadas principais. E priorizo leaks pelo tamanho retido e frequência em campo (relatórios de OOM), não pela contagem.

**💡 Follow-up:** *"O LeakCanary vai em produção?"* Não; ele faz heap dump (pausa e disco). Em produção, use sinais de OOM/memória e, se preciso, heap dumps amostrados em beta.

---

## Q19 — Leak × churn

**Sênior:** **churn**: aloca muito e libera tudo; o gráfico do Memory Profiler é um **dente de serra** e o piso após o GC volta ao mesmo nível. Custa CPU e pausas (jank), mas não vaza. **Leak**: o **piso** sobe a cada ciclo (abrir/fechar a tela N vezes) e não volta, até OOM. O PDF chamava dente de serra de leak e ainda misturava o leak com um `memoryBlob` crescente, o que impedia atribuir o efeito. Para provar leak: forçar GC, heap dump, procurar instâncias que não deveriam existir (ex.: 5 `MainActivity`). Para churn: contagem de alocações por classe durante a interação (e `allocationCount` no micro).

**Staff:** os dois têm métricas diferentes em produção: leak aparece como OOM/LMK e degradação com tempo de sessão; churn aparece como jank. Correções e donos também são diferentes.

**💡 Follow-up:** *"O heap cresce depois de uma tela pesada e não volta. É leak?"* Pode ser cache legítimo (imagens, LruCache). Verifico se tem limite e se responde a `onTrimMemory`.

---

## Q20 — WorkManager, duplicatas, wakelocks

**Sênior:** erros do lab ingênuo: `enqueue` a cada abertura da tela (o contador de agendados sobe sem parar), wakelock de 10 minutos **dentro** do Worker e 5 buscas em loop. Correto: `enqueueUniquePeriodicWork(nome, ExistingPeriodicWorkPolicy.UPDATE, request)` (chamar 10 vezes deixa 1), constraints (rede conectada, bateria não baixa), backoff exponencial, `Result.retry()` em erro transitório, **uma** busca por execução, relançar `CancellationException`. O WorkManager já segura wakelock enquanto o Worker roda; período mínimo de 15 minutos; o sistema escolhe o momento (Doze, App Standby buckets). Inicialização sob demanda com `Configuration.Provider` e `WorkerFactory` para DI manual.

**Staff:** "`setRequiresCharging` é decisão de **produto**, não otimização: cotação atrasada até carregar o celular é aceitável?" E se o requisito é tempo real, a resposta é push (FCM) ou conexão enquanto a tela está visível, não polling em background. Monitoro wakelocks/wakeups no Android vitals.

**💡 Follow-up:** *"Como você vê o que está agendado?"* Background Task Inspector no Studio; `getWorkInfosByTagFlow`; `adb shell dumpsys jobscheduler`.

---

## Q21 — Requisições duplicadas, single-flight

**Sênior:** 10 cards pedem a cotação de PETR4 ao mesmo tempo → 10 requisições idênticas (*stampede*). **Single-flight**: um mapa de requisições em voo por chave, protegido por `Mutex`; o primeiro cria `scope.async { api.fetch() }`, os demais recebem o mesmo `Deferred` e fazem `await()`; ao terminar, grava no cache com **TTL** e remove do mapa no `finally`. Detalhes que o PDF errava: o `async` roda num escopo de **aplicação com `SupervisorJob`** (com `Job` comum, uma falha cancela o escopo e todas as próximas buscas; e cancelar um chamador não pode cancelar a busca dos outros); TTL com **relógio monotônico do aparelho** injetado (`SystemClock.elapsedRealtime`), nunca horário do servidor × `currentTimeMillis`; `traceAsync` com **cookie único**, não `hashCode` do símbolo. Testado com tempo virtual (`runTest`, `backgroundScope`): 10 chamadas concorrentes → `hitCount == 1`.

**Staff:** isso vira infraestrutura da camada de dados (um `SingleFlight<K, V>` reutilizável, com métricas de hit/miss/coalescência), e conversa com o backend: cache HTTP (`ETag`/`Cache-Control`) e endpoints em lote resolvem parte do problema na origem.

**💡 Follow-up:** *"E se a requisição compartilhada falhar?"* Todos os que esperam recebem a exceção; o `finally` limpa o mapa e a próxima chamada tenta de novo. Não cacheio falha (ou cacheio por pouco tempo, com backoff).

---

## Q22 — (Staff) Impedir regressões numa org grande

**Resposta:** camadas, do mais barato ao mais caro:
1. **Testes determinísticos em todo PR** (sem aparelho estável): plano de query (`EXPLAIN`), contagem de recomposições, `assertNoLeaks`, unicidade de Worker, testes de correção/estabilidade numérica. Pegam a **causa**.
2. **Lint e convenções**: regras customizadas (I/O na main, `Context` em singleton, `allowMainThreadQueries` fora de teste), convention plugins garantindo `benchmarkRelease`/Baseline Profile em todo app.
3. **Benchmarks em aparelho dedicado**, nightly ou por PR em módulos críticos, com **comparação estatística contra o baseline** do branch principal (não contra número fixo); o alerta vai para o dono do código alterado.
4. **Orçamentos** por jornada (cold start P90, % frames janky, tamanho do APK), com dono e revisão trimestral.
5. **Rollout gradual** com feature flags e comparação de métricas de campo entre grupos.

O ponto staff é **ownership**: regressão sem dono não é corrigida. O pipeline aponta o PR e o time; o relatório de performance da release é público.

**💡 Follow-up:** *"Benchmark no CI é ruidoso, todo mundo ignora os alertas."* Meço o ruído (A/A), defino limiar acima dele, uso mediana de várias execuções e bisect automático antes de alertar.

---

## Q23 — (Staff) Monitorar em produção

**Resposta:** Android vitals como régua oficial (ANR 0,47%, crash 1,09%, startup, frames lentos/congelados, wakelocks) segmentado por aparelho/OS/versão; **JankStats** com `PerformanceMetricsState` para saber **em que tela/estado** o jank acontece; métricas próprias de startup (TTID/TTFD), de jornadas (tempo até a cotação aparecer) e `ApplicationExitInfo` para motivos de morte. Tudo **amostrado e agregado** no aparelho (percentis), nunca um evento por frame. Dashboards por release, alertas em regressão relativa, e correlação com experimentos.

**💡 Follow-up:** *"Os números de campo pioraram mas o laboratório não mostra nada."* Mudou a população (aparelhos novos na base, país novo), mudou o backend (payload maior), ou o problema depende de estado (cache cheio, sessão longa). Segmento antes de suspeitar do código.

---

## Q24 — (Staff) Priorizar o que otimizar

**Resposta:** impacto = **quantos usuários** × **quanto sofrem** × **quanto isso pesa para o negócio**, dividido por custo e risco. Na prática:
- Primeiro o que ameaça a distribuição (perto dos limiares do Android vitals).
- Depois jornadas de receita/retenção (startup, tela principal, checkout/ordem), olhando a **cauda** em aparelhos de entrada.
- Prefiro correções que viram **plataforma** (Baseline Profile, single-flight na camada de dados, teste de recomposição) a micro-otimizações pontuais.
- Desconfio de ganhos de microbenchmark que não aparecem no macro/campo: o parser 44× mais rápido não muda nada se roda uma vez em background.

**💡 Follow-up:** *"O PM quer feature, não performance."* Traduzo em métrica de produto: "P90 de startup em aparelhos de entrada é 2× o resto; esse segmento converte X% menos". Sem esse número, o pedido é opinião.

---

## Q25 — (Staff) DI, modularização e custo de startup

**Resposta:**

| | DI manual (este projeto, v1) | Koin | Hilt/Dagger |
|---|---|---|---|
| Resolução | Código seu (`AppContainer`, `by lazy`) | Runtime (service locator com DSL) | Compile time (código gerado) |
| Custo no startup | Só o que você criar | Montar módulos + resolução em runtime | Grafo gerado, barato em runtime; custo no build (kapt/KSP) |
| Erro de grafo | Compilação | Runtime (mitigado com `verify()` em teste) | Compilação |
| Escala | Fica verboso com muitos módulos | Simples, cuidado com custo de resolução em caminhos quentes | Melhor para apps/orgs grandes |

Em qualquer opção, o que mata startup não é a biblioteca: é **criar dependências pesadas cedo** (banco, SDKs, clientes HTTP). Use `lazy`/`Provider`, inicialize no primeiro uso, e meça. **App Startup** consolida inicializadores de bibliotecas num único ContentProvider com dependências explícitas e permite tirar inicializações automáticas (como fizemos com o WorkManager). Modularização por feature (`data/domain/presentation`) melhora build incremental e ownership; em runtime o custo é praticamente nulo (tudo vira um APK), mas módulos de feature **dinâmicos** têm custo de instalação/carregamento.

**💡 Follow-up:** *"Por que este projeto começou sem DI?"* Para deixar explícito **quem cria o quê e quando** (o `AppContainer` mostra o custo de cada dependência no startup). Migrar para Koin + App Startup é atividade bônus do guia, medindo o startup antes e depois.

---

## Simulado de 45 minutos

Roteiro para contar este projeto numa entrevista ("me fale de um problema de performance que você resolveu"). Estrutura: **problema → medição → causa → correção → validação → proteção**. Fale números; diga que são de emulador e relativos.

| Min | Bloco | O que dizer |
|---|---|---|
| 0–3 | Contexto | "App de mercado financeiro com dashboard ao vivo (100 ativos, atualização por segundo), animações, portfólio local em Room e sync em background. Montei um laboratório com cada problema em versão janky e otimizada, lado a lado, para medir." |
| 3–10 | Dashboard (jank) | Sintoma: scroll travando. Medição: `FrameTimingMetric` em fling, P90 de overrun; trace com `Recomposer:recompose` dominando. Causas: cálculo e formatação na composição, instâncias novas por emissão, sem `key`, valores animados lidos na composição, `Path` por frame. Correção: mapeamento no ViewModel (`Default`), `TickerUi` `@Immutable` reaproveitado por identidade, `key`/`contentType`, `derivedStateOf` para discreto e `graphicsLayer` para contínuo, `drawWithCache`. Validação: frames antes/depois; animação de ≥ 55 para ≤ 2 recomposições em 60 frames, travado num teste. |
| 10–17 | Algoritmo | Volatilidade: ingênuo 20,1 ms / ~1 milhão de alocações → O(N) 11 µs. Mas a "otimização" por soma de quadrados errava mais de 200% com preços altos; Welford corrige por +7%. Parser: Regex 8,57 ms; tirar o Regex deu 16×; o atalho de layout fixo devolvia lixo; single pass validado, 44×. Mensagem: decompor o ganho e não trocar correção por microssegundos. |
| 17–24 | Banco | 500 inserts: 180 ms → 0,89 ms com uma transação. Índice composto: 298 µs → 26 µs; `EXPLAIN QUERY PLAN` como teste. N+1 × `@Relation` empatam com índice; o ganho de 3,5× veio de agregar no SQL. Mensagem: uma variável por vez. |
| 24–31 | Startup | Cold start com banco, "warmup" e 100 commits no `onCreate`. StrictMode + trace mostram. Correção: apagar, lazy, adiar, WorkManager sob demanda, Baseline Profile; validação `None` × `Partial(Require)`, 10 iterações. TTFD com `ReportDrawnWhen` porque os dados chegam assíncronos. |
| 31–37 | Memória e bateria | Leak de listener com `Context`: LeakCanary mostra a cadeia; correção por ciclo de vida (`callbackFlow`/`awaitClose`, `WhileSubscribed`), não `WeakReference`; `assertNoLeaks` no CI. Worker: trabalho único, constraints, sem wakelock próprio. Single-flight: 10 requisições → 1, `SupervisorJob`, relógio monotônico. |
| 37–42 | Staff | Como isso escala: testes de causa em todo PR, benchmarks com baseline estatístico em aparelho dedicado, orçamentos com dono, Baseline Profile regenerado por release, JankStats e Android vitals segmentados, rollout com flags. |
| 42–45 | Lições | "Medir antes de mexer; uma variável por vez; correção antes de velocidade; transformar cada correção em teste para não regredir; e desconfiar de número que eu não medi, inclusive do que vem de documentação ou de IA." |

**Perguntas que o entrevistador provavelmente fará no meio:** "por que não em emulador?" (Q3), "como sabe que o benchmark é válido?" (Q4), "strong skipping não resolve isso?" (Q14), "`WeakReference` não bastava?" (Q18), "como impede que volte?" (Q22).
