# JankyPulse: arquitetura

> **Para que este documento existe.** O [GUIA.md](../GUIA.md) diz *o que digitar*. Este documento diz
> *por que o projeto tem esse formato*: o propósito, os módulos e suas fronteiras, como os componentes
> conversam, em que thread cada coisa roda, e o que muda quando o app cresce. Leia antes do passo 1
> e volte aqui sempre que um passo falar de "fronteira" ou "dependência".

---

## 1. Propósito

O JankyPulse é um **laboratório de performance Android**. Ele imita um app de investimentos (cotações
ao vivo, gráficos, carteira, sincronização em background) porque esse tipo de app junta, numa tela
só, os problemas que times de apps com milhões de usuários enfrentam:

| Problema real | Onde ele aparece no laboratório | Como medimos |
|---|---|---|
| Cálculo pesado / alocação / boxing | `:core:engine` (volatilidade, parser) | Microbenchmark (`timeNs`, `allocationCount`) |
| Banco lento, main thread bloqueada | `:core:database` + lab "Banco de dados" | Microbenchmark, `EXPLAIN QUERY PLAN`, StrictMode |
| Jank em lista ao vivo | lab "Dashboard" | Macrobenchmark `FrameTimingMetric`, Layout Inspector |
| Estado lido na fase errada do Compose | lab "Animações" | Teste de contagem de recomposição, `TraceSectionMetric` |
| Cold start lento | `JankyPulseApp` + `JankyStartup` | `StartupTimingMetric` (TTID/TTFD), Perfetto |
| Código frio (JIT) na primeira execução | app inteiro | Baseline Profile + `CompilationMode` |
| Vazamento de memória | lab "Vazamento" | LeakCanary, `LeakAssertions`, heap dump |
| Bateria e rede desperdiçadas | lab "Bateria e rede" | Background Task Inspector, Perfetto, testes com tempo virtual |

A regra do projeto: **todo problema existe em duas versões, lado a lado**. A versão `JANKY` é o bug
(o que se vê em code review de verdade); a `OPTIMIZED` é a correção. Você alterna entre elas por um
switch na tela, e o benchmark alterna pela Intent. Assim a comparação muda **uma variável por vez**:
mesmo build, mesmo aparelho, mesmos dados.

O ciclo de estudo é sempre o mesmo: **medir → identificar → otimizar → validar**. Nenhuma correção
entra sem um número antes e outro depois.

---

## 2. Mapa dos módulos

```
AndroidBenchmark/                     (rootProject "AndroidBenchmark", app "JankyPulse")
├── app/                    com.android.application   ← junta tudo: Application, DI, navegação, startup
│
├── core/
│   ├── common/             android.library           PerfMode, ObserveAsEvents, TestTags
│   ├── designsystem/       android.library + Compose AppTheme, LabScaffold, PerfModeSwitch, MetricCard
│   ├── engine/             kotlin.jvm (sem Android!) MovingVolatility, TickParser
│   └── database/           android.library + Room    entidades, TradeDao, PulseDatabase, SeedData
│
├── feature/
│   ├── home/               catálogo de labs (só UI)
│   ├── dashboard/          lista ao vivo: data → domain → presentation
│   ├── animation/          fases do Compose
│   ├── portfolio/          lab de banco (usa :core:database)
│   └── telemetry/          vazamento (LiveQuoteFeed) + bateria/rede (WorkManager, single-flight)
│
└── benchmark/
    ├── micro/              android.library + androidx.benchmark   mede :core:engine e :core:database
    └── macro/              com.android.test + baselineprofile     mede o :app instalado (outro processo)
```

### 2.1 Grafo de dependências

```mermaid
graph TD
  app[":app"] --> home[":feature:home"]
  app --> dashboard[":feature:dashboard"]
  app --> animation[":feature:animation"]
  app --> portfolio[":feature:portfolio"]
  app --> telemetry[":feature:telemetry"]
  app --> database
  app --> engine

  home --> ds[":core:designsystem"]
  dashboard --> ds
  animation --> ds
  portfolio --> ds
  telemetry --> ds
  ds -- api --> common[":core:common"]

  dashboard --> engine[":core:engine"]
  portfolio --> database[":core:database"]

  micro[":benchmark:micro"] -. androidTest .-> engine
  micro -. androidTest .-> database
  macro[":benchmark:macro"] -. "targetProjectPath (instala e dirige)" .-> app
  app -. "baselineProfile(...)" .-> macro
```

Regras que o grafo garante (e que valem para qualquer app modular):

1. **Feature não depende de feature.** `dashboard` não conhece `portfolio`. Quem liga as telas é o `:app`
   (navegação). Isso mantém o build incremental: mexer numa feature recompila só ela e o `:app`.
2. **`:core:engine` é `kotlin.jvm`, não Android.** Os testes rodam na JVM em segundos, e a lógica
   pesada pode ser medida pelo microbenchmark sem nenhuma dependência de UI. É o módulo que o PDF
   original chamava de "motor"; aqui ele é puro de propósito.
3. **`:core:designsystem` expõe `:core:common` como `api`**, porque `LabScaffold` recebe um `PerfMode` na
   assinatura pública. Regra prática: se um tipo aparece na API pública, a dependência é `api`; senão,
   `implementation`. (Pelo mesmo motivo as features expõem `kotlinx-collections-immutable` como `api`:
   `HomeScreen` recebe um `ImmutableList`.)
4. **O macrobenchmark não depende do código do app.** Ele instala o APK e o dirige por UiAutomator, num
   processo separado. A única "API" entre os dois é o contrato da Intent (`lab`, `mode`) e os `testTag`
   expostos como resource-id.

---

## 3. Anatomia de uma feature

Cada feature segue a separação da imagem `arch_android_atualizada.jpeg` (nível *medium app*:
multi-módulo por feature), criando só as pastas que a feature usa:

```
feature/dashboard/src/main/kotlin/com/br/androidbenchmark/feature/dashboard/
├── data/
│   └── repository/FakeTickerRepository.kt        implementa o contrato do domínio
├── domain/
│   ├── model/Ticker.kt                           modelo de negócio (PriceHistory sobre DoubleArray)
│   └── repository/TickerRepository.kt            contrato: fun tickers(): Flow<List<Ticker>>
└── presentation/
    ├── state/      DashboardUiState (sealed class), TickerUi (@Immutable), TickerUiMapper
    ├── event/      DashboardEvent (sealed interface)
    ├── effect/     DashboardEffect (sealed interface)
    ├── viewmodel/  DashboardViewModel
    ├── component/  JankyDashboard, OptimizedDashboard, SparklineChart, ScrollToTopButton
    └── screen/     DashboardRoute (stateful) + DashboardScreen (stateless, com @Preview)
```

| Camada | Pode depender de | Não pode depender de |
|---|---|---|
| `domain` | Kotlin, coroutines | Android, Room, Compose, `data` |
| `data` | `domain`, `:core:database`, WorkManager | `presentation` |
| `presentation` | `domain`, `:core:designsystem`, `:core:engine` (cálculo) | `data` concreto (recebe o contrato) |

**Por que não há UseCase?** Nenhuma regra de negócio é compartilhada por dois ViewModels. Um
`GetTickersUseCase` que só repassa `repository.tickers()` seria uma camada sem comportamento (e uma
alocação e um frame de pilha a mais, coisa que um projeto de performance deveria notar). O lugar dele
está reservado: `domain/usecase/`. Entraria no dia em que, por exemplo, o dashboard e um widget
precisassem da mesma regra "ordenar por volatilidade e filtrar ativos suspensos".

**Labs como `portfolio` e `telemetry`** fogem um pouco do desenho clássico porque o "domínio" deles é
o próprio experimento (`Scenario`, `ScenarioResult`, `Quote`). A estrutura é a mesma; o conteúdo é
didático.

---

## 4. O contrato MVVM + MVI

Fluxo unidirecional, igual em todas as telas:

```
            ┌──────────────── Event (sealed interface) ────────────────┐
            │                                                          ▼
  ┌─────────────────────┐   state: StateFlow<UiState>   ┌──────────────────────────┐
  │ XxxRoute            │ ◄──────────────────────────── │ XxxViewModel             │
  │  collectAsState...  │                               │  onEvent(event)          │
  │  ObserveAsEvents    │ ◄──────────────────────────── │  effects: Flow<Effect>   │
  └─────────┬───────────┘   Effect (Channel, one-shot)  └────────────┬─────────────┘
            │ state + onEvent                                        │ Flow / suspend
            ▼                                                        ▼
  ┌─────────────────────┐                               ┌──────────────────────────┐
  │ XxxScreen           │                               │ Repository (contrato)    │
  │  stateless, Preview │                               │  data/… implementa       │
  └─────────────────────┘                               └──────────────────────────┘
```

| Peça | Tipo | Exemplo no projeto | Por quê |
|---|---|---|---|
| Estado | `sealed class XxxUiState` | `DashboardUiState.Loading / JankyContent / OptimizedContent` | Estados mutuamente exclusivos; `when` exaustivo; `mode` como propriedade abstrata comum |
| Evento | `sealed interface XxxEvent` | `DashboardEvent.ToggleMode`, `TickerClicked(symbol)` | Uma única entrada `onEvent(event)`: a tela não chama métodos soltos |
| Efeito | `sealed interface XxxEffect` | `PortfolioEffect.ShowMessage` | Coisas que acontecem uma vez (snackbar). `Channel(BUFFERED).receiveAsFlow()` + `ObserveAsEvents` (repeatOnLifecycle + `Main.immediate`) |
| Route | `@Composable XxxRoute(...)` | `DashboardRoute(repository, initialMode, onBack)` | Pega o ViewModel (`viewModel { ... }`), coleta estado e efeitos |
| Screen | `@Composable XxxScreen(state, onEvent)` | `DashboardScreen` | Sem ViewModel: testável, com `@Preview` |

Detalhes que importam para performance (e que o GUIA explica no passo em que aparecem):

- **`stateIn(viewModelScope, WhileSubscribed(5_000), inicial)`**: o fluxo de cotações para 5 s depois
  que a tela some (economia de CPU e bateria em background) e sobrevive a uma rotação sem reiniciar.
- **O valor inicial do `stateIn` executa a UI.** No lab de vazamento, um valor inicial fixo em `Janky`
  fazia o primeiro frame do modo otimizado renderizar o ramo sabotado, e o `LeakTest` pegou o
  vazamento. O inicial deve refletir o modo pedido.
- **O estado do modo otimizado já vem pronto para desenhar.** `TickerUi` é `@Immutable`, com texto
  formatado, volatilidade calculada e `Sparkline` normalizada. O mapeamento roda em
  `Dispatchers.Default` dentro de `mapLatest`, com cache por identidade: só os tickers que mudaram são
  remapeados.
- **O modo janky carrega o modelo de domínio cru** (`JankyContent(tickers: List<Ticker>)`) e a UI
  calcula tudo durante a composição. É exatamente o código que se encontra em produção.

---

## 5. Como os componentes conversam

### 5.1 Inicialização e DI manual

```
Processo criado
  └─ ContentProviders (androidx.startup: WorkManagerInitializer REMOVIDO no manifest)
      └─ JankyPulseApp.onCreate()                     trace("JankyPulseApp.onCreate")
          ├─ AppContainer(this)                       barato: tudo é `by lazy`
          └─ BuildConfig.JANKY_STARTUP ? JankyStartup.run(...)      ← trabalho síncrono na main (o bug)
                                       : OptimizedStartup.run(...)  ← só agenda trabalho em IO
  └─ MainActivity.onCreate()
      ├─ initialBackStack(intent)                     extras "lab"/"mode" → [HomeKey, DashboardKey(mode)]
      └─ setContent { AppTheme { Box(semantics{testTagsAsResourceId}) { AppNavigation(container, keys) } } }
```

`AppContainer` é a injeção de dependência inteira do projeto:

| Forma | Equivalente no Koin | Exemplos |
|---|---|---|
| `val x by lazy { ... }` | `single { }` | `database`, `tickerRepository`, `liveQuoteFeed`, `quoteApi` |
| `fun newX(...)` | `factory { }` | `newSyncViewModel(mode)` |
| `applicationScope` (SupervisorJob + Default) | escopo do app | single-flight, ticker do feed |

**Por que sem biblioteca na v1?** Num laboratório de startup, o custo da DI é um dos objetos de estudo.
Com o container manual você vê, linha por linha, o que é criado no `onCreate` (nada) e o que é criado
no primeiro uso. O passo bônus do GUIA migra para **Koin** e mede a diferença; outro passo bônus move
inicializações para **AndroidX App Startup** (`Initializer<T>` com `dependencies()`).

### 5.2 Navegação (Navigation 3)

- As chaves (`HomeKey`, `DashboardKey(mode)`, ...) são `@Serializable` e ficam no `:app`, o único módulo
  que conhece todas as features. As features expõem `Route`s e não sabem que navegação existe.
- `rememberViewModelStoreNavEntryDecorator()` dá a cada entrada do back stack seu próprio
  `ViewModelStore`: sair do lab limpa o ViewModel (e cancela o `viewModelScope`).
- A Home usa `LabIds.keyFor(id, mode)`; a `MainActivity` usa a mesma função para os extras da Intent.
  Um único mapeamento, dois chamadores.

### 5.3 Fluxos de dados de cada lab

| Lab | Caminho do dado | Thread |
|---|---|---|
| Dashboard | `FakeTickerRepository.tickers()` (`flowOn(Default)`, 10 tickers/s) → `combine(mode)` → `mapLatest` → `TickerUi` → `StateFlow` → `LazyColumn` | geração e mapeamento em `Default`; só desenho na main |
| Animações | `rememberInfiniteTransition` → `State<Float>` lido **em lambda** na fase de layout/desenho | main (frame clock) |
| Banco | `PortfolioEvent.Run` → `PortfolioLabRepository.run()` (bloqueante) → `withContext(IO)` (otimizado) ou direto na main (janky) | IO × main |
| Vazamento | `LiveQuoteFeed` (singleton) → `callbackFlow`/`awaitClose` → `LeakViewModel` (otimizado) ou `addListener` direto na tela (janky) | ticker em `Default` |
| Bateria | `SyncEvent.ScheduleSync` → `QuoteSyncScheduler` → WorkManager (`QuoteSyncWorker` criado pelo `SyncWorkerFactory`) | thread do WorkManager |
| Rede | `SyncEvent.FireBurst` → 10 × `quote("PETR4")` → `NaiveQuoteRepository` ou `CachingQuoteRepository` (single-flight + TTL) → `FakeQuoteApi` (`traceAsync`) | `viewModelScope` / `applicationScope` |

### 5.4 Como o benchmark escolhe o modo

| Experimento | Como alterna | Por quê |
|---|---|---|
| Dashboard, animação, banco, vazamento, bateria | Switch na tela **e** extra `mode` da Intent | A mesma instalação mede os dois modos |
| Startup | Build: `-PjankyStartup=true` → `BuildConfig.JANKY_STARTUP` | O startup acontece antes de qualquer tela; uma flag de runtime (como o `isOptimizedMode` do PDF) nunca seria lida a tempo |

---

## 6. Threads e escopos

| Escopo | Dono | Vive até | Usado por |
|---|---|---|---|
| `viewModelScope` | cada ViewModel | a entrada sair do back stack | coleta de fluxos, efeitos, burst de requisições |
| `applicationScope` (`SupervisorJob + Default`) | `AppContainer` | o processo morrer | requisição compartilhada do single-flight, ticker do feed, prefs adiadas |
| `rememberInfiniteTransition` / `LaunchedEffect` | composição | o composable sair da tela | animação, listener do modo janky (o bug) |
| WorkManager | sistema | o trabalho terminar/ser cancelado | `QuoteSyncWorker` |

Regras: nada de `GlobalScope`; `CancellationException` sempre relançada (o Worker otimizado faz isso
explicitamente); o relógio do cache é **monotônico** (`SystemClock.elapsedRealtime`) e injetado, para
que o teste use tempo virtual.

---

## 7. Onde cada ferramenta "encosta" no código

| Ferramenta | Gancho no código |
|---|---|
| Perfetto / System Trace | `trace("Startup:CacheRebuild") { }`, `trace("Dashboard:JankyRow") { }`, `traceAsync("Network:fetchQuote", cookie)` |
| `TraceSectionMetric` | as mesmas seções `AnimationLab:*` (`Mode.Count` = quantas vezes, `Mode.Sum` = quanto tempo) |
| UiAutomator (Macrobenchmark) | `Modifier.testTag(TestTags.TICKER_LIST)` + `testTagsAsResourceId = true` na raiz |
| TTFD | `ReportDrawnWhen { state !is Loading }` no `DashboardRoute` |
| LeakCanary | `debugImplementation` (automático) + `LeakAssertions` no `LeakTest` |
| StrictMode | `JankyPulseApp.enableStrictMode()` em debug |
| `EXPLAIN QUERY PLAN` | `PulseDatabase.explainQueryPlan(sql, args)` + `QueryPlanTest` |
| Room schema | `core/database/schemas/` versionado (plugin `androidx.room`) |
| Baseline Profile | `BaselineProfileGenerator` → `app/src/release/generated/baselineProfiles/` + `profileinstaller` |

---

## 8. Build e variantes

- **AGP 9 com Kotlin embutido** (sem `org.jetbrains.kotlin.android`), KSP para o Room, version catalog
  em `gradle/libs.versions.toml`.
- **`release` com R8** (`optimization { enable = true }`) assinado com a chave de debug, para poder ser
  instalado e medido. Benchmark de verdade é em release: debug tem JIT sem otimizações, checagens
  extras e é `debuggable` (o microbenchmark se recusa a rodar).
- O plugin `androidx.baselineprofile` cria as variantes `benchmarkRelease` e `nonMinifiedRelease`;
  o macrobenchmark roda com `connectedBenchmarkReleaseAndroidTest`.
- O microbenchmark roda em `release` (`testBuildType = "release"`) com
  `AndroidBenchmarkRunner`. Em emulador, `suppressErrors = "EMULATOR,..."` libera a execução, mas os
  números servem **só para comparar** versões entre si, nunca como valor absoluto.

---

## 9. Quando o app crescer

| Etapa (imagem da arquitetura) | O que mudaria aqui |
|---|---|
| *Small* (um módulo) | Tudo em `:app` com pacotes `core/` e `feature/`. Funcionaria, mas o microbenchmark teria de depender do app inteiro |
| *Medium* (este projeto) | Módulos por feature + `core`. Build incremental, fronteiras forçadas pelo compilador |
| *Large* | Separar `feature:x:api` (contratos, chaves de navegação) de `feature:x:impl`; convention plugins em `build-logic/` para acabar com a repetição dos `build.gradle.kts`; Koin ou Hilt |
| *Enterprise* | Times donos de módulos, benchmarks no CI comparados com a `main`, orçamentos de performance por jornada, Baseline Profile gerado no pipeline de release, JankStats/Android vitals alimentando dashboards |

Roadmap dos passos bônus do GUIA: **Koin** (substituir o `AppContainer`), **App Startup**
(`Initializer`s com dependências explícitas e inicialização preguiçosa), **convention plugins**,
**JankStats** em produção e **benchmarks no CI**.

---

## 10. O que mudou em relação à proposta original (PDF)

| # | Proposta original | Problema | O que o projeto faz |
|---|---|---|---|
| 1 | Volatilidade "otimizada" com soma e soma dos quadrados | Cancelamento catastrófico: com preços altos e pouca variação o erro passou de 200% no teste | Welford em janela deslizante + teste de estabilidade numérica |
| 2 | Parser de layout fixo (`substring` por posição) como versão "rápida" | Não valida nada: `VOL:1a0` vira 590 em silêncio | Parser single-pass com validação; o de layout fixo fica como contraexemplo testado |
| 3 | `isOptimizedMode` lido no `Application` | Lido antes de qualquer tela poder mudá-lo: o experimento não alterna | `BuildConfig.JANKY_STARTUP` via `-PjankyStartup=true` |
| 4 | N+1 comparado com outra query e outro volume | Mais de uma variável mudando: a comparação não prova nada | Três estratégias, mesma tabela, mesmos dados; mostra que `@Relation` não é "otimização" de N+1 quando você só precisa de agregados |
| 5 | Índice composto chamado de "covering index" | Ele não cobre o `SELECT *` | Índice composto `(assetSymbol, timestamp)` com o nome certo + `EXPLAIN` testado |
| 6 | `EXPLAIN` com o texto exato `SCAN trades` | O texto varia por versão do SQLite (`SCAN TABLE x` até a API 33) | Asserções tolerantes (`startsWith("SCAN")`, `USING INDEX`) |
| 7 | `TraceSectionMetric` em `Mode.Sum` lido como contagem | Soma é tempo, não quantidade | `Mode.Count` e `Mode.Sum` lado a lado |
| 8 | Microbenchmark de Compose que não recompõe | Media a primeira composição, não o custo por frame | Teste de contagem de recomposição com `Recomposer.runningRecomposers` + Macrobenchmark |
| 9 | `WakeLock` dentro do `Worker` | Redundante: o WorkManager já segura um wakelock enquanto o Worker roda | `enqueueUniquePeriodicWork(UPDATE)` + constraints + backoff, sem wakelock manual |
| 10 | `WeakReference` como solução de leak | Curativo: esconde o ciclo de vida errado e o listener continua consumindo CPU | `callbackFlow` + `awaitClose` + `WhileSubscribed`: o registro segue o ciclo de vida |
| 11 | "Dente de serra" no Memory Profiler descrito como leak | Isso é churn de alocação (GC trabalhando); leak é a base que só sobe | Lab separa os dois e o GUIA explica como distinguir |
| 12 | Cookie do `traceAsync` = `hashCode()` | Colide entre chamadas simultâneas: as fatias se misturam | Cookie de um `AtomicInteger` |
| 13 | TTL do cache com o relógio do servidor | Relógio de parede de outra máquina; pode andar para trás | Relógio monotônico local e injetado (testável) |
| 14 | `CoroutineScope(Dispatchers.IO)` sem `SupervisorJob` | Uma falha cancela o escopo inteiro e as próximas requisições morrem | `SupervisorJob` + teste de cancelamento |
| 15 | `List<T>` "instável" como causa principal de recomposição | Com strong skipping (padrão desde o Kotlin 2.0.20) parâmetros instáveis são comparados por identidade | O GUIA ensina a ler o relatório atual; `@Immutable` e `ImmutableList` continuam úteis por `equals` |
| 16 | Medir startup com `CompilationMode.None` e 5 iterações | Mede o pior caso artificial, com mediana pouco confiável | `DEFAULT`, `None` e `Partial(Require)` comparados, 10 iterações |
| 17 | `remember(item.id)` dentro de itens da lista | Não substitui `key`; com `key` o `remember` já é por item | `items(key = { it.id }, contentType = { ... })` |
| 18 | LeakCanary 3.0-alpha | Versão de pré-lançamento | LeakCanary 2.14 (estável) + `LeakAssertions` em teste instrumentado |
| 19 | "Energy Profiler" | Substituído pelo Power Profiler (aparelhos com ODPM) e pelo Background Task Inspector | Ferramentas atuais no lab de bateria |
| 20 | `tracing-ktx` | No androidx.tracing 2.x as funções estão no artefato `tracing` | `androidx.tracing:tracing` |
| 21 | Profiling em build debug | Debug distorce tudo (ART sem otimizações, checagens extras) | Release assinado com a chave de debug, `benchmarkRelease`, ou `<profileable>` |
