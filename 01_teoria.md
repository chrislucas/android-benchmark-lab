# Performance Android na prática — teoria

> Leia isto antes de `02_perguntas_e_respostas.md` e do `AndroidBenchmark/GUIA.md`. O objetivo não é decorar "use `LazyColumn` com `key`" ou "crie um índice". É entender o **mecanismo** (onde o tempo vai, quem aloca, quem acorda o rádio, quem segura a referência) e, principalmente, **como provar** que um problema existe e que a correção funcionou. Em entrevista sênior/staff, "eu otimizei X" sem "eu medi assim, antes era A, depois B, e protegi com Y" vale pouco.

---

## 1. Por que performance é produto

Performance não é "nice to have" técnico. Em apps com milhões de usuários, ela aparece em três lugares que a empresa acompanha:

1. **Distribuição.** O Google Play mede o comportamento do app no campo (**Android vitals**) e penaliza quem passa dos limiares de mau comportamento: o app perde visibilidade na loja e pode exibir aviso na página. Os dois limiares centrais:
   - **ANR percebido pelo usuário: 0,47%** dos usuários ativos diários;
   - **Crash percebido pelo usuário: 1,09%**;
   - (há também limiares por modelo de aparelho, mais altos, ~8%).
2. **Métricas de experiência** que o Android vitals reporta e que você deve olhar como funil:
   - **Frames lentos** (> 16 ms) e **frames congelados** (> 700 ms);
   - **Startup lento**: cold ≥ 5 s, warm ≥ 2 s, hot ≥ 1,5 s são considerados excessivos;
   - **Wakelocks parciais excessivos** e **wakeups excessivos** (bateria).
3. **Negócio.** Cada segundo a mais no startup e cada travada no scroll vira abandono, avaliação ruim e menos conversão. O argumento staff não é "o app fica mais bonito": é "o P90 de cold start em aparelhos de entrada é 4,2 s; esse segmento é 40% da base e converte menos; derrubar para 2,5 s tem impacto estimado em X".

Duas consequências práticas:

- O usuário que importa **não é o seu Pixel**. É o aparelho de entrada, com 3–4 GB de RAM, armazenamento lento, bateria gasta e 30 apps em background. Performance é uma questão de **cauda** (P90/P99), não de média.
- Performance **regride sozinha**. Cada feature adiciona um SDK no `Application.onCreate`, um `remember` a menos, uma query sem índice. Sem medição contínua (seção 12), todo ganho evapora em poucos releases.

---

## 2. Metodologia: medir → identificar → otimizar → validar

O ciclo que este projeto inteiro repete, lab por lab:

```
  ┌─────────┐    ┌─────────────┐    ┌──────────┐    ┌──────────┐
  │ MEDIR   │ →  │ IDENTIFICAR │ →  │ OTIMIZAR │ →  │ VALIDAR  │ ─┐
  │ (número)│    │ (causa raiz)│    │ (1 coisa)│    │ (número) │  │
  └─────────┘    └─────────────┘    └──────────┘    └──────────┘  │
       ▲                                                          │
       └──────────────── proteger contra regressão ◄──────────────┘
```

**Regras que separam medição de opinião:**

| Regra | Por quê |
|---|---|
| **Uma variável por vez** | O PDF comparava "N+1 numa tabela sem índice" com "`@Relation` numa tabela com índice" e atribuía o ganho ao `@Relation`. Com o índice nos dois lados, N+1 e `@Relation` empatam (seção 9). |
| **Build release** (R8, não debuggable) | Debug desliga otimizações do ART, liga checagens do JDWP e do Compose (live literals). O custo relativo entre duas versões em debug **não** prevê release. |
| **`profileable`**, não `debuggable` | `<profileable android:shell="true"/>` permite System Trace e CPU Profiler com overhead mínimo num build release. O plugin de Baseline Profile já injeta isso no `benchmarkRelease`. |
| **Aparelho físico** para número absoluto | Emulador não tem o mesmo governor de CPU, GPU, I/O nem térmica. Serve para **comparação relativa** (A vs B na mesma máquina) e para desenvolver o teste. Todos os números deste projeto são de emulador e estão marcados assim. |
| **Clocks travados** quando possível | `./gradlew lockClocks` (aparelho com root) fixa a frequência da CPU e elimina o ruído de DVFS/thermal throttling no microbenchmark. Sem root, o próprio microbenchmark faz warmup e detecta instabilidade. |
| **Percentis, não média** | Uma média de 12 ms esconde 5% de frames de 80 ms. Leia **P50** (típico), **P90/P95** (o que muita gente sente) e **P99** (a cauda que gera reclamação e ANR). |
| **Várias iterações** | Startup varia muito entre execuções; 5 iterações (PDF) dão um P90 sem significado. Use ≥ 10 em laboratório e repita a sessão para ver a variância entre sessões. |
| **Dados de laboratório × de campo** | Laboratório (benchmark, trace) responde "**por que** e **quanto** esta mudança melhora". Campo (Android vitals, JankStats, métricas próprias) responde "**quem** sofre e **quanto** isso pesa". Um sem o outro engana. |

> 💡 **Frase de entrevista:** "Antes de otimizar eu crio o instrumento que vai provar o ganho: um benchmark que reproduz o problema em release, com percentis. Se eu não consigo reproduzir no laboratório, vou para dados de campo segmentados por aparelho antes de mexer em código."

---

## 3. Mapa de ferramentas

| Sintoma / pergunta | Ferramenta | O que olhar |
|---|---|---|
| "Onde vai o tempo deste frame / deste startup?" | **Perfetto / System Trace** (Android Studio ou `ui.perfetto.dev`) | Linha da main thread e da `RenderThread`; fatias `Choreographer#doFrame`, `Recomposer:recompose`, `measure`/`layout`/`draw`, suas `trace("...")`; estado da thread (Running, Runnable, Sleeping, **D = I/O bloqueante**); `bindApplication`, `activityStart` no startup. |
| "Qual método consome CPU?" | **CPU Profiler** (sampling Java/Kotlin ou callstack sampling) | Flame chart / top-down. Em release com `profileable`. Method tracing distorce tempos (overhead por chamada). |
| "Quem aloca / quanto cresce o heap?" | **Memory Profiler** (alocações, heap dump) | Contagem de alocações por classe durante uma interação; heap dump com *retained size* e caminho até a GC root. |
| "Tem vazamento?" | **LeakCanary** (debug) + `LeakAssertions` (teste instrumentado) | Leak trace: da GC root até o objeto destruído, com o elo suspeito sublinhado. |
| "Por que este composable recompõe?" | **Layout Inspector** (contagem de recomposições e skips) + **Compose compiler reports** | Contadores por nó; no relatório, `restartable`/`skippable` e estabilidade dos parâmetros. |
| "A query está lenta?" | **Database Inspector** + `EXPLAIN QUERY PLAN` + Microbenchmark | `SCAN` (varredura) × `SEARCH ... USING INDEX`; `USE TEMP B-TREE FOR ORDER BY`. |
| "Quem agenda trabalho em background?" | **Background Task Inspector** | Workers, jobs, alarms e wakelocks, com estado, histórico e cadeia. |
| "Quanto gasta de bateria?" | **Power Profiler** (Android Studio, em aparelhos com medição de energia por subsistema) + `adb shell dumpsys batterystats` | Consumo por rail (CPU, rádio, display) correlacionado com a linha do tempo. Substitui o antigo Energy Profiler. |
| "Quantas requisições, de que tamanho?" | **Network Inspector** + traces assíncronos (`traceAsync`) | Requisições duplicadas e em rajada; duração no Perfetto em fatias assíncronas. |
| "Estou fazendo I/O na main thread?" | **StrictMode** (debug) | `detectDiskReads/Writes/Network` na thread policy; `detectActivityLeaks/LeakedClosableObjects` na VM policy. |
| "Quanto jank o usuário real vê?" | **JankStats** (`androidx.metrics`) | Frames janky por estado da UI (`PerformanceMetricsState`), enviados para sua telemetria. |
| "Como estamos no campo?" | **Android vitals** (Play Console) | ANR/crash percebidos, startup, frames lentos/congelados, por versão do app, aparelho e versão do Android. |
| "Isto regrediu?" | **Microbenchmark / Macrobenchmark no CI** | Comparação com o baseline do branch principal (seção 12). |

---

## 4. Microbenchmark

Mede **código isolado** (uma função, um parser, uma query) dentro do processo de teste, com precisão de nanossegundos.

```kotlin
@get:Rule val benchmarkRule = BenchmarkRule()

private val random = Random(42)                                   // semente fixa: reprodutível
private val prices = DoubleArray(5_000) { 100.0 + random.nextDouble(-5.0, 5.0) } // FORA do loop

@Test
fun slidingWelford() = benchmarkRule.measureRepeated {
  BlackHole.consume(MovingVolatility.sliding(prices, 200))         // resultado consumido
}
```

**Como funciona por dentro:**

1. **Warmup**: roda o bloco até o tempo por iteração estabilizar. Isso dá tempo ao JIT do ART de compilar o código quente; o que se mede é o regime estável, não a primeira execução interpretada.
2. **Loop de medição**: várias repetições; reporta mínimo, **mediana** e máximo de `timeNs`, além de **`allocationCount`** (alocações por iteração). Alocação é métrica de primeira classe: menos alocação = menos GC = menos pausas e menos jank fora do benchmark.
3. **Modos de profiling** (`androidx.benchmark.profiling.mode`): `MethodTracing` e `StackSampling` geram um trace de CPU para você abrir no Studio. Nenhum dos dois é "contador de alocação" (o PDF dizia que `StackSampling` liga a contagem de alocações; a contagem já vem por padrão).
4. **Proteções**: a biblioteca **falha** se o APK de teste é `debuggable`, se roda em emulador, com bateria baixa etc. Em laboratório você pode suprimir explicitamente (`androidx.benchmark.suppressErrors = "EMULATOR,LOW-BATTERY"`), e o resultado sai com prefixo `EMULATOR_` no nome, para ninguém confundir com número real.

**Armadilhas que invalidam o número:**

| Armadilha | Efeito | Correção |
|---|---|---|
| Resultado não usado | O JIT pode eliminar o cálculo (código morto) e você mede nada | `BlackHole.consume(resultado)` |
| Preparar dados dentro do loop | Mede `Random`/`List()` em vez do algoritmo | Dados como propriedade do teste ou `runWithMeasurementDisabled { }` |
| Estado que acumula entre iterações | 2ª iteração insere numa tabela com 500 linhas a mais | `runWithMeasurementDisabled { dao.clearTrades() }` |
| `Random()` sem semente | Entrada muda entre execuções; comparação não reprodutível | `Random(42)` |
| Variáveis misturadas | "A é mais rápido" quando quem ajudou foi o índice | Mesmo dado, mesmo índice, muda só a técnica |
| Medir em debug | Números irrelevantes para produção | `testBuildType = "release"` no módulo de benchmark |

---

## 5. Macrobenchmark

Mede **o app inteiro como o usuário vê**: startup, scroll, animação. Roda num **processo separado** (módulo `com.android.test`) que controla o app-alvo via UiAutomator e coleta um trace Perfetto por iteração.

```kotlin
@Test
fun scroll() = rule.measureRepeated(
  packageName = PACKAGE_NAME,
  metrics = listOf(FrameTimingMetric()),
  compilationMode = CompilationMode.DEFAULT,
  startupMode = StartupMode.WARM,
  iterations = 10,
  setupBlock = { startLab(lab = "dashboard", mode = "optimized") }, // NÃO medido
) {
  val list = device.findObject(By.res("ticker_list"))                 // medido
  repeat(3) { list.fling(Direction.DOWN); device.waitForIdle() }
}
```

| Conceito | O que é | Cuidado |
|---|---|---|
| `CompilationMode.None` | Sem AOT: tudo interpretado/JIT. Pior caso (1º uso após instalar **sem** perfil). | Não é a medida padrão de startup (o PDF usava como padrão). Use para mostrar o **ganho** do Baseline Profile. |
| `CompilationMode.Partial(Require)` | Compila só o que o Baseline Profile lista; falha se não houver perfil. | É o que o usuário do Play recebe na instalação. |
| `CompilationMode.Full` | Tudo AOT. Teto teórico, irreal em produção. | Útil para saber "quanto falta". |
| `CompilationMode.DEFAULT` | Partial com perfil, se existir. | Bom padrão para frames. |
| `StartupMode.COLD/WARM/HOT` | Processo morto / processo vivo, Activity recriada / Activity só volta ao primeiro plano. | Scroll costuma ser medido em WARM com `setupBlock` abrindo a tela. |
| `StartupTimingMetric` | `timeToInitialDisplayMs` (TTID) e `timeToFullDisplayMs` (TTFD, se o app reporta). | TTFD só significa algo se o "pronto" é real (seção 6). |
| `FrameTimingMetric` | `frameDurationCpuMs` (CPU da UI + RenderThread) e `frameOverrunMs` (quanto passou do prazo; negativo = folga; API 31+). | Leia P50/P90/P95/P99; jank vive em P90+. |
| `TraceSectionMetric(name, Mode.Count)` | **Quantas vezes** a fatia apareceu | O PDF lia `Mode.Sum` como contagem. `Sum` é **soma das durações em ms**. |
| `TraceSectionMetric(name, Mode.Sum)` | Tempo total gasto na fatia | Combine as duas: "recompôs 180 vezes, gastando 95 ms". |
| `setupBlock` × `measureBlock` | Preparação fora do trace medido × a ação medida | Navegar até a tela no `setupBlock`. |
| `benchmarkRelease` | Build type criado pelo plugin `androidx.baselineprofile`: release, assinado para teste, `profileable`, R8 como em produção | Dispensa o build type "benchmark" manual do PDF. |

> A fatia de recomposição no trace se chama **`Recomposer:recompose`** (o PDF usava `Compose:recompose`, que não existe e daria contagem zero). Com `androidx.compose.runtime:runtime-tracing`, o Perfetto também mostra os nomes dos seus composables.

---

## 6. Startup

**Tipos:**

| Tipo | Estado inicial | O que roda |
|---|---|---|
| **Cold** | Processo não existe | `fork` do zygote → `bindApplication` → ContentProviders → `Application.onCreate` → Activity → 1º frame |
| **Warm** | Processo vivo, Activity destruída | Activity `onCreate` → 1º frame |
| **Hot** | Activity viva em background | `onStart`/`onResume` → frame |

Otimize cold: ele contém os outros dois.

**Métricas:**

- **TTID** (*time to initial display*): até o primeiro frame. O sistema mede sozinho (linha `Displayed` no Logcat).
- **TTFD** (*time to full display*): até o conteúdo útil estar na tela. **O app precisa dizer** quando: `reportFullyDrawn()` ou, em Compose, `ReportDrawnWhen { state is Content }` / `ReportDrawnAfter { ... }`.
- TTFD só faz sentido se existe trabalho assíncrono entre o primeiro frame e o conteúdo. No PDF os dados eram gerados **sincronamente**, então TTFD = TTID e o `ReportDrawnWhen` não media nada. Neste projeto o dashboard recebe dados de um `Flow` em `Dispatchers.Default`, e a diferença TTID→TTFD é real.

**O caminho crítico e como esvaziá-lo:**

```
ContentProviders (cada SDK com "auto-init") → Application.onCreate → Activity.onCreate → setContent → 1º frame
```

| Técnica | Exemplo neste projeto |
|---|---|
| **Não fazer** | O "warmup" do parser no `JankyStartup` foi apagado, não movido. |
| **Lazy** | `AppContainer.database by lazy`: o banco só abre quando um lab precisa. |
| **Adiar para depois do 1º frame / background** | Preferências gravadas numa transação, em `Dispatchers.IO`, no `applicationScope`. |
| **Batch** | 100 `commit()` síncronos → 1 `edit { }.apply()`. |
| **Inicialização sob demanda de bibliotecas** | WorkManager: remove `WorkManagerInitializer` do `InitializationProvider` no manifest e implementa `Configuration.Provider`; ele inicializa no primeiro `WorkManager.getInstance()`. |
| **App Startup** (`androidx.startup`) | Um único ContentProvider para todas as inicializações, com dependências explícitas entre `Initializer`s e opção de inicialização lazy. Atividade bônus deste projeto. |

**Por que a flag do PDF não funcionava:** `var isOptimizedMode` dentro do `Application` não pode ser alterada antes do `onCreate` (não existe tela ainda) e o Macrobenchmark mata o processo a cada iteração. A escolha tem que vir **de fora do processo**: aqui é no build (`-PjankyStartup=true` → `BuildConfig.JANKY_STARTUP`).

**StrictMode** em debug acusa no Logcat cada leitura/escrita de disco na main thread, o jeito mais barato de achar o banco aberto no `onCreate`.

### Baseline Profiles, startup profile e Cloud Profiles

- O ART executa código interpretado/JIT até que ele seja compilado. Sem ajuda, o **primeiro** uso após instalar é o mais lento, justamente o que o usuário novo vê.
- **Baseline Profile** (`baseline-prof.txt`): lista de classes/métodos que o seu teste gerador percorreu (startup + jornadas críticas). Vai dentro do APK/AAB; na instalação, o ART compila AOT esse código.
- **Startup profile** (`startup-prof.txt`, `includeInStartupProfile = true`): usado pelo R8 para **otimizar o layout do dex**, pondo as classes de startup juntas no dex primário (menos page faults). Requer build com R8.
- **Cloud Profiles**: o Play agrega perfis reais de usuários e os distribui algumas versões depois. O Baseline Profile cobre o "dia zero" de cada release.
- **`profileinstaller`**: instala o perfil empacotado em instalações fora do Play (sideload, benchmark) e o registra para o `dex2oat` em background.
- Validação: `StartupBenchmark` com `CompilationMode.None` × `Partial(Require)`. O ganho tem que aparecer no número, não na fé.

---

## 7. Renderização e jank no Compose

**Orçamento de frame:** 16,6 ms a 60 Hz, 8,3 ms a 120 Hz, divididos entre main thread (input, animação, composição, layout, gravação de desenho) e `RenderThread` (envio à GPU). Passou do prazo → frame perdido → jank.

**As três fases**, por frame:

```
COMPOSIÇÃO (o que mostrar)  →  LAYOUT (medir e posicionar)  →  DESENHO (pintar)
  lê State em @Composable       lê State em Modifier.offset{},   lê State em drawBehind{},
                                 layout{}                         graphicsLayer{}, Canvas
```

Cada leitura de `State` é registrada **na fase em que acontece**, e só aquela fase (e as seguintes) é invalidada quando o valor muda. Daí a regra mais rentável do Compose:

> **Leitura adiada:** passe **como ler** (`() -> Float`), não **o valor** (`Float`), e leia na fase mais tardia possível.

```kotlin
// ❌ lê na composição: recompõe todo frame (≥ 55 recomposições em 60 frames no teste)
Box(Modifier.offset(y = bounce.value.dp))

// ✅ lê no layout: zero recomposição (≤ 2 em 60 frames)
Box(Modifier.offset { IntOffset(0, bounce.value.dp.roundToPx()) })

// ✅✅ lê só no desenho: nem layout refaz
Box(Modifier.graphicsLayer { translationY = bounce.value })
```

**Skipping e estabilidade:**

- Um composable *restartable* e *skippable* é **pulado** na recomposição se todos os parâmetros são "iguais" aos anteriores.
- Parâmetro **estável** (primitivos, `String`, classes com `val` de tipos estáveis, `@Immutable`/`@Stable`): comparado com `equals`.
- **Strong skipping** (padrão desde Kotlin 2.0.20): parâmetros **instáveis** também permitem pular, comparados por **identidade de instância** (`===`); lambdas são memorizadas automaticamente. Consequência: o conselho clássico "`List` é instável, por isso não pula" (e os relatórios do compilador que o PDF mandava interpretar assim) está desatualizado. O problema real passa a ser **criar uma instância nova a cada emissão** com o mesmo conteúdo.
- Por isso o dashboard otimizado: mapeia `Ticker` → `TickerUi` `@Immutable` fora da composição, **reaproveita a mesma instância** quando o ticker não mudou (cache por identidade no ViewModel) e expõe `ImmutableList` (igualdade por conteúdo + contrato de imutabilidade).

**Listas:**

- `key = { it.id }`: identidade estável. Sem key, inserir no topo faz toda linha "virar" a de baixo, perdendo estado e recompondo tudo.
- `contentType`: permite reusar composições entre itens do mesmo tipo.
- `remember(item.id) { cálculo(item) }` (PDF) é **bug**: se o preço muda e o id não, o valor lembrado fica velho. A chave do `remember` tem que ser **tudo de que o cálculo depende**, ou, melhor, o cálculo sai da composição.

**`derivedStateOf`: a regra discreto × contínuo**

| Entrada → saída | Use | Exemplo |
|---|---|---|
| Contínua → **discreta** (muda raramente) | `remember { derivedStateOf { ... } }` | `firstVisibleItemIndex > 2` → mostrar botão "topo" |
| Contínua → **contínua** | Leitura adiada (lambda + `graphicsLayer`) | Alpha do header proporcional ao scroll |
| Valor que muda tanto quanto a entrada | Nenhum dos dois ajuda; derive no ViewModel | — |

**Desenho:**

- `Modifier.drawWithCache { val path = Path(); onDrawBehind { path.reset(); ... } }`: objetos alocados uma vez por tamanho; o `State` lido **dentro** do `onDrawBehind` invalida só o desenho. Ler fora do `onDraw*` invalida o cache a cada frame.
- Alocar `Path`, `Brush`, `Paint` por frame gera churn e GC durante a animação.

**Trabalho fora da main:** formatação de moeda, cálculo de volatilidade, ordenação e mapeamento para UI vão para `Dispatchers.Default` no ViewModel (`mapLatest` + `flowOn`/`withContext`), nunca dentro de `items { }`.

---

## 8. CPU e memória

- **Complexidade primeiro.** Volatilidade móvel ingênua é O(N·W): para 5.000 preços e janela 200, 1 milhão de operações e ~1 milhão de alocações por chamada. Janela deslizante é O(N).
- **Boxing.** `List<Double>` guarda objetos `java.lang.Double` (16 bytes de header + valor + ponteiro), espalhados no heap; `DoubleArray` guarda 8 bytes contíguos. Boxing custa alocação, GC e cache misses.
- **GC no ART.** Coletor concorrente com pausas curtas, mas alocação em rajada (por frame, por item de lista) ainda custa: a thread que aloca pode ter que esperar (*allocation stall*), e o trabalho do GC disputa CPU com a UI. Em aparelho de entrada isso vira jank.
- **Churn × leak.** Churn: aloca muito, libera tudo; o gráfico de memória é um **dente de serra**, que é **normal**. Leak: o **piso** depois de cada GC sobe e não volta. O PDF chamava o dente de serra de vazamento. A prova de leak é heap dump/LeakCanary, não o formato do gráfico.
- **Estabilidade numérica.** Variância por "soma de quadrados" (`E[x²] − E[x]²`) subtrai dois números gigantes e quase iguais (preço 130.000 com variações de centavos). O resultado perde quase todos os dígitos significativos (**cancelamento catastrófico**) e pode até ficar negativo; o `coerceAtLeast(0.0)` do PDF **esconde** o sintoma. No teste deste projeto, o erro relativo da soma de quadrados passa de 200%, enquanto o **Welford deslizante** fica abaixo de 1e-6, com custo ~7% maior.
- **Regex no caminho quente.** Compilar/rodar `Regex` por linha é caro e aloca muito. Na prática, **remover o Regex** responde pela maior parte do ganho do parser; o "parser esperto" do PDF ganha mais um pouco **e devolve lixo silencioso** (seção 13).

**Números do Microbenchmark deste projeto** (mediana, emulador Pixel Tablet API 33: use como comparação **relativa**, nunca como número absoluto):

| Benchmark | Variante | Tempo | Alocações/iter. |
|---|---|---|---|
| Volatilidade (5.000 preços, janela 200) | Ingênua (`List<Double>`, O(N·W)) | 20,1 ms | ~994 mil |
| | Soma de quadrados (O(N), instável) | 11,0 µs | 1 |
| | **Welford deslizante** (O(N), estável) | 11,8 µs | 1 |
| Parser (1.000 linhas) | Regex | 8,57 ms | ~68 mil |
| | `split` + validação | 0,53 ms | ~24 mil |
| | Layout fixo (PDF, sem validação) | 0,115 ms | ~5 mil |
| | **Single pass validado** | 0,195 ms | ~6 mil |

Leitura: a correção custa ~7% no Welford e ~70% no parser em relação às versões "rápidas e erradas", e as duas continuam 1.700× e 44× mais rápidas que o ponto de partida. **Correção não se negocia por microssegundos.**

---

## 9. Banco de dados

- **Transação implícita.** Fora de uma transação explícita, **cada statement é uma transação**: abrir, escrever no journal/WAL, sincronizar com o disco (`fsync`), fechar. 500 inserts = 500 commits. Numa transação só: 1 commit. Medido aqui: **180 ms × 0,89 ms** (~200×) para 500 linhas.
- **Journal e WAL.** O Room usa WAL (*write-ahead log*) por padrão quando o aparelho permite: leitores não bloqueiam escritor, commits são mais baratos. Mesmo assim, commit por linha continua caro.
- **`@Upsert`** em vez de `@Insert(onConflict = REPLACE)`: `REPLACE` faz DELETE + INSERT, o que dispara `ON DELETE CASCADE` e **apaga os filhos** (os trades de um ativo) sem aviso.
- **Índice composto e prefixo à esquerda.** `Index(assetSymbol, timestamp)` atende `WHERE assetSymbol = ? AND timestamp > ? ORDER BY timestamp`, e também `WHERE assetSymbol = ?`, mas **não** `WHERE timestamp > ?` sozinho. Ordem das colunas: igualdade primeiro, intervalo/ordenação depois. Medido: 298 µs → 26 µs (~11×) com 10 mil linhas; a distância cresce com a tabela.
- **"Covering index"** é outra coisa: um índice que contém **todas** as colunas que a query lê, de modo que a tabela nem é consultada (`USING COVERING INDEX`). Com `SELECT *`, o índice do PDF não é covering.
- **`EXPLAIN QUERY PLAN` como teste de regressão.** Um teste instrumentado que afirma "usa `SEARCH ... USING INDEX`" quebra no PR que apagar o índice ou reescrever a query. Cuidado com o texto: SQLite antigo (API ≤ 33) imprime `SCAN TABLE trades`; versões novas, `SCAN trades`. Asserte por partes (`startsWith("SCAN")` + nome da tabela), não pela string inteira.
- **N+1 e quando importa.** 1 query de ativos + 1 query por ativo. Em SQLite local, cada query custa microssegundos; com índice, **N+1 (4,97 ms) ≈ `@Relation` (5,06 ms)** neste projeto, porque o `@Relation` também faz uma query por lote e monta os objetos. N+1 é crítico **em rede** (cada ida é dezenas de ms) e quando não há índice. O ganho de verdade veio de **mudar a pergunta**: a tela precisava de soma e contagem, não de todos os trades. `JOIN` + `GROUP BY` no SQL: **1,44 ms** (~3,5×) e 248 alocações em vez de ~25 mil.
- **Main thread.** `allowMainThreadQueries()` só existe para o lab mostrar o problema. DAO `suspend`/`Flow` usam o executor do Room; DAO bloqueante vai em `withContext(Dispatchers.IO)`.
- **Migrações.** `exportSchema = true` + `room { schemaDirectory(...) }` versiona o schema no git e permite testar migrações; `fallbackToDestructiveMigration()` apaga dados do usuário e é sinal de que ninguém testou a migração.

---

## 10. Vazamentos de memória

- **Definição precisa:** um objeto que **não será mais usado** continua **alcançável** a partir de uma **GC root** (thread viva, campo estático, referência JNI, objeto do sistema), então o GC não pode coletá-lo.
- **Padrões clássicos:** `Activity`/`Context` guardada em singleton ou companion; listener registrado sem remover; coroutine em `GlobalScope` capturando a View; `Handler` com mensagem atrasada; ViewModel segurando Activity; callback de SDK que guarda o `this`.
- **Por que `WeakReference` é curativo:** ela esconde o sintoma (o GC consegue coletar), mas o listener **continua registrado e recebendo eventos**, gastando CPU e às vezes disparando trabalho para uma tela que não existe. Além disso, o objeto pode ser coletado no meio do uso. A correção é **ciclo de vida**: quem registra, remove.
- **Lifecycle-aware em Kotlin/Compose:**

```kotlin
// Fonte baseada em callback → Flow que remove o listener quando ninguém coleta
fun quotes(): Flow<Quote> = callbackFlow {
  val listener = Listener { trySend(it) }
  addListener(listener)
  awaitClose { removeListener(listener) }   // roda no cancelamento: sem vazamento
}

// ViewModel: coleta só enquanto a UI observa (+5 s para rotação)
val state = feed.quotes().map(::toUi).stateIn(viewModelScope, WhileSubscribed(5_000), Loading)

// Compose, quando o registro precisa ficar na UI
DisposableEffect(feed) {
  val l = Listener { ... }
  feed.addListener(l)
  onDispose { feed.removeListener(l) }
}
```

- **Como o LeakCanary funciona:** observa objetos que **deveriam** morrer (Activity/Fragment destruídos, ViewModel limpo, View desanexada, Service destruído). Se depois de alguns segundos e de um GC forçado eles continuam vivos, são *retained*; atingido um limite, faz heap dump, analisa com o Shark e mostra o **caminho mais curto** da GC root até o objeto. Em teste instrumentado, `LeakAssertions.assertNoLeaks()` transforma isso em teste que falha no CI.
- **Leak × crescimento proposital:** o `LeakySensorManager` do PDF misturava o vazamento com um `memoryBlob` crescente; o gráfico subia pelos dois motivos e não dava para atribuir o efeito. Isole uma causa por experimento.
- **Versões:** use **uma** versão estável do LeakCanary em todos os artefatos (o PDF misturava 3.0-alpha com 2.14).

---

## 11. Bateria e rede

- **Energia do rádio.** Ligar o rádio celular para mandar 1 KB custa quase o mesmo que mandar 100 KB: depois da transmissão ele fica alguns segundos em estado de alta potência (*tail*). Muitas requisições pequenas e espalhadas são o pior cenário. **Agrupe** (batch), **adie** (constraints) e **evite** (cache).
- **Wakelocks.** Um wakelock parcial mantém a CPU acordada com a tela apagada. Esquecer de soltar = bateria drenada e alerta no Android vitals. Dentro de um `Worker`, **não** pegue wakelock: o WorkManager já segura um enquanto o trabalho roda (o PDF pegava um wakelock de 10 minutos dentro do Worker).
- **WorkManager bem usado:**
  - `enqueueUniquePeriodicWork(nome, UPDATE, request)`: chamar 10 vezes deixa **1** trabalho, não 10 (o lab mostra o contador de agendados subindo na versão ingênua).
  - **Constraints**: rede conectada, bateria não baixa. `setRequiresCharging` é **decisão de produto** (cotação atrasada até o usuário carregar o celular?), não otimização automática.
  - **Backoff** exponencial em falha; `Result.retry()` no erro transitório; **relançar `CancellationException`**, não engolir.
  - **Período mínimo de 15 min**; o sistema escolhe o momento dentro da janela.
  - Polling **dentro** do Worker (5 buscas seguidas, como no PDF) anula o propósito do agendamento.
- **Doze e App Standby buckets.** Com o aparelho parado, o sistema agrupa trabalho em janelas de manutenção; apps em buckets "raros"/"restritos" rodam ainda menos. Seu agendamento é uma **sugestão**. Dado que precisa ser em tempo real é **push** (FCM) ou conexão em primeiro plano (SSE/WebSocket enquanto a tela está visível), não polling em background.
- **Single-flight + cache.** 10 cards pedindo a mesma cotação ao mesmo tempo = 10 requisições idênticas (*cache stampede*). Solução: um mapa de requisições **em voo** por chave; quem chega depois espera o mesmo `Deferred`. Detalhes que o PDF errava:
  - o escopo do `async` compartilhado é de **aplicação**, com **`SupervisorJob`** (com `Job` comum, uma falha cancela o escopo e todas as buscas futuras);
  - TTL com **relógio monotônico do aparelho** (`SystemClock.elapsedRealtime`), injetado para teste; nunca comparar o horário do servidor com `System.currentTimeMillis()` do celular;
  - um `Mutex` protegendo dois `HashMap` basta (o `ConcurrentHashMap` + `Mutex` era redundante).
- **`traceAsync` para operações que cruzam threads/suspensões:** cada operação simultânea precisa de **cookie único** (um contador atômico). Com `hashCode` do símbolo (PDF), duas buscas do mesmo símbolo colidem e o Perfetto mostra fatias erradas. Nome de seção dinâmico (`"fetch $symbol"`) aloca uma String por chamada mesmo com tracing desligado: use nome fixo ou a sobrecarga com label lazy.

---

## 12. Performance em produção e prevenção de regressões

**Medir no campo:**

- **Android vitals**: a régua oficial (seção 1). Segmentar por aparelho, versão do Android e versão do app.
- **JankStats**: `JankStats.createAndTrack(window) { frameData -> ... }` entrega cada frame com flag `isJank` e os **estados da UI** que você anotou (`PerformanceMetricsState`: "tela=Dashboard", "scrolling=true"). Agregue no app e envie amostrado; nunca um evento por frame.
- **Traces customizados**: as mesmas `trace("Dashboard:...")` que você usa no laboratório servem para Perfetto em campo (traces coletados em aparelhos de teste/beta) e para correlacionar com métricas.
- **APIs do sistema**: `ApplicationExitInfo` (motivo de morte do processo: ANR, LMK, crash nativo) e `ApplicationStartInfo` (marcos do startup no campo, APIs recentes).

**Impedir regressões (a parte staff):**

1. **Benchmarks no CI** em aparelho físico dedicado (ou farm), por PR ou nightly, com **comparação estatística contra o baseline do branch principal** (não contra um número fixo): alerta se o P90 piora além do ruído medido.
2. **Testes determinísticos baratos** que rodam em todo PR, sem aparelho estável: `EXPLAIN QUERY PLAN` (índice), contagem de recomposições (`RecompositionCountTest`), `assertNoLeaks`, "Worker agendado é único", "TickParser rejeita lixo". Eles pegam a **causa**; o benchmark pega o **efeito**.
3. **Orçamentos de performance** por tela/jornada (cold start P90 ≤ X ms; frames janky ≤ Y%; tamanho do APK ≤ Z), com dono.
4. **Baseline Profile regenerado** a cada release (task no pipeline), senão ele envelhece e cobre código que não existe mais.
5. **Feature flags e experimentos**: lançar a otimização para 5% e comparar métricas de campo entre os grupos; desligar rápido se regredir.
6. **Cultura**: o relatório de performance da release, com números, é um artefato tão visível quanto o de crashes.

---

## 13. ⚠️ Armadilhas

1. **Medir em debug** (ou com `isProfileable` em debug, como o PDF sugeria) e tirar conclusão para release.
2. **Confiar em número absoluto de emulador.** Use para comparação relativa e marque como tal.
3. **Esquecer `BlackHole.consume`**: o JIT elimina o trabalho e o benchmark mede nada.
4. **Preparar dados dentro do `measureRepeated`** ou não limpar estado entre iterações (`runWithMeasurementDisabled`).
5. **`Random()` sem semente**: execuções incomparáveis.
6. **Achar que `StackSampling` conta alocações.** A contagem já vem por padrão; os modos de profiling geram traces de CPU.
7. **Variância por soma de quadrados** + `coerceAtLeast(0.0)` escondendo o resultado negativo. Use Welford.
8. **"Otimizar" o parser assumindo layout fixo** sem validar dígitos: `VOL:1a0` vira 590 em silêncio. Rápido e errado é pior que lento e certo.
9. **Comparar N+1 sem índice com `@Relation` com índice** e atribuir o ganho à técnica errada.
10. **Chamar de "covering" um índice que não cobre a query.**
11. **`@Insert(REPLACE)` com `ON DELETE CASCADE`**: apaga os filhos.
12. **Asserir o texto exato do `EXPLAIN`**: varia com a versão do SQLite (`SCAN TABLE x` × `SCAN x`).
13. **`allowMainThreadQueries()` numa factory compartilhada**: vira padrão do app inteiro.
14. **Flag de modo no `Application`** (`var isOptimizedMode`): inalcançável antes do `onCreate`; o processo morre a cada iteração.
15. **`CompilationMode.None` como medida padrão de startup** e **5 iterações**.
16. **TTFD com dados síncronos**: `ReportDrawnWhen` sem trabalho assíncrono é igual ao TTID.
17. **Ler `Mode.Sum` do `TraceSectionMetric` como contagem**, e usar a seção inexistente `Compose:recompose`.
18. **Microbenchmark de Compose que não recompõe**: chamar `measureRepeated` em volta de `setContent` não exercita recomposição. Para contar recomposições, use um teste de UI com `mainClock.autoAdvance = false` e `Recomposer.runningRecomposers` (ou Macrobenchmark com `TraceSectionMetric`).
19. **Tratar "`List` é instável" como causa de jank** depois do strong skipping. O que importa é identidade de instância.
20. **`remember(item.id)` para valor que depende de outros campos**: valor velho.
21. **`"%.2f".format(x)`** sem `Locale`: formata com o locale padrão (vírgula ou ponto conforme o aparelho) e aloca a cada chamada na composição.
22. **`derivedStateOf` para saída contínua**: só adiciona custo.
23. **Ler `State` fora do `onDrawBehind` dentro do `drawWithCache`**: invalida o cache por frame.
24. **Chamar dente de serra de leak.**
25. **`WeakReference` como "correção" de leak.**
26. **Misturar o leak com crescimento proposital de memória** no mesmo experimento.
27. **Versões misturadas de LeakCanary** (3.0-alpha × 2.14).
28. **WakeLock dentro de Worker**, polling dentro do Worker, `enqueue` não-único.
29. **Procurar o Energy Profiler**: foi substituído pelo **Power Profiler** e pelo **Background Task Inspector**.
30. **Single-flight em escopo sem `SupervisorJob`**, TTL com relógio do servidor, cookie de `traceAsync` = `hashCode`.
31. **Confundir `tracing-ktx` com `runtime-tracing`**: o primeiro é a API de `trace { }` (no 2.x, em `androidx.tracing:tracing`); o segundo (`androidx.compose.runtime:runtime-tracing`) faz os composables aparecerem no Perfetto.
32. **Números "de exemplo" apresentados como resultado.** Todo número deste projeto foi medido; todo número que você citar em entrevista precisa ter vindo de uma medição sua.
33. **Sabotagem que só custa na primeira vez.** Um experimento de startup que semeia o banco "se estiver vazio" ou grava sempre os mesmos valores em `commit()` (que não toca o disco sem mudanças) não custa nada da 2ª abertura em diante. Neste projeto isso escondeu ~200 ms.
34. **Confiar na métrica sem olhar o trace.** No emulador, o buffer do Perfetto transbordou com eventos da GPU emulada e perdeu o começo do processo: o `StartupTimingMetric` deixou de enxergar o `Application.onCreate` e mediu ~100 ms nos dois modos, enquanto `am start -W` mostrava 361 × 158 ms. Antes de concluir, confira que `bindApplication` e as suas seções estão no trace.
35. **Valor inicial de `StateFlow` "qualquer".** O `stateIn(…, inicial)` é renderizado no primeiro frame e executa efeitos. Neste projeto um inicial fixo no modo sabotado fazia o modo corrigido registrar o listener e vazar a `Activity`; o `LeakTest` pegou.

---

## 14. O que mudou em relação à proposta do Gemini

Resumo. A tabela completa, com arquivo e passo do guia onde cada correção aparece, está em `AndroidBenchmark/docs/arquitetura.md`.

| # | Proposta do PDF | Problema | Correção neste projeto |
|---|---|---|---|
| 1 | Versões antigas, `kotlinOptions`, plugin `kotlin-android` | Não compila no AGP 9 (Kotlin embutido) | AGP 9.5, Kotlin 2.5, catálogo de versões, sem `kotlin-android` |
| 2 | Build type "benchmark" manual | Redundante e divergente do release | Plugin `androidx.baselineprofile` cria `benchmarkRelease`/`nonMinifiedRelease` |
| 3 | `profiling.mode=StackSampling` "para contar alocações" | Não é o que faz | `allocationCount` já é padrão; modos de profiling explicados |
| 4 | `tracing-ktx` como "runtime tracing" | Confusão de artefatos | `androidx.tracing:tracing` + `compose runtime-tracing` |
| 5 | Variância por soma de quadrados + `coerceAtLeast` | Cancelamento catastrófico escondido | Welford deslizante + teste de estabilidade |
| 6 | Parser de layout fixo sem validação | Lixo silencioso | Single pass validado; ganho real veio de tirar o Regex |
| 7 | `Random()` sem semente; resultado não consumido | Medição irreprodutível/eliminável | `Random(42)`, `BlackHole.consume` |
| 8 | "Covering index"; N+1 comparado com índice só de um lado | Termo errado; variáveis misturadas | Índice composto; comparação justa; agregação SQL |
| 9 | `REPLACE`, `fallbackToDestructiveMigration`, `exportSchema=false`, main thread na factory | Perde dados; sem migração testável | `@Upsert`, schema exportado, main thread só no lab |
| 10 | `isOptimizedMode` no `Application`; `CompilationMode.None`; 5 iterações; TTFD síncrono | Inalcançável; medida errada | Flag de build; DEFAULT/None/Partial; 10 iterações; TTFD com dado assíncrono |
| 11 | `remember(item.id)`; `"%.2f".format`; relatório "List unstable" | Valor velho; locale; desatualizado pelo strong skipping | Mapeamento fora da composição; `NumberFormat` pt-BR; identidade de instância |
| 12 | `Mode.Sum` como contagem; `Compose:recompose`; microbenchmark de Compose | Métrica errada; seção inexistente; não recompõe | `Mode.Count`+`Mode.Sum`; `Recomposer:recompose`; `RecompositionCountTest` |
| 13 | Leak misturado com `memoryBlob`; `WeakReference`; dente de serra = leak | Diagnóstico errado | Leak isolado; `callbackFlow`/`awaitClose`; LeakCanary + `assertNoLeaks` |
| 14 | WakeLock no Worker; `setRequiresCharging` automático; Energy Profiler | Redundante; decisão de produto; ferramenta antiga | Worker enxuto, trabalho único, constraints; Power Profiler/Background Task Inspector |
| 15 | Single-flight com `Job` comum, TTL com relógio do servidor, cookie `hashCode`, `ConcurrentHashMap`+`Mutex` | Falha em cascata; TTL errado; fatias colidindo | `SupervisorJob`, relógio monotônico injetado, cookie único, um `Mutex` |
| 16 | Números de ganho "esperados" | Fabricados | Todos os números vêm de execução real (com a ressalva do emulador) |

---

## Referências

**Documento de origem**
- *Projeto JankyPulse de Performance Android* (proposta gerada pelo Gemini, PDF na raiz desta pasta)

**Documentação oficial**
- App performance (visão geral): https://developer.android.com/topic/performance/overview
- Android vitals: https://developer.android.com/topic/performance/vitals
- Inspecionar performance / métricas: https://developer.android.com/topic/performance/inspecting-overview
- Microbenchmark: https://developer.android.com/topic/performance/benchmarking/microbenchmark-overview
- Macrobenchmark: https://developer.android.com/topic/performance/benchmarking/macrobenchmark-overview
- Baseline Profiles: https://developer.android.com/topic/performance/baselineprofiles/overview
- App startup time: https://developer.android.com/topic/performance/vitals/launch-time
- App Startup library: https://developer.android.com/topic/libraries/app-startup
- Compose performance: https://developer.android.com/develop/ui/compose/performance
- Compose phases: https://developer.android.com/develop/ui/compose/phases
- Estabilidade e strong skipping: https://developer.android.com/develop/ui/compose/performance/stability
- Room: https://developer.android.com/training/data-storage/room
- JankStats: https://developer.android.com/topic/performance/jankstats
- WorkManager: https://developer.android.com/topic/libraries/architecture/workmanager
- Otimizar para Doze e App Standby: https://developer.android.com/training/monitoring-device-state/doze-standby
- Perfetto: https://perfetto.dev/docs/
- LeakCanary: https://square.github.io/leakcanary/
- SQLite query planner / EXPLAIN QUERY PLAN: https://www.sqlite.org/eqp.html
