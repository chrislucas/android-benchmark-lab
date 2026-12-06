# JankyPulse: guia passo a passo

> Laboratório hands-on de **performance Android**: você implementa cada problema duas vezes, a versão
> com o bug (`JANKY`) e a corrigida (`OPTIMIZED`), **mede** as duas com a ferramenta certa e só aceita
> a correção quando um número prova que ela funciona.
>
> **Antes de começar:** leia o [README](README.md) (como rodar) e a [arquitetura](docs/arquitetura.md)
> (por que o projeto tem esse formato). A teoria está em [../01_teoria.md](../01_teoria.md) e as
> perguntas de entrevista em [../02_perguntas_e_respostas.md](../02_perguntas_e_respostas.md).

## Como ler este guia

Cada passo tem o mesmo formato:

| Ícone | Seção | O que tem |
|---|---|---|
| 🎯 | Objetivo | O que você vai ter no fim do passo |
| 📚 | Conceito | O mínimo de teoria, com link para a seção completa |
| 🛠️ | Implementação | Arquivos a criar (caminho completo) e o código |
| ✅ | Como verificar | Teste, benchmark, ferramenta ou comportamento na tela |
| 💥 | Quebre de propósito | Um experimento que reproduz o problema ou uma variação dele |
| 🎤 | Entrevista | A pergunta que esse passo te prepara para responder |

Convenções:

- Caminhos começam na raiz do projeto `AndroidBenchmark/`. O pacote base é `com.br.androidbenchmark`;
  `…/` abrevia `src/main/kotlin/com/br/androidbenchmark/` do módulo indicado.
- Todo código deste guia foi compilado, testado e medido antes de ser copiado para cá. Os números são de
  um **emulador** (Pixel Tablet, API 33, Apple Silicon): servem para **comparar versões entre si**,
  nunca como valor absoluto. Anote os do seu aparelho na tabela do README.
- `<details>` esconde a solução dos exercícios. Tente antes de abrir.
- Os módulos, o catálogo de versões e os `build.gradle.kts` já estão prontos no esqueleto, com todas as
  dependências. Quando um passo depender de uma linha de build, ele aponta qual é e por quê.

## Mapa dos passos

| Parte | Passos | Ferramenta principal |
|---|---|---|
| I. Fundamentos | 0. Ambiente e esqueleto | Gradle, emulador × aparelho |
| II. CPU e memória (`:core:engine`) | 1. Volatilidade ingênua · 2. Welford e a armadilha numérica · 3. Parser | Microbenchmark, testes JVM |
| III. Banco (`:core:database`) | 4. Inserts e transações · 5. Índices e `EXPLAIN` · 6. N+1 · 7. Lab de banco no app | Microbenchmark, `EXPLAIN QUERY PLAN`, StrictMode |
| IV. Renderização (`:feature:dashboard`, `:feature:animation`) | 8. Dashboard sabotado · 9. Dashboard corrigido · 10. Scroll no Macrobenchmark · 11. Fases do Compose | Layout Inspector, `FrameTimingMetric`, `TraceSectionMetric` |
| V. Startup | 12. Cold start · 13. Baseline Profiles | `StartupTimingMetric`, Perfetto |
| VI. Memória, bateria, rede (`:feature:telemetry`) | 14. Vazamento · 15. WorkManager · 16. Requisições duplicadas | LeakCanary, Background Task Inspector, testes com tempo virtual |
| VII. Staff | 17. Bônus: Koin, App Startup, CI, produção | |

---

## Passo 0: ambiente e esqueleto

🎯 **Objetivo:** rodar o esqueleto, entender os módulos e preparar o aparelho para medir.

📚 **Conceito:** um benchmark é tão bom quanto o ambiente: build **release** (não `debuggable`),
aparelho com bateria e temperatura estáveis, uma variável por vez. Veja [teoria §2](../01_teoria.md#2-metodologia-medir--identificar--otimizar--validar) e o mapa de ferramentas
em [teoria §3](../01_teoria.md#3-mapa-de-ferramentas).

🛠️ **Implementação.** Nada a escrever ainda. Rode:

```bash
./gradlew :app:assembleDebug test        # o esqueleto compila e o teste "fumaça" passa
./gradlew :app:installDebug
```

Abra o app: a Home lista os cinco labs, cada um ainda com um placeholder que diz em que passo ele nasce.
Abra também a [arquitetura](docs/arquitetura.md) e localize no código:

1. `MainActivity.initialBackStack()`: lê os extras `lab` e `mode`. É assim que o Macrobenchmark vai abrir
   um lab direto no modo que ele quer medir.
2. `app/build.gradle.kts`: o campo `BuildConfig.JANKY_STARTUP` (passo 12) e o bloco
   `release { optimization { enable = true } }` (R8 ligado: medir sem R8 é medir outro app).
3. `benchmark/micro/build.gradle.kts`: `testBuildType = "release"` e `suppressErrors`.

> **Emulador ou aparelho?** O microbenchmark se recusa a rodar em emulador; liberamos com
> `suppressErrors = "EMULATOR,LOW-BATTERY"` para você poder estudar sem um aparelho. Os números de
> emulador servem para ver *direção e ordem de grandeza*. Para números que você vai levar para uma
> discussão de time, use um aparelho físico e, se ele tiver root, `./gradlew lockClocks`.

✅ **Como verificar:** `BUILD SUCCESSFUL`, `PerfModeTest` verde e a Home abrindo no emulador.

🎤 **Entrevista:** "Por que não medir em debug nem em emulador?" → [Q3](../02_perguntas_e_respostas.md#q3--por-que-não-medir-em-debugemulador-profileable).

---

## Passo 1: volatilidade ingênua e o primeiro microbenchmark

🎯 **Objetivo:** implementar a volatilidade móvel do jeito "óbvio" (o do PDF) e medir quanto ela custa
em tempo **e em alocações**.

📚 **Conceito:** um microbenchmark roda o mesmo bloco milhares de vezes, descarta o aquecimento (JIT)
e reporta mediana de tempo e `allocationCount`. `List<Double>` guarda **objetos** `java.lang.Double`
(boxing); `subList` + `map` + `sum` por janela fazem O(N·W) operações e ~W alocações por janela.
Veja [teoria §4](../01_teoria.md#4-microbenchmark) e [teoria §8](../01_teoria.md#8-cpu-e-memória).

🛠️ **Implementação.**

`core/engine/…/core/engine/math/MovingVolatility.kt`: crie o `object MovingVolatility` com a primeira
função (as outras duas chegam no passo 2):

```kotlin
/**
 * ❌ Versão ingênua (a do PDF).
 * - `List<Double>`: cada preço é um objeto `java.lang.Double` no heap (boxing).
 * - `subList` + `sum` + `map` por janela: O(N·W) de tempo e ~W alocações por janela.
 */
fun naive(prices: List<Double>, window: Int): List<Double> {
  if (window <= 0 || prices.size < window) return emptyList()
  val result = mutableListOf<Double>()
  for (i in 0..prices.size - window) {
    val slice = prices.subList(i, i + window)
    val mean = slice.sum() / window
    val variance = slice.map { (it - mean) * (it - mean) }.sum() / window
    result.add(sqrt(variance))
  }
  return result
}
```

Adicione o `package com.br.androidbenchmark.core.engine.math`, `import kotlin.math.sqrt` e envolva a função
em `object MovingVolatility { … }`.

`benchmark/micro/src/androidTest/kotlin/com/br/androidbenchmark/benchmark/micro/VolatilityBenchmark.kt`:
o arquivo completo. Os testes `slidingSumOfSquares()` e `slidingWelford()` só compilam depois do passo 2:
deixe-os comentados por enquanto.

```kotlin
package com.br.androidbenchmark.benchmark.micro

import androidx.benchmark.BlackHole
import androidx.benchmark.junit4.BenchmarkRule
import androidx.benchmark.junit4.measureRepeated
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.br.androidbenchmark.core.engine.math.MovingVolatility
import kotlin.random.Random
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class VolatilityBenchmark {

  @get:Rule
  val benchmarkRule = BenchmarkRule()

  // Entrada criada FORA do measureRepeated (não é o que queremos medir) e com semente fixa (reprodutível).
  private val random = Random(42)
  private val boxed: List<Double> = List(5_000) { 100.0 + random.nextDouble(-5.0, 5.0) }
  private val primitive: DoubleArray = boxed.toDoubleArray()
  private val window = 200

  @Test
  fun naive() = benchmarkRule.measureRepeated {
    // BlackHole: "usa" o resultado para o compilador não poder descartar a chamada como código morto.
    BlackHole.consume(MovingVolatility.naive(boxed, window))
  }

  @Test
  fun slidingSumOfSquares() = benchmarkRule.measureRepeated {
    BlackHole.consume(MovingVolatility.slidingSumOfSquares(primitive, window))
  }

  @Test
  fun slidingWelford() = benchmarkRule.measureRepeated {
    BlackHole.consume(MovingVolatility.sliding(primitive, window))
  }
}
```

Três detalhes que diferenciam um benchmark correto de um enganoso:

1. **A entrada é criada fora do `measureRepeated`.** Senão você mede `List(5_000) { … }` junto.
2. **`Random(42)`**: semente fixa, os mesmos dados em toda execução e em todo aparelho.
3. **`BlackHole.consume(resultado)`**: sem ele, o compilador pode provar que o resultado não é usado e
   apagar a chamada. Você mediria "nada" muito rápido.

✅ **Como verificar:**

```bash
./gradlew :benchmark:micro:connectedReleaseAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=com.br.androidbenchmark.benchmark.micro.VolatilityBenchmark
```

O resultado sai no console e em
`benchmark/micro/build/outputs/connected_android_test_additional_output/…/*benchmarkData.json`.
No emulador de referência: **`naive` ≈ 20.100 µs e ≈ 994.000 alocações por execução**
(5.000 preços, janela 200). Guarde esse número: ele é o "antes".

💥 **Quebre de propósito:** apague o `BlackHole.consume` e meça de novo. Depois mova a criação de
`boxed` para dentro do `measureRepeated`. Nos dois casos o número muda, e nenhum dos dois mede o que você
queria.

🎤 **Entrevista:** "Micro ou Macrobenchmark?" → [Q2](../02_perguntas_e_respostas.md#q2--micro--macrobenchmark); "Como garantir que o benchmark mede o que você
acha?" → [Q4](../02_perguntas_e_respostas.md#q4--como-garantir-que-o-benchmark-mede-o-que-você-acha); "Por que boxing pesa?" → [Q5](../02_perguntas_e_respostas.md#q5--boxing-e-gc).

---

## Passo 2: O(N) com Welford, e a armadilha numérica do PDF

🎯 **Objetivo:** levar a volatilidade de O(N·W) para O(N) com zero boxing, e descobrir por que a
otimização proposta no PDF **dá resultados errados** para dados reais.

📚 **Conceito:** janela deslizante: ao andar uma posição, só um preço sai e um entra. O PDF mantém
`Σx` e `Σx²` e calcula `Var = E[x²] − E[x]²`. Com preços na casa de 130.000 e variação de centavos, os
dois termos são números enormes e quase iguais: a subtração perde quase todos os dígitos significativos
(**cancelamento catastrófico**). O algoritmo de **Welford** mantém a média e `M2 = Σ(x − média)²`, que
nunca são gigantes. Veja [teoria §8](../01_teoria.md#8-cpu-e-memória).

🛠️ **Implementação.** Acrescente ao `MovingVolatility` as duas versões O(N):

```kotlin
/**
 * ⚠️ "Otimização" do PDF: O(N), `DoubleArray`, uma alocação. Rápida e... errada para certos dados.
 * Var = E[x²] − E[x]² subtrai dois números enormes e quase iguais: cancelamento catastrófico.
 * O `coerceAtLeast(0.0)` esconde o sintoma (variância negativa!) em vez de resolver a causa.
 */
fun slidingSumOfSquares(prices: DoubleArray, window: Int): DoubleArray {
  val n = prices.size
  if (window <= 0 || n < window) return DoubleArray(0)
  val out = DoubleArray(n - window + 1)
  var sum = 0.0
  var sumSq = 0.0
  for (i in 0 until window) {
    sum += prices[i]
    sumSq += prices[i] * prices[i]
  }
  out[0] = stdDev(sum, sumSq, window)
  for (i in 1 until out.size) {
    val leaving = prices[i - 1]
    val entering = prices[i + window - 1]
    sum += entering - leaving
    sumSq += entering * entering - leaving * leaving
    out[i] = stdDev(sum, sumSq, window)
  }
  return out
}

private fun stdDev(sum: Double, sumSq: Double, window: Int): Double {
  val mean = sum / window
  return sqrt((sumSq / window - mean * mean).coerceAtLeast(0.0))
}
```

```kotlin
/**
 * ✅ O(N), uma alocação (o array de saída), sem boxing e numericamente estável.
 *
 * Welford para janela deslizante: em vez de somar x², mantém a média e M2 = Σ(x − média)².
 * Trocar `saindo` por `entrando` atualiza os dois em O(1) sem subtrair números gigantes:
 *   média' = média + (entrando − saindo) / W
 *   M2'    = M2 + (entrando − saindo) · (entrando − média' + saindo − média)
 */
fun sliding(prices: DoubleArray, window: Int): DoubleArray {
  val n = prices.size
  if (window <= 0 || n < window) return DoubleArray(0)
  val out = DoubleArray(n - window + 1)

  // Primeira janela: Welford clássico, um elemento por vez.
  var mean = 0.0
  var m2 = 0.0
  for (i in 0 until window) {
    val x = prices[i]
    val delta = x - mean
    mean += delta / (i + 1)
    m2 += delta * (x - mean)
  }
  out[0] = sqrt((m2 / window).coerceAtLeast(0.0)) // aqui o coerce só absorve -1e-17, não um bug

  for (i in 1 until out.size) {
    val leaving = prices[i - 1]
    val entering = prices[i + window - 1]
    val oldMean = mean
    mean += (entering - leaving) / window
    m2 += (entering - leaving) * (entering - mean + leaving - oldMean)
    out[i] = sqrt((m2 / window).coerceAtLeast(0.0))
  }
  return out
}
```

Agora o teste que **prova** que as três versões calculam a mesma coisa, e o que mostra que uma delas não
calcula. `core/engine/src/test/kotlin/com/br/androidbenchmark/core/engine/math/MovingVolatilityTest.kt`:

```kotlin
package com.br.androidbenchmark.core.engine.math

import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MovingVolatilityTest {

  /** Referência "de livro": duas passadas por janela. Lenta, mas o padrão-ouro de precisão. */
  private fun twoPass(prices: DoubleArray, window: Int): DoubleArray =
    DoubleArray(prices.size - window + 1) { i ->
      var mean = 0.0
      for (j in i until i + window) mean += prices[j]
      mean /= window
      var m2 = 0.0
      for (j in i until i + window) m2 += (prices[j] - mean) * (prices[j] - mean)
      sqrt(m2 / window)
    }

  private fun prices(n: Int, base: Double, noise: Double, seed: Int = 42): DoubleArray {
    val random = Random(seed) // semente fixa: o mesmo teste falha (ou passa) sempre do mesmo jeito
    return DoubleArray(n) { base + random.nextDouble(-noise, noise) }
  }

  @Test
  fun `as tres versoes concordam com precos comuns`() {
    val p = prices(n = 2_000, base = 38.0, noise = 2.0)
    val expected = twoPass(p, 30)
    assertArrayEquals(expected, MovingVolatility.naive(p.toList(), 30).toDoubleArray(), 1e-9)
    assertArrayEquals(expected, MovingVolatility.slidingSumOfSquares(p, 30), 1e-6)
    assertArrayEquals(expected, MovingVolatility.sliding(p, 30), 1e-9)
  }

  @Test
  fun `bordas - janela invalida ou maior que a serie`() {
    assertEquals(0, MovingVolatility.sliding(DoubleArray(3), 4).size)
    assertEquals(0, MovingVolatility.sliding(DoubleArray(3), 0).size)
    assertArrayEquals(doubleArrayOf(0.0, 0.0), MovingVolatility.sliding(doubleArrayOf(5.0, 5.0, 5.0), 2), 0.0)
  }

  /**
   * Índice em pontos (ex.: 130.000) oscilando centavos: o caso real de um ticker de índice.
   * A soma de quadrados perde todos os dígitos significativos; Welford não.
   */
  @Test
  fun `soma de quadrados sofre cancelamento catastrofico e Welford nao`() {
    val p = prices(n = 5_000, base = 130_000.0, noise = 0.01)
    val expected = twoPass(p, 50)

    val welford = MovingVolatility.sliding(p, 50)
    val sumSq = MovingVolatility.slidingSumOfSquares(p, 50)

    val welfordError = expected.indices.maxOf { abs(welford[it] - expected[it]) / expected[it] }
    val sumSqError = expected.indices.maxOf { abs(sumSq[it] - expected[it]) / expected[it] }

    assertTrue("Welford: erro relativo $welfordError", welfordError < 1e-6)
    println("erro relativo máximo: Welford=$welfordError, soma de quadrados=$sumSqError")
    assertTrue("Soma de quadrados deveria errar feio, errou só $sumSqError", sumSqError > 0.1)
  }
}
```

Descomente `slidingSumOfSquares()` e `slidingWelford()` no `VolatilityBenchmark` do passo 1.

✅ **Como verificar:**

```bash
./gradlew :core:engine:test      # JVM, segundos
./gradlew :benchmark:micro:connectedReleaseAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=com.br.androidbenchmark.benchmark.micro.VolatilityBenchmark
```

| Versão | Tempo (emulador) | Alocações | Correta? |
|---|---:|---:|---|
| `naive` (List, O(N·W)) | ≈ 20.100 µs | ≈ 994.000 | sim |
| `slidingSumOfSquares` (PDF) | ≈ 11,0 µs | 1 | **não**: erro de ~200% no teste de estabilidade |
| `sliding` (Welford) | ≈ 11,8 µs | 1 | sim (erro < 1e-6) |

**~1.700× mais rápida** e a única alocação é o array de saída. Repare que Welford custa praticamente o
mesmo que a versão errada: a correção numérica saiu de graça. Essa é a lição: *a otimização rápida e
errada é pior que a lenta e certa*, e só um teste com dados realistas (preço alto, variação pequena)
mostra a diferença. Com dados "bonitos" (base 100, ruído 5) as duas passam.

💥 **Quebre de propósito:** no teste de estabilidade, troque `noise = 0.01` por `noise = 5.0`: o erro da
soma de quadrados some. Agora troque `base = 130_000.0` por `base = 1e9`. Quanto o erro cresce? Por quê
o `coerceAtLeast(0.0)` da versão do PDF é um sintoma, não uma correção?

🎤 **Entrevista:** "Uma versão O(N) sempre ganha?" → [Q6](../02_perguntas_e_respostas.md#q6--on-sempre-ganha-welford).

---

## Passo 3: o parser, ou "meça antes de ser esperto"

🎯 **Objetivo:** comparar quatro parsers do mesmo formato (`SYM:PETR4|PRC:38.45|VOL:15000|TS:…`) e
aprender que o maior ganho vem da mudança **mais simples**, e que a versão "mais rápida" do PDF é
perigosa.

📚 **Conceito:** compilar um `Regex` constrói um autômato; fazer isso **por linha** domina o custo.
`String.split(Char)` do Kotlin é literal (não usa Regex). Um parser de "layout fixo" que lê por posição é
rápido porque **não valida nada**. Veja [teoria §8](../01_teoria.md#8-cpu-e-memória).

🛠️ **Implementação.**

`core/engine/…/core/engine/parser/MarketTick.kt`:

```kotlin
package com.br.androidbenchmark.core.engine.parser

/** Um negócio do feed de mercado. Formato de linha: `SYM:PETR4|PRC:38.45|VOL:15000|TS:1729590000`. */
data class MarketTick(
  val symbol: String,
  val price: Double,
  val volume: Long,
  val timestamp: Long,
)

/** Linha que não respeita o formato. Falhar alto é melhor do que devolver um preço inventado. */
class MalformedTickException(line: String, reason: String) :
  IllegalArgumentException("Tick inválido ($reason): \"$line\"")
```

`core/engine/…/core/engine/parser/TickParser.kt` (as quatro versões; leia os comentários de cada uma):

```kotlin
package com.br.androidbenchmark.core.engine.parser

/**
 * Quatro parsers para o mesmo formato. O objetivo do lab é MEDIR antes de reescrever:
 * o maior ganho costuma vir da mudança mais simples (tirar o Regex do loop), não da mais esperta.
 */
object TickParser {

  /** ❌ Versão do PDF: compila dois Regex POR LINHA e cria List<String> + Strings para cada campo. */
  fun parseNaive(lines: List<String>): List<MarketTick> = lines.map { line ->
    val pipe = Regex("\\|") // compilar um Regex constrói um autômato: caro, e aqui é refeito por linha
    val colon = Regex(":")
    var symbol = ""
    var price = 0.0
    var volume = 0L
    var timestamp = 0L
    for (part in line.split(pipe)) {
      val kv = part.split(colon)
      when (kv[0]) {
        "SYM" -> symbol = kv[1]
        "PRC" -> price = kv[1].toDouble()
        "VOL" -> volume = kv[1].toLong()
        "TS" -> timestamp = kv[1].toLong()
      }
    }
    MarketTick(symbol, price, volume, timestamp)
  }

  /**
   * ✅ Primeiro passo (o que eu faria num code review): sem Regex. `split(Char)` do Kotlin é literal.
   * Ainda aloca uma lista e substrings por linha, mas valida campos, aceita qualquer ordem
   * e é óbvio de ler. Meça: talvez isso já baste.
   */
  fun parseIdiomatic(lines: List<String>): List<MarketTick> {
    val out = ArrayList<MarketTick>(lines.size)
    for (line in lines) {
      var symbol: String? = null
      var price = Double.NaN
      var volume = -1L
      var timestamp = -1L
      for (field in line.split('|')) {
        val sep = field.indexOf(':')
        if (sep <= 0) throw MalformedTickException(line, "campo sem ':'")
        val value = field.substring(sep + 1)
        when (field.substring(0, sep)) {
          "SYM" -> symbol = value
          "PRC" -> price = value.toDoubleOrNull() ?: throw MalformedTickException(line, "PRC")
          "VOL" -> volume = value.toLongOrNull() ?: throw MalformedTickException(line, "VOL")
          "TS" -> timestamp = value.toLongOrNull() ?: throw MalformedTickException(line, "TS")
        }
      }
      if (symbol.isNullOrEmpty() || price.isNaN() || volume < 0 || timestamp < 0) {
        throw MalformedTickException(line, "campo obrigatório ausente")
      }
      out.add(MarketTick(symbol, price, volume, timestamp))
    }
    return out
  }

  /**
   * ❌ "Otimizada" do PDF: posições fixas e dígitos sem validação.
   * Rápida, mas assume a ORDEM dos campos e que todo caractere é dígito: com `VOL:1a0` ou campos
   * reordenados devolve lixo silenciosamente. Em finanças, lixo silencioso é pior que crash.
   */
  fun parseFixedLayoutUnsafe(lines: List<String>): List<MarketTick> {
    val out = ArrayList<MarketTick>(lines.size)
    for (line in lines) {
      val p1 = line.indexOf('|')
      val p2 = line.indexOf('|', p1 + 1)
      val p3 = line.indexOf('|', p2 + 1)
      val symbol = line.substring(4, p1)
      val price = line.substring(p1 + 5, p2).toDouble()
      val volume = digitsUnchecked(line, p2 + 5, p3)
      val ts = digitsUnchecked(line, p3 + 4, line.length)
      out.add(MarketTick(symbol, price, volume, ts))
    }
    return out
  }

  private fun digitsUnchecked(s: CharSequence, start: Int, end: Int): Long {
    var r = 0L
    for (i in start until end) r = r * 10 + (s[i] - '0')
    return r
  }

  /**
   * ✅ Varredura única por índices, SEM perder a correção: qualquer ordem de campos,
   * números validados, overflow detectado. Só aloca o que o modelo exige
   * (o símbolo e o texto do preço: parsear Double à mão é um poço de bugs de arredondamento).
   */
  fun parseSinglePass(lines: List<String>): List<MarketTick> {
    val out = ArrayList<MarketTick>(lines.size)
    for (line in lines) out.add(parseLine(line))
    return out
  }

  private fun parseLine(line: String): MarketTick {
    var symbol: String? = null
    var price = Double.NaN
    var volume = -1L
    var timestamp = -1L
    var start = 0
    while (start < line.length) {
      var end = line.indexOf('|', start)
      if (end == -1) end = line.length
      val sep = line.indexOf(':', start)
      if (sep == -1 || sep >= end) throw MalformedTickException(line, "campo sem ':'")
      val valueStart = sep + 1
      when {
        line.isKey(start, sep, "SYM") -> symbol = line.substring(valueStart, end)
        line.isKey(start, sep, "PRC") ->
          price = line.substring(valueStart, end).toDoubleOrNull() ?: throw MalformedTickException(line, "PRC")
        line.isKey(start, sep, "VOL") -> volume = parseNonNegativeLong(line, valueStart, end)
        line.isKey(start, sep, "TS") -> timestamp = parseNonNegativeLong(line, valueStart, end)
      }
      start = end + 1
    }
    if (symbol.isNullOrEmpty() || price.isNaN() || volume < 0 || timestamp < 0) {
      throw MalformedTickException(line, "campo obrigatório ausente")
    }
    return MarketTick(symbol, price, volume, timestamp)
  }

  private fun String.isKey(start: Int, end: Int, key: String): Boolean =
    end - start == key.length && regionMatches(start, key, 0, key.length)

  private fun parseNonNegativeLong(s: String, start: Int, end: Int): Long {
    if (start == end) throw MalformedTickException(s, "número vazio")
    var result = 0L
    for (i in start until end) {
      val digit = s[i] - '0'
      if (digit !in 0..9) throw MalformedTickException(s, "dígito inválido '${s[i]}'")
      if (result > (Long.MAX_VALUE - digit) / 10) throw MalformedTickException(s, "overflow")
      result = result * 10 + digit
    }
    return result
  }
}
```

`core/engine/src/test/kotlin/com/br/androidbenchmark/core/engine/parser/TickParserTest.kt`:

```kotlin
package com.br.androidbenchmark.core.engine.parser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class TickParserTest {

  private val lines = List(200) { i -> "SYM:VALE${i % 7}|PRC:${60.15 + i % 10}|VOL:${10_000 + i}|TS:${1_729_590_000L + i}" }

  @Test
  fun `todas as versoes concordam com entrada valida`() {
    val expected = TickParser.parseNaive(lines)
    assertEquals(expected, TickParser.parseIdiomatic(lines))
    assertEquals(expected, TickParser.parseFixedLayoutUnsafe(lines))
    assertEquals(expected, TickParser.parseSinglePass(lines))
  }

  @Test
  fun `campos em outra ordem - as versoes corretas aceitam`() {
    val reordered = listOf("TS:1|VOL:2|PRC:3.5|SYM:ITUB4")
    val expected = listOf(MarketTick("ITUB4", 3.5, 2, 1))
    assertEquals(expected, TickParser.parseIdiomatic(reordered))
    assertEquals(expected, TickParser.parseSinglePass(reordered))
  }

  @Test
  fun `versao de layout fixo devolve lixo silencioso com digito invalido`() {
    val corrupted = listOf("SYM:PETR4|PRC:38.45|VOL:1a0|TS:1729590000")
    val tick = TickParser.parseFixedLayoutUnsafe(corrupted).single()
    // 'a' - '0' = 49: o "volume" vira 1·100 + 49·10 + 0 = 590. Nenhum erro, só um número inventado.
    assertEquals(590L, tick.volume)
    assertNotEquals(100L, tick.volume)
  }

  @Test
  fun `versoes corretas falham alto com digito invalido`() {
    val corrupted = listOf("SYM:PETR4|PRC:38.45|VOL:1a0|TS:1729590000")
    assertThrows(MalformedTickException::class.java) { TickParser.parseIdiomatic(corrupted) }
    assertThrows(MalformedTickException::class.java) { TickParser.parseSinglePass(corrupted) }
  }

  @Test
  fun `overflow e campo ausente sao detectados`() {
    assertThrows(MalformedTickException::class.java) {
      TickParser.parseSinglePass(listOf("SYM:X|PRC:1|VOL:99999999999999999999|TS:1"))
    }
    assertThrows(MalformedTickException::class.java) {
      TickParser.parseSinglePass(listOf("SYM:X|PRC:1|VOL:1"))
    }
  }
}
```

`benchmark/micro/…/benchmark/micro/TickParserBenchmark.kt` (em `src/androidTest`):

```kotlin
package com.br.androidbenchmark.benchmark.micro

import androidx.benchmark.BlackHole
import androidx.benchmark.junit4.BenchmarkRule
import androidx.benchmark.junit4.measureRepeated
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.br.androidbenchmark.core.engine.parser.TickParser
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TickParserBenchmark {

  @get:Rule
  val benchmarkRule = BenchmarkRule()

  private val batch: List<String> = List(1_000) { i ->
    "SYM:VALE3|PRC:${60.15 + i % 10}|VOL:${10_000 + i}|TS:${1_729_590_000L + i}"
  }

  @Test
  fun naive() = benchmarkRule.measureRepeated { BlackHole.consume(TickParser.parseNaive(batch)) }

  @Test
  fun idiomatic() = benchmarkRule.measureRepeated { BlackHole.consume(TickParser.parseIdiomatic(batch)) }

  @Test
  fun fixedLayoutUnsafe() = benchmarkRule.measureRepeated { BlackHole.consume(TickParser.parseFixedLayoutUnsafe(batch)) }

  @Test
  fun singlePass() = benchmarkRule.measureRepeated { BlackHole.consume(TickParser.parseSinglePass(batch)) }
}
```

✅ **Como verificar:** `./gradlew :core:engine:test` e o microbenchmark da classe `TickParserBenchmark`.
1.000 linhas, emulador:

| Parser | Tempo | Alocações | Valida entrada? |
|---|---:|---:|---|
| `parseNaive` (Regex por linha, PDF "antes") | ≈ 8.570 µs | ≈ 68.000 | parcial |
| `parseIdiomatic` (`split('|')`) | ≈ 530 µs | ≈ 24.000 | sim |
| `parseSinglePass` (`indexOf`, sem substrings intermediárias) | ≈ 195 µs | ≈ 6.000 | sim |
| `parseFixedLayoutUnsafe` (PDF "depois") | ≈ 115 µs | ≈ 5.000 | **não**: `VOL:1a0` vira 590 |

Leia a tabela como um revisor: **tirar o Regex do loop dá 16×** com o código mais legível de todos.
O single-pass dá mais 2,7× com código mais difícil, e só vale se o profiler mostrar que o parser
ainda importa. O de layout fixo ganha mais 1,7× **corrompendo dados em silêncio**: num app de
investimentos, um volume errado exibido ao usuário é um incidente, não uma otimização.

💥 **Quebre de propósito:** mande para os quatro parsers uma linha com os campos em outra ordem
(`TS:…|SYM:…|…`). Qual quebra? Qual devolve lixo sem lançar exceção?

🎤 **Entrevista:** "Um colega reescreveu o parser para ser 70× mais rápido. Você aprova?" → [Q7](../02_perguntas_e_respostas.md#q7--otimização-esperta-de-parser).

---

## Passo 4: banco de dados, inserts e transações

🎯 **Objetivo:** criar o banco Room do laboratório e medir o custo de inserir **sem** transação.

📚 **Conceito:** no SQLite, cada statement fora de uma transação explícita é **uma transação própria**:
abre o journal, escreve, faz `fsync` e fecha. 500 inserts soltos = 500 commits em disco. Envolver o lote
em **uma** transação faz um único commit. Veja [teoria §9](../01_teoria.md#9-banco-de-dados).

🛠️ **Implementação.**

`core/database/…/core/database/entity/Entities.kt`: duas tabelas de trades **idênticas**, uma sem índice
e outra com índice composto (o passo 5 compara as duas), e os tipos de leitura do passo 6:

```kotlin
package com.br.androidbenchmark.core.database.entity

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Relation

@Entity(tableName = "assets")
data class AssetEntity(
  @PrimaryKey val symbol: String,
  val name: String,
  val sector: String,
)

/**
 * ❌ Histórico SEM índice. `WHERE assetSymbol = ? ... ORDER BY timestamp DESC` vira
 * SCAN (lê a tabela inteira) + USE TEMP B-TREE FOR ORDER BY (ordena o resultado à parte).
 */
@Entity(tableName = "trades_unindexed")
data class UnindexedTradeEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val assetSymbol: String,
  val price: Double,
  val quantity: Int,
  val timestamp: Long,
)

/**
 * ✅ Mesmo conteúdo, com índice COMPOSTO (assetSymbol, timestamp).
 * - Igualdade na 1ª coluna + faixa na 2ª: SEARCH ... USING INDEX (assetSymbol=? AND timestamp>?).
 * - O índice já está ordenado por timestamp dentro de cada símbolo: o ORDER BY sai de graça.
 * - Não é um índice "covering" (o PDF erra o nome): SELECT * ainda busca a linha na tabela.
 * - A chave estrangeira usa o mesmo índice (assetSymbol é o prefixo), então o Room não reclama.
 */
@Entity(
  tableName = "trades",
  foreignKeys = [
    ForeignKey(
      entity = AssetEntity::class,
      parentColumns = ["symbol"],
      childColumns = ["assetSymbol"],
      onDelete = ForeignKey.CASCADE,
    ),
  ],
  indices = [Index(value = ["assetSymbol", "timestamp"])],
)
data class TradeEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val assetSymbol: String,
  val price: Double,
  val quantity: Int,
  val timestamp: Long,
)

/** Ativo + seus negócios. Com @Relation o Room faz 2 consultas no total (assets + trades IN (...)). */
data class AssetWithTrades(
  @Embedded val asset: AssetEntity,
  @Relation(parentColumn = "symbol", entityColumn = "assetSymbol")
  val trades: List<TradeEntity>,
)

/** Só o que a tela mostra, agregado pelo SQLite: 1 consulta, 1 linha por ativo. */
data class PortfolioSummaryRow(
  val symbol: String,
  val name: String,
  val tradeCount: Int,
  val notional: Double,
)
```

`core/database/…/core/database/dao/TradeDao.kt`:

```kotlin
package com.br.androidbenchmark.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import com.br.androidbenchmark.core.database.entity.AssetEntity
import com.br.androidbenchmark.core.database.entity.AssetWithTrades
import com.br.androidbenchmark.core.database.entity.PortfolioSummaryRow
import com.br.androidbenchmark.core.database.entity.TradeEntity
import com.br.androidbenchmark.core.database.entity.UnindexedTradeEntity

/**
 * DAO BLOQUEANTE de propósito: o Microbenchmark mede a chamada na thread do teste e o lab
 * de portfólio decide em QUAL thread chamar. No app de verdade você usaria `suspend` / `Flow`
 * e o Room escolheria a thread por você.
 */
@Dao
interface TradeDao {

  /** @Upsert em vez de @Insert(REPLACE): REPLACE é DELETE + INSERT (dispara CASCADE e troca o rowid). */
  @Upsert
  fun upsertAssets(assets: List<AssetEntity>)

  /** Uma linha = uma transação implícita (BEGIN … COMMIT) = um commit no journal. */
  @Insert
  fun insert(trade: TradeEntity): Long

  /** ❌ N commits: cada insert(...) é sua própria transação. */
  fun insertOneByOne(trades: List<TradeEntity>) {
    for (trade in trades) insert(trade)
  }

  /** ✅ O Room envolve a lista numa única transação e reaproveita o mesmo statement compilado. */
  @Insert
  fun insertAll(trades: List<TradeEntity>)

  @Insert
  fun insertAllUnindexed(trades: List<UnindexedTradeEntity>)

  @Query(
    """
    SELECT * FROM trades_unindexed
    WHERE assetSymbol = :symbol AND timestamp >= :minTimestamp
    ORDER BY timestamp DESC
    LIMIT 50
    """,
  )
  fun recentTradesUnindexed(symbol: String, minTimestamp: Long): List<UnindexedTradeEntity>

  @Query(
    """
    SELECT * FROM trades
    WHERE assetSymbol = :symbol AND timestamp >= :minTimestamp
    ORDER BY timestamp DESC
    LIMIT 50
    """,
  )
  fun recentTrades(symbol: String, minTimestamp: Long): List<TradeEntity>

  @Query("SELECT * FROM assets ORDER BY symbol")
  fun assets(): List<AssetEntity>

  @Query("SELECT * FROM trades WHERE assetSymbol = :symbol")
  fun tradesOf(symbol: String): List<TradeEntity>

  /** ❌ 1 consulta para os ativos + 1 por ativo. 50 ativos = 51 consultas, 51 cursores. */
  fun portfolioNPlusOne(): Map<AssetEntity, List<TradeEntity>> =
    assets().associateWith { tradesOf(it.symbol) }

  /** ✅ 2 consultas. @Transaction garante que as duas leem o MESMO estado do banco. */
  @Transaction
  @Query("SELECT * FROM assets ORDER BY symbol")
  fun portfolioWithRelation(): List<AssetWithTrades>

  /** ✅✅ Se a tela só mostra totais, não carregue 10.000 linhas: agregue no SQLite. */
  @Query(
    """
    SELECT a.symbol AS symbol, a.name AS name,
           COUNT(t.id) AS tradeCount,
           COALESCE(SUM(t.price * t.quantity), 0) AS notional
    FROM assets a LEFT JOIN trades t ON t.assetSymbol = a.symbol
    GROUP BY a.symbol
    ORDER BY a.symbol
    """,
  )
  fun portfolioSummary(): List<PortfolioSummaryRow>

  @Query("SELECT COUNT(*) FROM trades")
  fun countTrades(): Int

  @Query("DELETE FROM trades")
  fun clearTrades()

  @Query("DELETE FROM trades_unindexed")
  fun clearUnindexedTrades()
}
```

`core/database/…/core/database/PulseDatabase.kt`:

```kotlin
package com.br.androidbenchmark.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import com.br.androidbenchmark.core.database.dao.TradeDao
import com.br.androidbenchmark.core.database.entity.AssetEntity
import com.br.androidbenchmark.core.database.entity.TradeEntity
import com.br.androidbenchmark.core.database.entity.UnindexedTradeEntity

@Database(
  entities = [AssetEntity::class, TradeEntity::class, UnindexedTradeEntity::class],
  version = 1,
  exportSchema = true,
)
abstract class PulseDatabase : RoomDatabase() {

  abstract fun tradeDao(): TradeDao

  companion object {
    const val NAME = "pulse.db"

    /**
     * `build()` NÃO abre o arquivo: o SQLite só é aberto na primeira consulta.
     * O custo de startup do Room está em QUANDO você faz a primeira consulta, não em criar o objeto.
     *
     * @param allowMainThreadQueries só o lab de portfólio passa `true`, para conseguir
     *   reproduzir o bug. Em produção, nunca: o Room lança exceção justamente para te proteger.
     */
    fun build(
      context: Context,
      name: String? = NAME,
      allowMainThreadQueries: Boolean = false,
    ): PulseDatabase {
      val builder = if (name == null) {
        Room.inMemoryDatabaseBuilder(context, PulseDatabase::class.java)
      } else {
        Room.databaseBuilder(context, PulseDatabase::class.java, name)
      }
      if (allowMainThreadQueries) builder.allowMainThreadQueries()
      return builder.build()
    }
  }
}
```

`core/database/…/core/database/SeedData.kt` (dados determinísticos, os mesmos em todo teste):

```kotlin
package com.br.androidbenchmark.core.database

import com.br.androidbenchmark.core.database.entity.AssetEntity
import com.br.androidbenchmark.core.database.entity.TradeEntity
import com.br.androidbenchmark.core.database.entity.UnindexedTradeEntity

/** Dados determinísticos (sem Random) para que benchmarks e testes vejam sempre o mesmo banco. */
object SeedData {
  const val ASSET_COUNT = 50
  const val BASE_TIMESTAMP = 1_700_000_000L

  val symbols: List<String> = List(ASSET_COUNT) { "TICK${it + 1}" }

  fun assets(): List<AssetEntity> = symbols.map { AssetEntity(it, "Empresa $it", "Financeiro") }

  fun trades(count: Int): List<TradeEntity> = List(count) { i ->
    TradeEntity(
      assetSymbol = symbols[i % ASSET_COUNT],
      price = 10.0 + i % 100,
      quantity = 1 + i % 10,
      timestamp = BASE_TIMESTAMP + i,
    )
  }

  fun unindexedTrades(count: Int): List<UnindexedTradeEntity> = trades(count).map {
    UnindexedTradeEntity(assetSymbol = it.assetSymbol, price = it.price, quantity = it.quantity, timestamp = it.timestamp)
  }
}
```

O microbenchmark de banco. `benchmark/micro/…/benchmark/micro/DatabaseBenchmark.kt` (em `src/androidTest`).
Ele já traz os testes dos passos 5 e 6; rode só os de escrita por enquanto:

```kotlin
package com.br.androidbenchmark.benchmark.micro

import android.content.Context
import androidx.benchmark.BlackHole
import androidx.benchmark.junit4.BenchmarkRule
import androidx.benchmark.junit4.measureRepeated
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.br.androidbenchmark.core.database.PulseDatabase
import com.br.androidbenchmark.core.database.SeedData
import com.br.androidbenchmark.core.database.dao.TradeDao
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DatabaseBenchmark {

  @get:Rule
  val benchmarkRule = BenchmarkRule()

  private val context: Context = ApplicationProvider.getApplicationContext()
  private lateinit var db: PulseDatabase
  private lateinit var dao: TradeDao

  private val writeBatch = SeedData.trades(500)

  @Before
  fun setUp() {
    context.deleteDatabase(DB_NAME)
    // Banco EM DISCO: queremos o custo real de journal/commit. Em memória, o problema some.
    db = PulseDatabase.build(context, DB_NAME, allowMainThreadQueries = true)
    dao = db.tradeDao()
    dao.upsertAssets(SeedData.assets())
    // As DUAS tabelas recebem o mesmo conteúdo: a única variável entre os testes é o índice.
    dao.insertAll(SeedData.trades(SEED_ROWS))
    dao.insertAllUnindexed(SeedData.unindexedTrades(SEED_ROWS))
  }

  @After
  fun tearDown() {
    db.close()
    context.deleteDatabase(DB_NAME)
  }

  @Test
  fun insert500_oneTransactionPerRow() = benchmarkRule.measureRepeated {
    runWithMeasurementDisabled { dao.clearTrades() } // preparar não entra na conta
    dao.insertOneByOne(writeBatch)
  }

  @Test
  fun insert500_singleTransaction() = benchmarkRule.measureRepeated {
    runWithMeasurementDisabled { dao.clearTrades() }
    dao.insertAll(writeBatch)
  }

  @Test
  fun recentTrades_noIndex() = benchmarkRule.measureRepeated {
    BlackHole.consume(dao.recentTradesUnindexed("TICK25", SeedData.BASE_TIMESTAMP + 5_000))
  }

  @Test
  fun recentTrades_compositeIndex() = benchmarkRule.measureRepeated {
    BlackHole.consume(dao.recentTrades("TICK25", SeedData.BASE_TIMESTAMP + 5_000))
  }

  // As três leem a tabela INDEXADA. O PDF comparava N+1 sem índice × @Relation com índice:
  // duas variáveis mudando ao mesmo tempo, e o ganho do índice era atribuído ao @Relation.
  @Test
  fun portfolio_nPlusOne() = benchmarkRule.measureRepeated { BlackHole.consume(dao.portfolioNPlusOne()) }

  @Test
  fun portfolio_relation() = benchmarkRule.measureRepeated { BlackHole.consume(dao.portfolioWithRelation()) }

  @Test
  fun portfolio_sqlAggregate() = benchmarkRule.measureRepeated { BlackHole.consume(dao.portfolioSummary()) }

  private companion object {
    const val DB_NAME = "benchmark_pulse.db"
    const val SEED_ROWS = 10_000
  }
}
```

Pontos de atenção:

- **Banco em disco, não em memória**, porque o custo que queremos ver é justamente o `fsync`.
- **`runWithMeasurementDisabled { dao.clearTrades() }`**: limpar a tabela entre iterações é preparação,
  não medição. Sem isso cada iteração insere numa tabela maior que a anterior.
- **`exportSchema = true`** e o plugin `androidx.room` com `schemaDirectory`: o schema vira um JSON
  versionado no Git (`core/database/schemas/`). O PDF desligava isso, e com isso jogava fora a base dos
  testes de migração.

✅ **Como verificar:** rode a classe `DatabaseBenchmark`.

| Teste | Tempo (emulador) | Alocações |
|---|---:|---:|
| `insert500_oneTransactionPerRow` | ≈ 180.400 µs (180 ms) | ≈ 132.000 |
| `insert500_singleTransaction` | ≈ 890 µs | ≈ 2.200 |

**~200×.** E 180 ms na main thread são 11 frames perdidos a 60 Hz. No passo 7 você vai *ver* isso.

💥 **Quebre de propósito:** troque o `@Insert insertAll(list)` por um loop chamando `insert(trade)`
**dentro** de `db.runInTransaction { }`. O custo volta para perto do lote? (Deveria: o que importa é a
transação, não a anotação.)

🎤 **Entrevista:** "Inserir 500 registros está levando 200 ms. Por quê?" → [Q8](../02_perguntas_e_respostas.md#q8--inserts-sem-transação).

---

## Passo 5: índices e `EXPLAIN QUERY PLAN` como teste de regressão

🎯 **Objetivo:** criar o índice certo para a consulta "últimos trades de um ativo" e transformar o plano
de execução num **teste automatizado**.

📚 **Conceito:** a consulta filtra por `assetSymbol` (igualdade) e por `timestamp` (intervalo) e ordena por
`timestamp`. O índice composto `(assetSymbol, timestamp)` resolve as três coisas: busca pelo prefixo,
percorre o intervalo e já sai na ordem, sem `TEMP B-TREE` para ordenar. Ele **não** é um *covering index*
(como o PDF dizia): `SELECT *` ainda precisa ir à tabela buscar as outras colunas. Veja [teoria §9](../01_teoria.md#9-banco-de-dados).

🛠️ **Implementação.** O índice já está em `TradeEntity` (`indices = [Index(["assetSymbol", "timestamp"])]`).
Falta o helper que lê o plano e o teste.

`core/database/…/core/database/QueryPlan.kt`:

```kotlin
package com.br.androidbenchmark.core.database

import androidx.sqlite.db.SimpleSQLiteQuery

/**
 * Roda `EXPLAIN QUERY PLAN` e devolve a coluna `detail` de cada passo do plano.
 * É a forma de PROVAR (em vez de adivinhar) se o SQLite usa um índice:
 *   SCAN trades_unindexed                    → leitura da tabela inteira
 *   USE TEMP B-TREE FOR ORDER BY             → ordenação à parte
 *   SEARCH trades USING INDEX ... (...)      → busca na árvore do índice
 */
fun PulseDatabase.explainQueryPlan(sql: String, vararg args: Any): List<String> =
  openHelper.readableDatabase.query(SimpleSQLiteQuery("EXPLAIN QUERY PLAN $sql", args)).use { cursor ->
    val detail = cursor.getColumnIndexOrThrow("detail")
    buildList { while (cursor.moveToNext()) add(cursor.getString(detail)) }
  }
```

`core/database/src/androidTest/kotlin/com/br/androidbenchmark/core/database/QueryPlanTest.kt`:

```kotlin
package com.br.androidbenchmark.core.database

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Teste de REGRESSÃO de performance que roda em milissegundos: não mede tempo (instável),
 * verifica o PLANO. Se alguém apagar o índice ou mudar a consulta, o CI quebra aqui.
 */
@RunWith(AndroidJUnit4::class)
class QueryPlanTest {

  private lateinit var db: PulseDatabase

  @Before
  fun setUp() {
    db = PulseDatabase.build(ApplicationProvider.getApplicationContext(), name = null, allowMainThreadQueries = true)
  }

  @After
  fun tearDown() = db.close()

  private val query = """
    SELECT * FROM %s WHERE assetSymbol = ? AND timestamp >= ? ORDER BY timestamp DESC LIMIT 50
  """.trimIndent()

  @Test
  fun semIndice_fazScanEOrdenaAParte() {
    val plan = db.explainQueryPlan(query.format("trades_unindexed"), "TICK1", 0L)
    // O texto muda com a versão do SQLite do aparelho: "SCAN TABLE x" (API ≤ 33) ou "SCAN x" (novos).
    assertTrue(plan.toString(), plan.any { it.startsWith("SCAN") && it.contains("trades_unindexed") })
    assertTrue(plan.toString(), plan.any { it.contains("USE TEMP B-TREE FOR ORDER BY") })
  }

  @Test
  fun comIndiceComposto_buscaNoIndiceSemOrdenar() {
    val plan = db.explainQueryPlan(query.format("trades"), "TICK1", 0L)
    assertTrue(plan.toString(), plan.any { it.contains("USING INDEX index_trades_assetSymbol_timestamp") })
    assertTrue(plan.toString(), plan.none { it.contains("TEMP B-TREE") })
  }
}
```

✅ **Como verificar:**

```bash
./gradlew :core:database:connectedDebugAndroidTest
```

E os testes `recentTrades_*` do `DatabaseBenchmark` (10.000 trades em cada tabela):

| Consulta | Tempo (emulador) | Plano |
|---|---:|---|
| sem índice | ≈ 298 µs | `SCAN` + `USE TEMP B-TREE FOR ORDER BY` |
| índice composto | ≈ 26 µs | `SEARCH … USING INDEX index_trades_assetSymbol_timestamp` |

**~11×** com 10.000 linhas. A diferença cresce com a tabela: o `SCAN` é O(n), o `SEARCH` é O(log n + k).

> **Achado real deste projeto:** o teste falhou na primeira execução. O PDF verifica o texto
> `SCAN trades_unindexed`, mas o SQLite da API 33 escreve `SCAN TABLE trades_unindexed` (o formato mudou
> no SQLite 3.36). A asserção agora é `startsWith("SCAN") && contains("trades_unindexed")`.
> Teste de plano verifica **a decisão** (scan × search, qual índice, se há sort), não a frase exata.

💥 **Quebre de propósito:** troque a ordem das colunas do índice para `["timestamp", "assetSymbol"]`
(e faça a migração destrutiva, ou desinstale o app). O plano ainda usa o índice? O teste pega?

🎤 **Entrevista:** "Como você escolhe e valida um índice?" → [Q9](../02_perguntas_e_respostas.md#q9--escolher-e-validar-índice).

---

## Passo 6: N+1, `@Relation` e agregação no SQL

🎯 **Objetivo:** comparar três jeitos de montar a tela "carteira" e entender **quando** o N+1 importa.

📚 **Conceito:** N+1 = uma consulta para a lista e mais uma por item. Em servidor, cada consulta é uma
ida e volta de rede: N+1 é fatal. No SQLite **embutido**, cada consulta é uma chamada de função no mesmo
processo: o custo por consulta é pequeno, e o que pesa é **quantos dados você traz para a JVM**. Veja
[teoria §9](../01_teoria.md#9-banco-de-dados).

🛠️ **Implementação.** Já está no DAO e no benchmark do passo 4: `portfolioNPlusOne()`,
`portfolioWithRelation()` (`@Transaction` + `@Relation`) e `portfolioSummary()` (`LEFT JOIN … GROUP BY`).

✅ **Como verificar:** testes `portfolio_*` do `DatabaseBenchmark` (50 ativos, 10.000 trades):

| Estratégia | Consultas | Tempo (emulador) | Alocações |
|---|---:|---:|---:|
| N+1 | 51 | ≈ 4.970 µs | ≈ 25.500 |
| `@Relation` | 2 | ≈ 5.060 µs | ≈ 31.200 |
| Agregação no SQL | 1 | ≈ 1.440 µs | ≈ 250 |

Surpresa honesta: **`@Relation` não ganhou do N+1 aqui.** As duas trazem os 10.000 trades para a JVM e
criam um objeto por linha. A vitória vem de **não trazer** o que a tela não mostra: a tela precisa de
"quantidade e volume por ativo", e o SQL calcula isso sem materializar 10.000 objetos (**3,5×** mais
rápido e **100×** menos alocações).

> O PDF comparava N+1 com outra consulta, sobre outro volume. Duas variáveis mudando ao mesmo tempo:
> a conclusão podia estar certa, mas o experimento não provava. Aqui as três estratégias leem as mesmas
> tabelas, com os mesmos dados.

💥 **Quebre de propósito:** remova o índice de `TradeEntity` (só `assetSymbol` seria suficiente para o
`tradesOf`) e meça o N+1 de novo. Agora sim ele fica dramaticamente pior: 50 *scans* de 10.000 linhas.
**N+1 sem índice na FK** é o caso que derruba telas em produção.

🎤 **Entrevista:** "N+1 no Room: quando importa e como resolver?" → [Q10](../02_perguntas_e_respostas.md#q10--n1-no-room-quando-importa).

---

## Passo 7: o lab de banco no app (main thread × IO)

🎯 **Objetivo:** levar os experimentos dos passos 4 a 6 para uma tela e **ver** a main thread travar.

📚 **Conceito:** o Room proíbe consultas na main thread por padrão. O PDF ligava
`allowMainThreadQueries()` no banco do app inteiro. Aqui ele só está ligado porque o lab *precisa*
conseguir errar, e a tela mostra o custo: um `CircularProgressIndicator` é um "termômetro de jank" (ele
congela quando a main thread trava). StrictMode, ligado em debug no `JankyPulseApp`, acusa o acesso a
disco no Logcat. Veja [teoria §9](../01_teoria.md#9-banco-de-dados) e [teoria §3](../01_teoria.md#3-mapa-de-ferramentas).

🛠️ **Implementação.**

`feature/portfolio/…/feature/portfolio/domain/model/Scenario.kt`:

```kotlin
package com.br.androidbenchmark.feature.portfolio.domain.model

/** Os experimentos do lab de banco. Cada um compara a versão ingênua com a corrigida. */
enum class Scenario(val title: String) {
  BATCH_INSERT("Inserir 500 negócios: 1 transação por linha × 1 transação"),
  INDEX("Últimos 50 negócios de um ativo: sem índice × índice composto"),
  PORTFOLIO("Carteira: N+1 × @Relation × agregação SQL"),
}

/** Resultado pronto para exibir (linhas de texto já formatadas pela camada de dados). */
data class ScenarioResult(
  val scenario: Scenario,
  val lines: List<String>,
  val mainThreadBlockedMs: Long?,
)
```

`feature/portfolio/…/feature/portfolio/data/repository/PortfolioLabRepository.kt`:

```kotlin
package com.br.androidbenchmark.feature.portfolio.data.repository

import com.br.androidbenchmark.core.database.PulseDatabase
import com.br.androidbenchmark.core.database.SeedData
import com.br.androidbenchmark.core.database.explainQueryPlan
import com.br.androidbenchmark.feature.portfolio.domain.model.Scenario
import com.br.androidbenchmark.feature.portfolio.domain.model.ScenarioResult

/**
 * Funções BLOQUEANTES de propósito: quem chama escolhe a thread (o lab precisa conseguir errar).
 * Num app real, o repositório seria main-safe: `suspend fun` que troca de thread por dentro.
 */
class PortfolioLabRepository(private val db: PulseDatabase) {

  private val dao = db.tradeDao()

  fun run(scenario: Scenario): List<String> {
    ensureSeeded()
    return when (scenario) {
      Scenario.BATCH_INSERT -> batchInsert()
      Scenario.INDEX -> index()
      Scenario.PORTFOLIO -> portfolio()
    }
  }

  /** Popula UMA vez, em lote (uma transação por tabela). */
  private fun ensureSeeded() {
    if (dao.countTrades() > 0) return
    db.runInTransaction {
      dao.upsertAssets(SeedData.assets())
      dao.insertAll(SeedData.trades(SEED_ROWS))
      dao.insertAllUnindexed(SeedData.unindexedTrades(SEED_ROWS))
    }
  }

  private fun batchInsert(): List<String> {
    val batch = SeedData.trades(500)
    dao.clearTrades()
    val oneByOne = timeMs { dao.insertOneByOne(batch) }
    dao.clearTrades()
    val single = timeMs { dao.insertAll(batch) }
    dao.clearTrades() // devolve o banco ao estado semeado para os outros cenários
    ensureSeeded()
    return listOf("1 transação/linha: $oneByOne ms", "1 transação:       $single ms")
  }

  private fun index(): List<String> {
    val symbol = "TICK25"
    val min = SeedData.BASE_TIMESTAMP + 5_000
    val noIndex = timeMs { repeat(REPEAT) { dao.recentTradesUnindexed(symbol, min) } }
    val withIndex = timeMs { repeat(REPEAT) { dao.recentTrades(symbol, min) } }
    val sql = "SELECT * FROM %s WHERE assetSymbol = ? AND timestamp >= ? ORDER BY timestamp DESC LIMIT 50"
    return listOf("sem índice ×$REPEAT: $noIndex ms", "com índice ×$REPEAT: $withIndex ms", "plano sem índice:") +
      db.explainQueryPlan(sql.format("trades_unindexed"), symbol, min).map { "  $it" } +
      "plano com índice:" +
      db.explainQueryPlan(sql.format("trades"), symbol, min).map { "  $it" }
  }

  private fun portfolio(): List<String> {
    val nPlusOne = timeMs { dao.portfolioNPlusOne() }
    val relation = timeMs { dao.portfolioWithRelation() }
    val aggregate = timeMs { dao.portfolioSummary() }
    return listOf(
      "N+1 (${SeedData.ASSET_COUNT + 1} consultas): $nPlusOne ms",
      "@Relation (2 consultas):  $relation ms",
      "agregação SQL (1 consulta, ${SeedData.ASSET_COUNT} linhas): $aggregate ms",
    )
  }

  private inline fun timeMs(block: () -> Unit): Long {
    val start = System.nanoTime()
    block()
    return (System.nanoTime() - start) / 1_000_000
  }

  private companion object {
    const val SEED_ROWS = 10_000
    const val REPEAT = 50
  }
}

/** Converte o resultado bruto no modelo de domínio (mantém o ViewModel sem detalhes de formatação). */
fun List<String>.toResult(scenario: Scenario, blockedMs: Long?) = ScenarioResult(scenario, this, blockedMs)
```

Contrato MVI da tela. `presentation/state/PortfolioUiState.kt`, `presentation/event/PortfolioEvent.kt` e
`presentation/effect/PortfolioEffect.kt`:

```kotlin
package com.br.androidbenchmark.feature.portfolio.presentation.state

import com.br.androidbenchmark.core.common.PerfMode
import com.br.androidbenchmark.feature.portfolio.domain.model.Scenario
import com.br.androidbenchmark.feature.portfolio.domain.model.ScenarioResult
import kotlinx.collections.immutable.ImmutableList

sealed class PortfolioUiState {
  abstract val mode: PerfMode
  abstract val results: ImmutableList<ScenarioResult>

  data class Idle(
    override val mode: PerfMode,
    override val results: ImmutableList<ScenarioResult>,
  ) : PortfolioUiState()

  data class Running(
    override val mode: PerfMode,
    override val results: ImmutableList<ScenarioResult>,
    val scenario: Scenario,
  ) : PortfolioUiState()
}
```

```kotlin
package com.br.androidbenchmark.feature.portfolio.presentation.event

import com.br.androidbenchmark.feature.portfolio.domain.model.Scenario

sealed interface PortfolioEvent {
  data object ToggleMode : PortfolioEvent
  data class Run(val scenario: Scenario) : PortfolioEvent
  data object ClearResults : PortfolioEvent
}
```

```kotlin
package com.br.androidbenchmark.feature.portfolio.presentation.effect

sealed interface PortfolioEffect {
  data class ShowMessage(val text: String) : PortfolioEffect
}
```

`presentation/viewmodel/PortfolioViewModel.kt`: a **única** diferença entre os modos é onde o
repositório roda:

```kotlin
package com.br.androidbenchmark.feature.portfolio.presentation.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.br.androidbenchmark.core.common.PerfMode
import com.br.androidbenchmark.feature.portfolio.data.repository.PortfolioLabRepository
import com.br.androidbenchmark.feature.portfolio.data.repository.toResult
import com.br.androidbenchmark.feature.portfolio.domain.model.Scenario
import com.br.androidbenchmark.feature.portfolio.presentation.effect.PortfolioEffect
import com.br.androidbenchmark.feature.portfolio.presentation.event.PortfolioEvent
import com.br.androidbenchmark.feature.portfolio.presentation.state.PortfolioUiState
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class PortfolioViewModel(
  private val repository: PortfolioLabRepository,
  initialMode: PerfMode,
  private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {

  private val _state = MutableStateFlow<PortfolioUiState>(PortfolioUiState.Idle(initialMode, persistentListOf()))
  val state: StateFlow<PortfolioUiState> = _state.asStateFlow()

  private val _effects = Channel<PortfolioEffect>(Channel.BUFFERED)
  val effects: Flow<PortfolioEffect> = _effects.receiveAsFlow()

  fun onEvent(event: PortfolioEvent) {
    when (event) {
      PortfolioEvent.ToggleMode -> _state.update {
        when (it) {
          is PortfolioUiState.Idle -> it.copy(mode = it.mode.toggled())
          is PortfolioUiState.Running -> it // não troca de modo no meio de uma medição
        }
      }
      PortfolioEvent.ClearResults -> _state.update { PortfolioUiState.Idle(it.mode, persistentListOf()) }
      is PortfolioEvent.Run -> run(event.scenario)
    }
  }

  private fun run(scenario: Scenario) {
    val current = _state.value as? PortfolioUiState.Idle ?: return // ignora clique duplo
    _state.value = PortfolioUiState.Running(current.mode, current.results, scenario)
    viewModelScope.launch {
      val start = System.nanoTime()
      val lines = when (current.mode) {
        // ❌ Chamada bloqueante NA MAIN THREAD: a UI congela (o indicador de progresso para de girar).
        PerfMode.JANKY -> repository.run(scenario)
        // ✅ Mesmo trabalho numa thread de I/O: a main continua desenhando frames.
        PerfMode.OPTIMIZED -> withContext(ioDispatcher) { repository.run(scenario) }
      }
      val blocked = if (current.mode == PerfMode.JANKY) (System.nanoTime() - start) / 1_000_000 else null
      val result = lines.toResult(scenario, blocked)
      _state.update { PortfolioUiState.Idle(it.mode, (listOf(result) + it.results).toImmutableList()) }
      if (blocked != null && blocked > FRAME_BUDGET_MS) {
        _effects.send(PortfolioEffect.ShowMessage("Main thread bloqueada por $blocked ms (~${blocked / FRAME_BUDGET_MS} frames perdidos)"))
      }
    }
  }

  private companion object {
    const val FRAME_BUDGET_MS = 16L
  }
}
```

`presentation/screen/PortfolioScreen.kt`:

```kotlin
package com.br.androidbenchmark.feature.portfolio.presentation.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.br.androidbenchmark.core.common.ObserveAsEvents
import com.br.androidbenchmark.core.common.PerfMode
import com.br.androidbenchmark.core.designsystem.AppTheme
import com.br.androidbenchmark.core.designsystem.LabScaffold
import com.br.androidbenchmark.core.designsystem.MetricCard
import com.br.androidbenchmark.feature.portfolio.data.repository.PortfolioLabRepository
import com.br.androidbenchmark.feature.portfolio.domain.model.Scenario
import com.br.androidbenchmark.feature.portfolio.presentation.effect.PortfolioEffect
import com.br.androidbenchmark.feature.portfolio.presentation.event.PortfolioEvent
import com.br.androidbenchmark.feature.portfolio.presentation.state.PortfolioUiState
import com.br.androidbenchmark.feature.portfolio.presentation.viewmodel.PortfolioViewModel
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.launch

@Composable
fun PortfolioRoute(repository: PortfolioLabRepository, initialMode: PerfMode, onBack: () -> Unit) {
  val viewModel: PortfolioViewModel = viewModel { PortfolioViewModel(repository, initialMode) }
  val state by viewModel.state.collectAsStateWithLifecycle()
  val snackbar = remember { SnackbarHostState() }
  val scope = rememberCoroutineScope()
  ObserveAsEvents(viewModel.effects) { effect ->
    when (effect) {
      is PortfolioEffect.ShowMessage -> scope.launch { snackbar.showSnackbar(effect.text) }
    }
  }
  LabScaffold(
    title = "Banco de dados",
    mode = state.mode,
    onToggleMode = { viewModel.onEvent(PortfolioEvent.ToggleMode) },
    onBack = onBack,
    snackbarHostState = snackbar,
  ) {
    PortfolioScreen(state = state, onEvent = viewModel::onEvent)
  }
}

@Composable
fun PortfolioScreen(state: PortfolioUiState, onEvent: (PortfolioEvent) -> Unit, modifier: Modifier = Modifier) {
  LazyColumn(
    modifier.fillMaxSize().padding(horizontal = 16.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    item {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        // Termômetro de jank: se a main thread trava, este indicador CONGELA.
        CircularProgressIndicator()
        Text(
          if (state.mode == PerfMode.JANKY) "Consultas na MAIN thread" else "Consultas em Dispatchers.IO",
          style = MaterialTheme.typography.bodyMedium,
        )
      }
    }
    items(Scenario.entries, key = { it.name }) { scenario ->
      Button(
        onClick = { onEvent(PortfolioEvent.Run(scenario)) },
        enabled = state is PortfolioUiState.Idle,
        modifier = Modifier.fillMaxWidth(),
      ) { Text(scenario.title) }
    }
    item { OutlinedButton(onClick = { onEvent(PortfolioEvent.ClearResults) }) { Text("Limpar resultados") } }
    if (state is PortfolioUiState.Running) item { Text("Rodando: ${state.scenario.title}…") }
    items(state.results.size) { i ->
      val result = state.results[i]
      MetricCard(
        title = result.scenario.title,
        lines = result.lines,
        description = result.mainThreadBlockedMs?.let { "⚠️ main thread bloqueada: $it ms" },
      )
    }
  }
}

@Preview(showBackground = true)
@Composable
private fun PortfolioScreenPreview() {
  AppTheme { PortfolioScreen(PortfolioUiState.Idle(PerfMode.JANKY, persistentListOf()), onEvent = {}) }
}
```

Ligue no `:app`. Em `di/AppContainer.kt`, acrescente:

```kotlin
// allowMainThreadQueries só porque o lab de banco PRECISA conseguir errar. Nunca em produção.
val database: PulseDatabase by lazy { PulseDatabase.build(app, allowMainThreadQueries = true) }
val portfolioLabRepository: PortfolioLabRepository by lazy { PortfolioLabRepository(database) }
```

E em `navigation/AppNavigation.kt`, troque o placeholder:

```kotlin
entry<PortfolioKey> { PortfolioRoute(container.portfolioLabRepository, it.mode, onBack = back) }
```

✅ **Como verificar:** abra o lab "Banco de dados" em `JANKY` e toque em "Inserir 500 negócios…". O indicador de
progresso congela e um snackbar diz quantos milissegundos a main thread ficou bloqueada. O Logcat (filtro
`StrictMode`) mostra `DiskReadViolation`/`DiskWriteViolation` com a pilha apontando para o
`PortfolioLabRepository`. Alterne para `OPTIMIZED`: o indicador continua girando.

💥 **Quebre de propósito:** em `OPTIMIZED`, troque `withContext(ioDispatcher)` por
`withContext(Dispatchers.Default)`. Funciona? (Funciona, mas o `Default` tem tantas threads quanto
núcleos e é para CPU; I/O bloqueante ali compete com o cálculo do dashboard. Por isso existe o `IO`.)

🎤 **Entrevista:** "O Room já roda em background, certo?" (só as APIs `suspend`/`Flow`). Ligue com [Q8](../02_perguntas_e_respostas.md#q8--inserts-sem-transação).

---

## Passo 8: o dashboard sabotado (e o contrato MVI)

🎯 **Objetivo:** construir a feature de dashboard em camadas (data → domain → presentation) e a versão
`JANKY` da tela, com sete erros reais de Compose, cada um isolado e comentado.

📚 **Conceito:** a tela recebe 100 tickers e 10 deles mudam por segundo. O orçamento de um frame é
16,6 ms (60 Hz) ou 8,3 ms (120 Hz). Tudo o que roda durante composição, layout ou desenho entra nesse
orçamento. Veja [teoria §7](../01_teoria.md#7-renderização-e-jank-no-compose).

🛠️ **Implementação.**

**Domínio.** `feature/dashboard/…/feature/dashboard/domain/model/Ticker.kt`: o histórico de preços fica
num `DoubleArray` encapsulado (sem boxing, imutável por fora):

```kotlin
package com.br.androidbenchmark.feature.dashboard.domain.model

/** Um ativo e sua série recente de preços (mais antigo → mais novo). */
class Ticker(
  val id: String,
  val symbol: String,
  val prices: PriceHistory,
)

/**
 * Série de preços imutável POR CONTRATO: o array nunca é alterado depois de criado
 * (o repositório cria um array novo a cada atualização). Embrulhar o DoubleArray evita boxing
 * e dá um equals por conteúdo, que um `data class` com array NÃO teria.
 */
class PriceHistory(private val values: DoubleArray) {
  val size: Int get() = values.size
  val first: Double get() = values[0]
  val last: Double get() = values[values.size - 1]

  operator fun get(index: Int): Double = values[index]

  /** Leitura sem cópia para algoritmos (MovingVolatility). Não escreva no array devolvido. */
  fun readOnlyArray(): DoubleArray = values

  /** Visão boxed (List<Double>): cada get() cria um java.lang.Double. Só o caminho JANKY usa. */
  fun asBoxedList(): List<Double> = values.asList()

  override fun equals(other: Any?): Boolean = other is PriceHistory && values.contentEquals(other.values)
  override fun hashCode(): Int = values.contentHashCode()
}
```

`domain/repository/TickerRepository.kt`:

```kotlin
package com.br.androidbenchmark.feature.dashboard.domain.repository

import com.br.androidbenchmark.feature.dashboard.domain.model.Ticker
import kotlinx.coroutines.flow.Flow

/** Contrato do domínio. A implementação (fake, WebSocket, SSE...) mora em data/. */
interface TickerRepository {
  /** Fluxo frio: cada coletor recebe a lista completa e depois uma lista nova a cada atualização. */
  fun tickers(): Flow<List<Ticker>>
}
```

**Dados.** `data/repository/FakeTickerRepository.kt`: simula o socket de cotações. Repare que ele
**mantém a instância** dos tickers que não mudaram: o passo 9 depende disso.

```kotlin
package com.br.androidbenchmark.feature.dashboard.data.repository

import com.br.androidbenchmark.feature.dashboard.domain.model.PriceHistory
import com.br.androidbenchmark.feature.dashboard.domain.model.Ticker
import com.br.androidbenchmark.feature.dashboard.domain.repository.TickerRepository
import kotlin.random.Random
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn

/**
 * Feed simulado: 100 ativos com 300 preços (passeio aleatório). A cada `updateIntervalMs`,
 * só ALGUNS ativos negociam (como no mercado real). Os que não mudaram mantêm a MESMA instância
 * de [Ticker]: é isso que permite à UI (e ao cache do ViewModel) pular o que não mudou.
 */
class FakeTickerRepository(
  private val tickerCount: Int = 100,
  private val historySize: Int = 300,
  private val updatesPerTick: Int = 10,
  private val updateIntervalMs: Long = 1_000,
  private val seed: Int = 7,
  private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : TickerRepository {

  override fun tickers(): Flow<List<Ticker>> = flow {
    val random = Random(seed)
    val current = MutableList(tickerCount) { i ->
      val prices = DoubleArray(historySize)
      prices[0] = random.nextDouble(5.0, 120.0)
      for (t in 1 until historySize) prices[t] = prices[t - 1] * (1 + random.nextDouble(-0.01, 0.01))
      Ticker(id = "t$i", symbol = symbolFor(i), prices = PriceHistory(prices))
    }
    emit(current.toList())
    while (true) {
      delay(updateIntervalMs)
      repeat(updatesPerTick) {
        val index = random.nextInt(tickerCount)
        val old = current[index].prices.readOnlyArray()
        val next = DoubleArray(historySize)
        old.copyInto(next, destinationOffset = 0, startIndex = 1) // desliza a janela...
        next[historySize - 1] = old.last() * (1 + random.nextDouble(-0.01, 0.01)) // ...e acrescenta 1 preço
        current[index] = Ticker(current[index].id, current[index].symbol, PriceHistory(next))
      }
      emit(current.toList())
    }
  }.flowOn(dispatcher) // gerar e copiar arrays não é trabalho da main thread

  private fun symbolFor(i: Int): String {
    val base = BASE_SYMBOLS[i % BASE_SYMBOLS.size]
    return if (i < BASE_SYMBOLS.size) base else "$base.${i / BASE_SYMBOLS.size}"
  }

  private companion object {
    val BASE_SYMBOLS = listOf(
      "PETR4", "VALE3", "ITUB4", "BBDC4", "ABEV3", "BBAS3", "WEGE3", "RENT3", "SUZB3", "GGBR4",
      "B3SA3", "ELET3", "RADL3", "EQTL3", "PRIO3", "RAIL3", "VIVT3", "LREN3", "HAPV3", "MGLU3",
    )
  }
}
```

**Contrato da tela.** `presentation/state/DashboardUiState.kt`: o estado `JankyContent` carrega o modelo
de domínio cru, o `OptimizedContent` carrega um modelo de UI pronto (passo 9):

```kotlin
package com.br.androidbenchmark.feature.dashboard.presentation.state

import com.br.androidbenchmark.core.common.PerfMode
import com.br.androidbenchmark.feature.dashboard.domain.model.Ticker
import kotlinx.collections.immutable.ImmutableList

/**
 * Estados mutuamente exclusivos → sealed class. O modo escolhe QUAL conteúdo existe:
 * o caminho sabotado recebe o modelo de domínio cru (e calcula na tela, de propósito);
 * o corrigido recebe modelos de tela prontos.
 */
sealed class DashboardUiState {
  abstract val mode: PerfMode

  data class Loading(override val mode: PerfMode) : DashboardUiState()

  data class JankyContent(val tickers: List<Ticker>) : DashboardUiState() {
    override val mode: PerfMode get() = PerfMode.JANKY
  }

  data class OptimizedContent(val tickers: ImmutableList<TickerUi>) : DashboardUiState() {
    override val mode: PerfMode get() = PerfMode.OPTIMIZED
  }
}
```

`presentation/event/DashboardEvent.kt` e `presentation/effect/DashboardEffect.kt`:

```kotlin
package com.br.androidbenchmark.feature.dashboard.presentation.event

/** Tudo que o usuário faz nesta tela. O ViewModel tem UMA entrada: onEvent(event). */
sealed interface DashboardEvent {
  data object ToggleMode : DashboardEvent
  data class TickerClicked(val symbol: String) : DashboardEvent
}
```

```kotlin
package com.br.androidbenchmark.feature.dashboard.presentation.effect

/** Acontece uma vez. Repetir ao girar a tela seria bug, então não é estado. */
sealed interface DashboardEffect {
  data class ShowMessage(val text: String) : DashboardEffect
}
```

**A tela sabotada.** `presentation/component/JankyDashboard.kt` (imports omitidos; a IDE resolve):

```kotlin
/**
 * ❌ O dashboard com os "pecados capitais" do PDF, cada um isolado e comentado.
 */
@Composable
fun JankyDashboard(tickers: List<Ticker>, onTickerClick: (String) -> Unit, modifier: Modifier = Modifier) {
  val listState = rememberLazyListState()
  val scope = rememberCoroutineScope()
  val transition = rememberInfiniteTransition(label = "pulse")
  // ❌ 1. `by` + uso aqui = LEITURA NA COMPOSIÇÃO. Este escopo inteiro recompõe a cada frame (60–120×/s).
  val pulse by transition.animateFloat(
    initialValue = 0.95f,
    targetValue = 1.05f,
    animationSpec = infiniteRepeatable(tween(600, easing = LinearEasing), RepeatMode.Reverse),
    label = "pulse",
  )
  // ❌ 2. Scroll lido na composição: muda a cada PIXEL rolado.
  val headerAlpha = (1f - listState.firstVisibleItemScrollOffset / 300f).coerceIn(0f, 1f)
  val showScrollToTop = listState.firstVisibleItemIndex > 2

  Box(modifier.fillMaxSize()) {
    Column {
      JankyLiveHeader(count = tickers.size, pulse = pulse, alpha = headerAlpha)
      LazyColumn(state = listState, modifier = Modifier.fillMaxSize().testTag(TestTags.TICKER_LIST)) {
        // ❌ 3. Sem `key`: a identidade do item é a POSIÇÃO. Inserir no topo "muda" todas as linhas.
        items(tickers) { ticker ->
          // ❌ 4. `pulse` como parâmetro: toda linha visível recompõe a cada frame junto com o pai.
          JankyTickerRow(ticker = ticker, pulse = pulse, onClick = onTickerClick)
        }
      }
    }
    if (showScrollToTop) {
      ScrollToTopButton(
        onClick = { scope.launch { listState.animateScrollToItem(0) } },
        modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
      )
    }
  }
}

@Composable
private fun JankyLiveHeader(count: Int, pulse: Float, alpha: Float) {
  Text(
    text = "● AO VIVO — $count ativos",
    style = MaterialTheme.typography.titleMedium,
    color = LabColors.Janky.copy(alpha = alpha),
    // ❌ padding depende do pulse: invalida o LAYOUT (medir + posicionar) da coluna inteira a cada frame.
    modifier = Modifier.padding(start = 16.dp, top = (pulse * 8).dp, bottom = 8.dp),
  )
}

@Composable
private fun JankyTickerRow(ticker: Ticker, pulse: Float, onClick: (String) -> Unit) = trace("Dashboard:JankyRow") {
  // ❌ 5. Cálculo O(N·W) com boxing NA MAIN THREAD, refeito a cada recomposição (= a cada frame).
  val volatility = MovingVolatility.naive(ticker.prices.asBoxedList(), 30)
  Card(
    Modifier
      .fillMaxWidth()
      .padding(horizontal = 16.dp, vertical = 4.dp)
      .clickable { onClick(ticker.symbol) },
  ) {
    Column(Modifier.padding(12.dp)) {
      // ❌ 6. String.format por frame: aloca, consulta Locale e ainda mostra o pulse (só para forçar a leitura).
      Text(
        "${ticker.symbol}  R$ ${"%.2f".format(ticker.prices.last)}  σ30 ${"%.3f".format(volatility.last())}" +
          "  pulse ${"%.2f".format(pulse)}",
        style = MaterialTheme.typography.bodyMedium,
      )
      Canvas(Modifier.fillMaxWidth().height(48.dp)) {
        // ❌ 7. Path, Stroke e min/max O(N) recriados a CADA desenho.
        val path = Path()
        val prices = ticker.prices
        var min = Double.MAX_VALUE
        var max = -Double.MAX_VALUE
        for (i in 0 until prices.size) {
          min = minOf(min, prices[i])
          max = maxOf(max, prices[i])
        }
        val range = (max - min).takeIf { it > 0 } ?: 1.0
        val stepX = size.width / (prices.size - 1)
        for (i in 0 until prices.size) {
          val y = size.height * (1f - ((prices[i] - min) / range).toFloat())
          if (i == 0) path.moveTo(0f, y) else path.lineTo(i * stepX, y)
        }
        drawPath(path, LabColors.Janky, style = Stroke(width = 2.dp.toPx()))
      }
    }
  }
}
```

`presentation/component/ScrollToTopButton.kt`:

```kotlin
package com.br.androidbenchmark.feature.dashboard.presentation.component

import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

@Composable
internal fun ScrollToTopButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
  Button(onClick = onClick, modifier = modifier) { Text("↑ Topo") }
}
```

> O ViewModel, o `TickerUi` e o `OptimizedDashboard` chegam no passo 9. Para compilar agora, você pode
> escrever o passo 9 inteiro antes de rodar, ou comentar o ramo `OPTIMIZED` provisoriamente.

✅ **Como verificar** (depois do passo 9, quando a tela estiver ligada): abra o dashboard em `JANKY` e
role. Ferramentas:

1. **Layout Inspector → Show Recomposition Counts**: os contadores das linhas sobem sem parar, mesmo
   parado. É o `pulse` lido na composição.
2. **Profiler → System Trace** (Perfetto): as fatias `Dashboard:JankyRow` aparecem em todo frame, e
   dentro delas o `MovingVolatility.naive`.
3. **Profile GPU Rendering** (opções do desenvolvedor) ou `adb shell dumpsys gfxinfo com.br.androidbenchmark`:
   contagem de frames lentos.

💥 **Quebre de propósito:** mude o `FakeTickerRepository` para atualizar 100 tickers por segundo em vez
de 10. O `JANKY` piora muito, e o `OPTIMIZED` (passo 9) quase nada. Por quê?

🎤 **Entrevista:** "Como você investiga uma lista com jank?" → [Q1](../02_perguntas_e_respostas.md#q1--como-investigar-o-app-está-lento) e [Q17](../02_perguntas_e_respostas.md#q17--ler-frametimingmetric-e-perfetto).

---

## Passo 9: o dashboard corrigido

🎯 **Objetivo:** corrigir os sete erros, um a um, sabendo *por que* cada correção funciona.

📚 **Conceito:** três ideias resolvem quase tudo. **(a)** Trabalho caro sai da composição e da main
thread: o ViewModel entrega um modelo de UI pronto. **(b)** Leituras de estado que mudam a cada frame
vão para a fase mais tardia possível (layout ou desenho) via lambda. **(c)** Compose pula o que não
mudou: dê a ele parâmetros comparáveis e identidade estável para os itens. Veja [teoria §7](../01_teoria.md#7-renderização-e-jank-no-compose).

🛠️ **Implementação.**

`presentation/state/TickerUi.kt`: modelo de UI `@Immutable` com tudo pré-formatado:

```kotlin
package com.br.androidbenchmark.feature.dashboard.presentation.state

import androidx.compose.runtime.Immutable

/**
 * Modelo de TELA: tudo pronto para desenhar (strings formatadas, pontos normalizados).
 * A Composable não calcula nada; só lê. @Immutable promete ao compilador do Compose que
 * nenhuma propriedade muda depois de criada, então ele pode comparar por equals e pular a linha.
 */
@Immutable
data class TickerUi(
  val id: String,
  val symbol: String,
  val price: String,
  val change: String,
  val isUp: Boolean,
  val volatility: String,
  val sparkline: Sparkline,
)

/** Pontos Y normalizados em [0, 1]. Classe (não data class) para ter equals por conteúdo do array. */
@Immutable
class Sparkline(val points: FloatArray) {
  override fun equals(other: Any?): Boolean = other is Sparkline && points.contentEquals(other.points)
  override fun hashCode(): Int = points.contentHashCode()
}
```

`presentation/state/TickerUiMapper.kt`: Welford (passo 2) + texto formatado com `Locale` explícito +
sparkline já reduzida e normalizada:

```kotlin
package com.br.androidbenchmark.feature.dashboard.presentation.state

import com.br.androidbenchmark.core.engine.math.MovingVolatility
import com.br.androidbenchmark.feature.dashboard.domain.model.Ticker
import java.util.Locale

internal const val VOLATILITY_WINDOW = 30
internal const val SPARKLINE_POINTS = 60
private val PT_BR: Locale = Locale.forLanguageTag("pt-BR")

/** Função pura: roda fora da main thread (no ViewModel) e é trivial de testar na JVM. */
internal fun Ticker.toUi(): TickerUi {
  val prices = prices.readOnlyArray()
  val volatility = MovingVolatility.sliding(prices, VOLATILITY_WINDOW)
  val first = prices.first()
  val last = prices.last()
  val changePct = (last - first) / first * 100
  return TickerUi(
    id = id,
    symbol = symbol,
    price = String.format(PT_BR, "R$ %.2f", last),
    change = String.format(PT_BR, "%+.2f%%", changePct),
    isUp = changePct >= 0,
    volatility = String.format(PT_BR, "σ%d %.3f", VOLATILITY_WINDOW, volatility.last()),
    sparkline = sparklineOf(prices, SPARKLINE_POINTS),
  )
}

/** Reduz a série a `maxPoints` (a tela não tem pixels para 300 pontos em 48dp) e normaliza em [0, 1]. */
internal fun sparklineOf(values: DoubleArray, maxPoints: Int): Sparkline {
  val count = minOf(values.size, maxPoints)
  val step = values.size.toDouble() / count
  var min = Double.MAX_VALUE
  var max = -Double.MAX_VALUE
  for (v in values) {
    if (v < min) min = v
    if (v > max) max = v
  }
  val range = (max - min).takeIf { it > 0.0 } ?: 1.0
  return Sparkline(FloatArray(count) { i -> ((values[(i * step).toInt()] - min) / range).toFloat() })
}
```

`presentation/viewmodel/DashboardViewModel.kt`:

```kotlin
package com.br.androidbenchmark.feature.dashboard.presentation.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.br.androidbenchmark.core.common.PerfMode
import com.br.androidbenchmark.feature.dashboard.domain.model.Ticker
import com.br.androidbenchmark.feature.dashboard.domain.repository.TickerRepository
import com.br.androidbenchmark.feature.dashboard.presentation.effect.DashboardEffect
import com.br.androidbenchmark.feature.dashboard.presentation.event.DashboardEvent
import com.br.androidbenchmark.feature.dashboard.presentation.state.DashboardUiState
import com.br.androidbenchmark.feature.dashboard.presentation.state.TickerUi
import com.br.androidbenchmark.feature.dashboard.presentation.state.toUi
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalCoroutinesApi::class)
class DashboardViewModel(
  repository: TickerRepository,
  initialMode: PerfMode,
  private val mappingDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {

  private val mode = MutableStateFlow(initialMode)

  /** Cache por id: se o Ticker é a MESMA instância da última vez, o TickerUi também é. */
  private val uiCache = HashMap<String, Pair<Ticker, TickerUi>>()

  val state: StateFlow<DashboardUiState> =
    combine(repository.tickers(), mode) { tickers, mode -> tickers to mode }
      // mapLatest: se chegar uma lista nova enquanto mapeamos a anterior, a anterior é cancelada.
      .mapLatest { (tickers, mode) ->
        when (mode) {
          PerfMode.JANKY -> DashboardUiState.JankyContent(tickers)
          PerfMode.OPTIMIZED -> DashboardUiState.OptimizedContent(
            withContext(mappingDispatcher) { tickers.map(::toUiCached).toImmutableList() },
          )
        }
      }
      .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DashboardUiState.Loading(initialMode))

  private val _effects = Channel<DashboardEffect>(Channel.BUFFERED)
  val effects: Flow<DashboardEffect> = _effects.receiveAsFlow()

  fun onEvent(event: DashboardEvent) {
    when (event) {
      DashboardEvent.ToggleMode -> mode.update { it.toggled() }
      is DashboardEvent.TickerClicked -> viewModelScope.launch {
        _effects.send(DashboardEffect.ShowMessage("${event.symbol}: detalhes fora do escopo do lab"))
      }
    }
  }

  private fun toUiCached(ticker: Ticker): TickerUi {
    val cached = uiCache[ticker.id]
    if (cached != null && cached.first === ticker) return cached.second
    return ticker.toUi().also { uiCache[ticker.id] = ticker to it }
  }
}
```

Quatro decisões no ViewModel:

- **`mapLatest`**: se chega uma atualização nova enquanto a anterior ainda está sendo mapeada, a antiga
  é cancelada. Sem isso, um dispositivo lento acumula fila.
- **`withContext(mappingDispatcher)`**: mapeamento em `Default` (injetável para o teste).
- **Cache por identidade** (`cached.first === ticker`): 90 dos 100 tickers chegam como a **mesma
  instância** do segundo anterior, então reaproveitamos o `TickerUi` antigo. E reaproveitar a instância
  também faz o Compose pular a linha (a comparação de parâmetros nem precisa chamar `equals`).
- **`WhileSubscribed(5_000)`**: sem ninguém olhando, o fluxo de cotações para.

`presentation/component/SparklineChart.kt`: `drawWithCache` cria `Path` e `Stroke` uma vez por
tamanho/dados, não a cada desenho:

```kotlin
package com.br.androidbenchmark.feature.dashboard.presentation.component

import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.br.androidbenchmark.feature.dashboard.presentation.state.Sparkline

/**
 * drawWithCache: o bloco de fora roda quando o TAMANHO muda ou quando um estado lido nele muda
 * (aqui, quando chega outra Sparkline, o modifier é recriado). O onDrawBehind roda a cada desenho
 * e só reaproveita o Path e o Stroke já prontos: zero alocação por frame.
 */
@Composable
fun SparklineChart(sparkline: Sparkline, color: Color, modifier: Modifier = Modifier) {
  Spacer(
    modifier.drawWithCache {
      val points = sparkline.points
      val path = Path()
      if (points.size >= 2) {
        val stepX = size.width / (points.size - 1)
        path.moveTo(0f, size.height * (1f - points[0]))
        for (i in 1 until points.size) path.lineTo(i * stepX, size.height * (1f - points[i]))
      }
      val stroke = Stroke(width = 2.dp.toPx())
      onDrawBehind { drawPath(path, color, style = stroke) }
    },
  )
}
```

`presentation/component/OptimizedDashboard.kt` (imports omitidos):

```kotlin
@Composable
fun OptimizedDashboard(tickers: ImmutableList<TickerUi>, onTickerClick: (String) -> Unit, modifier: Modifier = Modifier) {
  val listState = rememberLazyListState()
  val scope = rememberCoroutineScope()
  val transition = rememberInfiniteTransition(label = "pulse")
  // ✅ 1. Guardamos o State<Float> SEM ler o valor. Quem lê é a fase de desenho (graphicsLayer).
  val pulse = transition.animateFloat(
    initialValue = 0.95f,
    targetValue = 1.05f,
    animationSpec = infiniteRepeatable(tween(600, easing = LinearEasing), RepeatMode.Reverse),
    label = "pulse",
  )
  // ✅ 2a. Saída DISCRETA (Boolean) de entrada contínua (índice): derivedStateOf só invalida quando o Boolean muda.
  val showScrollToTop by remember { derivedStateOf { listState.firstVisibleItemIndex > 2 } }

  Box(modifier.fillMaxSize()) {
    Column {
      OptimizedLiveHeader(
        count = tickers.size,
        pulse = { pulse.value },
        // ✅ 2b. Saída CONTÍNUA (alpha): derivedStateOf não ajuda (muda a cada pixel). Adie a leitura para o desenho.
        alpha = {
          if (listState.firstVisibleItemIndex > 0) 0f
          else (1f - listState.firstVisibleItemScrollOffset / 300f).coerceIn(0f, 1f)
        },
      )
      LazyColumn(state = listState, modifier = Modifier.fillMaxSize().testTag(TestTags.TICKER_LIST)) {
        // ✅ 3. key estável (identidade do item) + contentType (reuso de composições entre itens iguais).
        items(tickers, key = { it.id }, contentType = { "ticker" }) { ticker ->
          OptimizedTickerRow(ticker = ticker, onClick = onTickerClick)
        }
      }
    }
    AnimatedVisibility(
      visible = showScrollToTop,
      enter = fadeIn(),
      exit = fadeOut(),
      modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
    ) {
      ScrollToTopButton(onClick = { scope.launch { listState.animateScrollToItem(0) } })
    }
  }
}

@Composable
private fun OptimizedLiveHeader(count: Int, pulse: () -> Float, alpha: () -> Float) {
  Text(
    text = "● AO VIVO — $count ativos",
    style = MaterialTheme.typography.titleMedium,
    color = LabColors.Optimized,
    modifier = Modifier
      .padding(start = 16.dp, top = 8.dp, bottom = 8.dp)
      // As lambdas rodam na fase de DESENHO: sem recomposição, sem novo layout. Só a camada muda.
      .graphicsLayer {
        val scale = pulse()
        scaleX = scale
        scaleY = scale
        this.alpha = alpha()
      },
  )
}

@Composable
private fun OptimizedTickerRow(ticker: TickerUi, onClick: (String) -> Unit) = trace("Dashboard:OptimizedRow") {
  // ✅ 4. Nenhum cálculo aqui: TickerUi já chega pronto. Linha que não mudou é PULADA (parâmetros iguais).
  Card(
    Modifier
      .fillMaxWidth()
      .padding(horizontal = 16.dp, vertical = 4.dp)
      .clickable { onClick(ticker.symbol) },
  ) {
    Column(Modifier.padding(12.dp)) {
      Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(ticker.symbol, style = MaterialTheme.typography.bodyMedium)
        Text(ticker.price, style = MaterialTheme.typography.bodyMedium)
        Text(
          ticker.change,
          style = MaterialTheme.typography.bodyMedium,
          color = if (ticker.isUp) LabColors.Optimized else LabColors.Janky,
        )
        Text(ticker.volatility, style = MaterialTheme.typography.bodySmall)
      }
      // ✅ 5. Path criado só quando o tamanho ou os pontos mudam (drawWithCache), nunca por frame.
      SparklineChart(
        sparkline = ticker.sparkline,
        color = if (ticker.isUp) LabColors.Optimized else LabColors.Janky,
        modifier = Modifier.fillMaxWidth().height(48.dp),
      )
    }
  }
}
```

`presentation/screen/DashboardScreen.kt`: Route (stateful) e Screen (stateless):

```kotlin
package com.br.androidbenchmark.feature.dashboard.presentation.screen

import androidx.activity.compose.ReportDrawnWhen
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.br.androidbenchmark.core.common.ObserveAsEvents
import com.br.androidbenchmark.core.common.PerfMode
import com.br.androidbenchmark.core.designsystem.AppTheme
import com.br.androidbenchmark.core.designsystem.LabScaffold
import com.br.androidbenchmark.feature.dashboard.domain.repository.TickerRepository
import com.br.androidbenchmark.feature.dashboard.presentation.component.JankyDashboard
import com.br.androidbenchmark.feature.dashboard.presentation.component.OptimizedDashboard
import com.br.androidbenchmark.feature.dashboard.presentation.effect.DashboardEffect
import com.br.androidbenchmark.feature.dashboard.presentation.event.DashboardEvent
import com.br.androidbenchmark.feature.dashboard.presentation.state.DashboardUiState
import com.br.androidbenchmark.feature.dashboard.presentation.state.Sparkline
import com.br.androidbenchmark.feature.dashboard.presentation.state.TickerUi
import com.br.androidbenchmark.feature.dashboard.presentation.viewmodel.DashboardViewModel
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.launch

/**
 * Route = cola com o Android: cria o ViewModel, coleta estado e efeitos, avisa o TTFD.
 * Recebe dependências prontas (DI manual): a feature não conhece o AppContainer.
 */
@Composable
fun DashboardRoute(repository: TickerRepository, initialMode: PerfMode, onBack: () -> Unit) {
  val viewModel: DashboardViewModel = viewModel { DashboardViewModel(repository, initialMode) }
  val state by viewModel.state.collectAsStateWithLifecycle()
  val snackbar = remember { SnackbarHostState() }
  val scope = rememberCoroutineScope()

  ObserveAsEvents(viewModel.effects) { effect ->
    when (effect) {
      is DashboardEffect.ShowMessage -> scope.launch { snackbar.showSnackbar(effect.text) }
    }
  }

  // TTFD: "a tela está útil" = os dados chegaram. O Macrobenchmark lê isso como timeToFullDisplayMs.
  ReportDrawnWhen { state !is DashboardUiState.Loading }

  LabScaffold(
    title = "Dashboard",
    mode = state.mode,
    onToggleMode = { viewModel.onEvent(DashboardEvent.ToggleMode) },
    onBack = onBack,
    snackbarHostState = snackbar,
  ) {
    DashboardScreen(state = state, onEvent = viewModel::onEvent)
  }
}

/** Screen = função pura do estado. Sem ViewModel, sem Android: dá para usar em @Preview e em testes. */
@Composable
fun DashboardScreen(state: DashboardUiState, onEvent: (DashboardEvent) -> Unit, modifier: Modifier = Modifier) {
  when (state) {
    is DashboardUiState.Loading -> Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
      CircularProgressIndicator()
    }
    is DashboardUiState.JankyContent -> JankyDashboard(
      tickers = state.tickers,
      onTickerClick = { onEvent(DashboardEvent.TickerClicked(it)) },
      modifier = modifier,
    )
    is DashboardUiState.OptimizedContent -> OptimizedDashboard(
      tickers = state.tickers,
      onTickerClick = { onEvent(DashboardEvent.TickerClicked(it)) },
      modifier = modifier,
    )
  }
}

@Preview(showBackground = true)
@Composable
private fun DashboardScreenPreview() {
  val sample = TickerUi("t0", "PETR4", "R$ 38,45", "+1,20%", true, "σ30 0,412", Sparkline(floatArrayOf(0f, 0.4f, 0.2f, 1f)))
  AppTheme { DashboardScreen(DashboardUiState.OptimizedContent(persistentListOf(sample, sample.copy(id = "t1"))), onEvent = {}) }
}
```

Teste do ViewModel. `feature/dashboard/src/test/kotlin/…/feature/dashboard/presentation/viewmodel/DashboardViewModelTest.kt`
(o `MainDispatcherRule` já está no esqueleto):

```kotlin
package com.br.androidbenchmark.feature.dashboard.presentation.viewmodel

import app.cash.turbine.test
import com.br.androidbenchmark.core.common.PerfMode
import com.br.androidbenchmark.feature.dashboard.domain.model.PriceHistory
import com.br.androidbenchmark.feature.dashboard.domain.model.Ticker
import com.br.androidbenchmark.feature.dashboard.domain.repository.TickerRepository
import com.br.androidbenchmark.feature.dashboard.presentation.event.DashboardEvent
import com.br.androidbenchmark.feature.dashboard.presentation.state.DashboardUiState
import com.br.androidbenchmark.feature.dashboard.testing.MainDispatcherRule
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class DashboardViewModelTest {

  @get:Rule
  val mainRule = MainDispatcherRule()

  private class FakeRepository : TickerRepository {
    val flow = MutableSharedFlow<List<Ticker>>(replay = 1)
    override fun tickers(): Flow<List<Ticker>> = flow
  }

  private fun ticker(id: String, vararg prices: Double) = Ticker(id, id.uppercase(), PriceHistory(prices))
  private val series = DoubleArray(40) { 10.0 + it % 3 }

  @Test
  fun `modo otimizado entrega modelos de tela prontos`() = runTest {
    val repo = FakeRepository()
    val vm = DashboardViewModel(repo, PerfMode.OPTIMIZED, mainRule.testDispatcher)
    vm.state.test {
      assertTrue(awaitItem() is DashboardUiState.Loading)
      repo.flow.emit(listOf(ticker("petr4", *series)))
      val content = awaitItem() as DashboardUiState.OptimizedContent
      assertEquals("PETR4", content.tickers.single().symbol)
      assertEquals("R$ 10,00", content.tickers.single().price) // formatado em pt-BR, fora da UI
    }
  }

  @Test
  fun `ticker que nao mudou reaproveita a MESMA instancia de TickerUi`() = runTest {
    val repo = FakeRepository()
    val vm = DashboardViewModel(repo, PerfMode.OPTIMIZED, mainRule.testDispatcher)
    val unchanged = ticker("vale3", *series)
    vm.state.test {
      skipItems(1)
      repo.flow.emit(listOf(unchanged, ticker("petr4", *series)))
      val first = (awaitItem() as DashboardUiState.OptimizedContent).tickers
      repo.flow.emit(listOf(unchanged, ticker("petr4", *series.copyOf().also { it[39] = 99.0 })))
      val second = (awaitItem() as DashboardUiState.OptimizedContent).tickers
      assertSame(first[0], second[0]) // cache acertou: nem recalculou, nem alocou
      assertEquals("R$ 99,00", second[1].price)
    }
  }

  @Test
  fun `alternar o modo troca o tipo de conteudo`() = runTest {
    val repo = FakeRepository()
    val vm = DashboardViewModel(repo, PerfMode.JANKY, mainRule.testDispatcher)
    vm.state.test {
      skipItems(1)
      repo.flow.emit(listOf(ticker("petr4", *series)))
      assertTrue(awaitItem() is DashboardUiState.JankyContent)
      vm.onEvent(DashboardEvent.ToggleMode)
      assertTrue(awaitItem() is DashboardUiState.OptimizedContent)
    }
  }
}
```

Ligue no `:app`. `AppContainer`:

```kotlin
val tickerRepository: TickerRepository by lazy { FakeTickerRepository() }
```

`AppNavigation`:

```kotlin
entry<DashboardKey> { DashboardRoute(container.tickerRepository, it.mode, onBack = back) }
```

**Os sete erros e as sete correções:**

| # | `JANKY` | `OPTIMIZED` | Por que funciona |
|---|---|---|---|
| 1 | `val pulse by animateFloat(…)` lido no corpo | `State<Float>` passado adiante, lido em `graphicsLayer {}` | Leitura na fase de desenho não invalida composição nem layout |
| 2 | `alpha` e `showScrollToTop` calculados do scroll na composição | `derivedStateOf` para o Boolean; lambda no `graphicsLayer` para o alpha | `derivedStateOf` só ajuda quando a **saída** muda menos que a entrada (discreta). Para saída contínua, adie a leitura |
| 3 | `items(tickers)` sem `key` | `key = { it.id }`, `contentType` | Identidade estável: mover/inserir não recompõe tudo e o estado do item não "pula" para o vizinho |
| 4 | `pulse` como parâmetro de cada linha | Linha só recebe `TickerUi` | Parâmetros iguais (mesma instância) = linha pulada |
| 5 | `MovingVolatility.naive` dentro da linha | Welford no ViewModel, em `Default`, com cache | Cálculo fora do frame e só para quem mudou |
| 6 | `"%.2f".format(…)` por frame, sem `Locale` | Texto pronto no `TickerUi`, `Locale("pt","BR")` | Sem alocação por frame. E o `JANKY` mostra `124.54` em vez de `124,54`: um bug de i18n de brinde |
| 7 | `Path()`/`Stroke` e min/max no `Canvas` | `drawWithCache` + `Sparkline` pré-normalizada | Alocação no draw gera GC durante animação |

> **Sobre estabilidade e strong skipping.** O PDF dizia que `List<T>` "instável" era a causa principal de
> recomposição. Desde o Kotlin 2.0.20 o *strong skipping* vem ligado: parâmetros instáveis também podem
> ser pulados, comparados por **identidade** (`===`). Então `List<Ticker>` nova a cada segundo nunca é
> igual à anterior, e `ImmutableList`/`@Immutable` passam a importar porque permitem comparar por
> **`equals`**. O que mais pesa aqui é o item 4: a linha recebia um valor que muda a cada frame.

✅ **Como verificar:**

```bash
./gradlew :feature:dashboard:testDebugUnitTest
```

No app, com o Layout Inspector: em `OPTIMIZED`, só as ~10 linhas que mudaram recompõem por segundo, e o
cabeçalho pulsa sem recompor. O número de verdade vem no passo 10.

💥 **Quebre de propósito:** no `OptimizedTickerRow`, receba também `pulse: Float` (sem usar). As linhas
voltam a recompor em todo frame? Agora troque `items(…, key = { it.id })` por `items(tickers)` e role a
lista enquanto ela atualiza: há diferença visível? E no contador de recomposições?

🎤 **Entrevista:** fases e leitura adiada → [Q13](../02_perguntas_e_respostas.md#q13--fases-do-compose-e-leitura-adiada); estabilidade e strong skipping → [Q14](../02_perguntas_e_respostas.md#q14--estabilidade-skipping-strong-skipping);
`derivedStateOf` → [Q15](../02_perguntas_e_respostas.md#q15--derivedstateof); `key` e `contentType` → [Q16](../02_perguntas_e_respostas.md#q16--key-e-contenttype).

---

## Passo 10: Macrobenchmark de scroll (`FrameTimingMetric`)

🎯 **Objetivo:** medir o jank do dashboard como o usuário sente, num app release instalado, e comparar
os dois modos com números.

📚 **Conceito:** o Macrobenchmark roda **em outro processo**, instala o app release, dirige a UI com
UiAutomator e lê o trace do sistema. `FrameTimingMetric` reporta `frameDurationCpuMs` (quanto o frame
custou na CPU) e `frameOverrunMs` (quanto passou do prazo; negativo = sobrou tempo) em P50/P90/P95/P99.
Veja [teoria §5](../01_teoria.md#5-macrobenchmark).

🛠️ **Implementação.**

O `:benchmark:macro` já está configurado (`com.android.test`, `targetProjectPath = ":app"`). O
`MainActivity` do esqueleto já expõe os `testTag` como resource-id:

```kotlin
Box(Modifier.semantics { testTagsAsResourceId = true }) { AppNavigation(container, initialKeys) }
```

Sem isso o UiAutomator não acha `By.res("ticker_list")`: tags do Compose não são views.

`benchmark/macro/src/main/kotlin/com/br/androidbenchmark/benchmark/macro/Labs.kt`: o contrato da Intent
num lugar só:

```kotlin
package com.br.androidbenchmark.benchmark.macro

import android.content.Intent
import androidx.benchmark.macro.MacrobenchmarkScope

const val PACKAGE_NAME = "com.br.androidbenchmark"

/** Abre um lab direto pela Intent (mesmo contrato de MainActivity.EXTRA_LAB / EXTRA_MODE). */
fun MacrobenchmarkScope.startLab(lab: String, mode: String) {
  val intent = Intent().apply {
    setClassName(PACKAGE_NAME, "$PACKAGE_NAME.MainActivity")
    putExtra("lab", lab)
    putExtra("mode", mode)
  }
  startActivityAndWait(intent)
}
```

`benchmark/macro/…/benchmark/macro/DashboardScrollBenchmark.kt`:

```kotlin
package com.br.androidbenchmark.benchmark.macro

import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DashboardScrollBenchmark {

  @get:Rule
  val rule = MacrobenchmarkRule()

  @Test
  fun scrollJanky() = scroll("janky")

  @Test
  fun scrollOptimized() = scroll("optimized")

  private fun scroll(mode: String) = rule.measureRepeated(
    packageName = PACKAGE_NAME,
    metrics = listOf(FrameTimingMetric()), // frameDurationCpuMs e frameOverrunMs (P50/P90/P95/P99)
    compilationMode = CompilationMode.DEFAULT,
    startupMode = StartupMode.WARM,
    iterations = 5,
    // Abrir a tela NÃO entra na medição: o setupBlock prepara, o measureBlock é só o scroll.
    setupBlock = {
      pressHome()
      startLab("dashboard", mode)
      device.wait(Until.hasObject(By.res("ticker_list")), 5_000)
    },
  ) {
    val list = device.findObject(By.res("ticker_list"))
    list.setGestureMargin(device.displayWidth / 5) // longe das bordas: não dispara o "voltar" por gesto
    repeat(3) {
      list.fling(Direction.DOWN)
      device.waitForIdle()
      list.fling(Direction.UP)
      device.waitForIdle()
    }
  }
}
```

`setupBlock` × `measureBlock`: abrir a tela fica **fora** da medição. O trace analisado é só o do bloco
medido.

✅ **Como verificar:**

```bash
./gradlew :benchmark:macro:connectedBenchmarkReleaseAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=com.br.androidbenchmark.benchmark.macro.DashboardScrollBenchmark
```

Resultado no emulador (5 iterações, 3 flings para baixo e para cima, com Baseline Profile):

| Métrica | `JANKY` | `OPTIMIZED` |
|---|---:|---:|
| `frameDurationCpuMs` P50 | 17,2 ms | **6,1 ms** |
| `frameDurationCpuMs` P90 | 19,9 ms | 20,3 ms |
| `frameDurationCpuMs` P99 | 22,4 ms | 24,0 ms |
| `frameOverrunMs` P50 | **+2,1 ms** (o frame típico perde o prazo) | **−6,3 ms** (sobram 6 ms) |
| `frameOverrunMs` P90 | +4,7 ms | +5,4 ms |

Leia como um engenheiro, não como um vendedor:

- **O frame típico (P50) ficou ~3× mais barato** e passou de "estoura o prazo" para "sobram 6 ms". É o
  ganho das correções 1 a 7: no `JANKY`, todo frame recompõe as linhas visíveis por causa do `pulse`.
- **A cauda (P90/P99) não melhorou no emulador.** Os frames lentos do `OPTIMIZED` acontecem quando o fling
  traz linhas novas: compor um card do zero + a GPU emulada. Isso é trabalho legítimo, não o bug que
  corrigimos. Não esconda esse dado: abra o trace de uma iteração `scrollOptimized`, ache os
  `Choreographer#doFrame` mais longos e veja o que há dentro (dica: `Compose:recompose` de itens novos,
  `RenderThread`). Num aparelho físico a cauda é bem diferente; meça lá antes de concluir.
- `frameCount` difere muito entre os modos (≈1.840 × ≈660) porque o `JANKY` recompõe e redesenha a cada
  vsync enquanto o `waitForIdle` espera. Compare **distribuições por frame**, não totais.

Cada iteração gera um `.perfetto-trace` em `benchmark/macro/build/outputs/connected_android_test_additional_output/`.
Abra um de cada modo em [ui.perfetto.dev](https://ui.perfetto.dev), procure o processo do app e compare
as fatias `Choreographer#doFrame`: no `JANKY`, dentro delas, as seções `Dashboard:JankyRow`.

💥 **Quebre de propósito:** troque `CompilationMode.DEFAULT` por `CompilationMode.None()` e rode de novo.
Quanto do jank era código interpretado/JIT e não o seu código? (Isso prepara o passo 13.)

🎤 **Entrevista:** "Como ler o resultado do `FrameTimingMetric` e um trace do Perfetto?" → [Q17](../02_perguntas_e_respostas.md#q17--ler-frametimingmetric-e-perfetto).

---

## Passo 11: animações e as fases do Compose

🎯 **Objetivo:** provar, com um teste determinístico, que ler o estado na fase errada recompõe a tela a
cada frame, e que passar uma lambda resolve.

📚 **Conceito:** um frame do Compose tem três fases: **composição** (o que mostrar), **layout** (onde e
de que tamanho) e **desenho** (como). Ler um `State` numa fase invalida *aquela fase em diante*.
`Modifier.offset(y = valor.dp)` lê na composição; `Modifier.offset { IntOffset(…) }` lê no layout;
`graphicsLayer {}` e `drawWithCache { onDrawBehind {} }` leem no desenho. Veja [teoria §7](../01_teoria.md#7-renderização-e-jank-no-compose).

🛠️ **Implementação.**

`feature/animation/…/presentation/state/AnimationUiState.kt`, `event/AnimationEvent.kt`,
`viewmodel/AnimationViewModel.kt`:

```kotlin
package com.br.androidbenchmark.feature.animation.presentation.state

import com.br.androidbenchmark.core.common.PerfMode

/** Animando ou pausado: estados exclusivos. O modo vale para os dois. */
sealed class AnimationUiState {
  abstract val mode: PerfMode

  data class Running(override val mode: PerfMode) : AnimationUiState()
  data class Paused(override val mode: PerfMode) : AnimationUiState()
}
```

```kotlin
package com.br.androidbenchmark.feature.animation.presentation.event

sealed interface AnimationEvent {
  data object ToggleMode : AnimationEvent
  data object TogglePause : AnimationEvent
}
```

```kotlin
package com.br.androidbenchmark.feature.animation.presentation.viewmodel

import androidx.lifecycle.ViewModel
import com.br.androidbenchmark.core.common.PerfMode
import com.br.androidbenchmark.feature.animation.presentation.event.AnimationEvent
import com.br.androidbenchmark.feature.animation.presentation.state.AnimationUiState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * O valor da animação (fase, deslocamento) NÃO mora aqui: é estado de UI de alta frequência.
 * Passar 60 valores/s por um StateFlow do ViewModel seria recompor a tela a cada frame "por arquitetura".
 */
class AnimationViewModel(initialMode: PerfMode) : ViewModel() {

  private val _state = MutableStateFlow<AnimationUiState>(AnimationUiState.Running(initialMode))
  val state: StateFlow<AnimationUiState> = _state.asStateFlow()

  fun onEvent(event: AnimationEvent) {
    _state.update { current ->
      when (event) {
        AnimationEvent.ToggleMode -> when (current) {
          is AnimationUiState.Running -> AnimationUiState.Running(current.mode.toggled())
          is AnimationUiState.Paused -> AnimationUiState.Paused(current.mode.toggled())
        }
        AnimationEvent.TogglePause -> when (current) {
          is AnimationUiState.Running -> AnimationUiState.Paused(current.mode)
          is AnimationUiState.Paused -> AnimationUiState.Running(current.mode)
        }
      }
    }
  }
}
```

`presentation/component/AnimationLab.kt`:

```kotlin
package com.br.androidbenchmark.feature.animation.presentation.component

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.tracing.trace
import com.br.androidbenchmark.core.common.PerfMode
import com.br.androidbenchmark.core.common.TestTags
import com.br.androidbenchmark.core.designsystem.LabColors
import kotlin.math.PI
import kotlin.math.sin

/** Duas animações infinitas (onda e "quique"), lidas na fase errada ou na certa conforme o modo. */
@Composable
fun AnimationLab(mode: PerfMode, running: Boolean, modifier: Modifier = Modifier) {
  Column(modifier.fillMaxWidth().padding(16.dp).testTag(TestTags.ANIMATION_LAB)) {
    if (!running) {
      Text("Pausado", style = MaterialTheme.typography.titleMedium)
      return@Column
    }
    val transition = rememberInfiniteTransition(label = "lab")
    val phase: State<Float> = transition.animateFloat(
      initialValue = 0f,
      targetValue = (2 * PI).toFloat(),
      animationSpec = infiniteRepeatable(tween(1_500, easing = LinearEasing), RepeatMode.Restart),
      label = "phase",
    )
    val bounce: State<Float> = transition.animateFloat(
      initialValue = -12f,
      targetValue = 12f,
      animationSpec = infiniteRepeatable(tween(800, easing = FastOutSlowInEasing), RepeatMode.Reverse),
      label = "bounce",
    )
    when (mode) {
      PerfMode.JANKY -> {
        // ❌ `.value` AQUI = leitura na fase de COMPOSIÇÃO: este escopo e os filhos recompõem todo frame.
        JankyBouncingHeader(bounceDp = bounce.value)
        Spacer(Modifier.height(16.dp))
        JankyWaveChart(phase = phase.value)
      }
      PerfMode.OPTIMIZED -> {
        // ✅ Passamos "como ler" (lambda), não "o valor". Ninguém lê durante a composição.
        OptimizedBouncingHeader(bounceDp = { bounce.value })
        Spacer(Modifier.height(16.dp))
        OptimizedWaveChart(phase = { phase.value })
      }
    }
  }
}

private val HeaderShape = RoundedCornerShape(12.dp)

@Composable
private fun JankyBouncingHeader(bounceDp: Float) = trace("AnimationLab:JankyHeader") {
  // ❌ Brush novo a cada recomposição (e há uma por frame).
  val gradient = Brush.horizontalGradient(listOf(Color(0xFFB71C1C), Color(0xFFD32F2F)))
  Box(
    Modifier
      .offset(y = bounceDp.dp) // ❌ valor já lido na composição: composição + layout + desenho por frame
      .fillMaxWidth()
      .background(gradient, HeaderShape)
      .padding(16.dp),
  ) {
    Text("Alerta de volatilidade (${bounceDp.toInt()} dp)", color = Color.White)
  }
}

@Composable
private fun JankyWaveChart(phase: Float) = trace("AnimationLab:JankyWave") {
  Canvas(Modifier.fillMaxWidth().height(120.dp)) {
    val path = Path() // ❌ alocação por frame
    val midY = size.height / 2f
    var x = 0f
    path.moveTo(0f, midY + sin(phase).toFloat() * midY * 0.8f)
    while (x <= size.width) {
      path.lineTo(x, midY + sin(x / size.width * 4 * PI + phase).toFloat() * midY * 0.8f)
      x += 5f
    }
    drawPath(path, LabColors.Janky, style = Stroke(width = 6f))
  }
}

@Composable
private fun OptimizedBouncingHeader(bounceDp: () -> Float) = trace("AnimationLab:OptimizedHeader") {
  val gradient = remember { Brush.horizontalGradient(listOf(Color(0xFF1B5E20), Color(0xFF388E3C))) }
  Box(
    Modifier
      // ✅ offset COM LAMBDA: o valor é lido na fase de LAYOUT (posicionamento). Pula a composição.
      //    Alternativa ainda mais barata: graphicsLayer { translationY = ... } (só desenho).
      .offset { IntOffset(x = 0, y = bounceDp().dp.roundToPx()) }
      .fillMaxWidth()
      .background(gradient, HeaderShape)
      .padding(16.dp),
  ) {
    Text("Volatilidade estável (zero recomposição)", color = Color.White)
  }
}

@Composable
private fun OptimizedWaveChart(phase: () -> Float) = trace("AnimationLab:OptimizedWave") {
  Spacer(
    Modifier
      .fillMaxWidth()
      .height(120.dp)
      .drawWithCache {
        // ✅ Alocados uma vez por tamanho. Ler phase() AQUI (fora do onDraw) recriaria o cache a cada frame.
        val path = Path()
        val stroke = Stroke(width = 6f)
        onDrawBehind {
          path.reset() // reaproveita a memória do Path
          val current = phase() // ✅ leitura na fase de DESENHO: só o desenho é invalidado
          val midY = size.height / 2f
          var x = 0f
          path.moveTo(0f, midY + sin(current).toFloat() * midY * 0.8f)
          while (x <= size.width) {
            path.lineTo(x, midY + sin(x / size.width * 4 * PI + current).toFloat() * midY * 0.8f)
            x += 5f
          }
          drawPath(path, LabColors.Optimized, style = stroke)
        }
      },
  )
}
```

> Cuidado com o import: `State` é `androidx.compose.runtime.State`. Existe um `State` em
> `androidx.compose.animation.core` que é um typealias privado; a IDE às vezes sugere o errado.

`presentation/screen/AnimationScreen.kt`:

```kotlin
package com.br.androidbenchmark.feature.animation.presentation.screen

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.br.androidbenchmark.core.common.PerfMode
import com.br.androidbenchmark.core.designsystem.AppTheme
import com.br.androidbenchmark.core.designsystem.LabScaffold
import com.br.androidbenchmark.feature.animation.presentation.component.AnimationLab
import com.br.androidbenchmark.feature.animation.presentation.event.AnimationEvent
import com.br.androidbenchmark.feature.animation.presentation.state.AnimationUiState
import com.br.androidbenchmark.feature.animation.presentation.viewmodel.AnimationViewModel

@Composable
fun AnimationRoute(initialMode: PerfMode, onBack: () -> Unit) {
  val viewModel: AnimationViewModel = viewModel { AnimationViewModel(initialMode) }
  val state by viewModel.state.collectAsStateWithLifecycle()
  LabScaffold(
    title = "Animações e fases",
    mode = state.mode,
    onToggleMode = { viewModel.onEvent(AnimationEvent.ToggleMode) },
    onBack = onBack,
  ) {
    AnimationScreen(state = state, onEvent = viewModel::onEvent)
  }
}

@Composable
fun AnimationScreen(state: AnimationUiState, onEvent: (AnimationEvent) -> Unit, modifier: Modifier = Modifier) {
  Column(modifier.padding(16.dp)) {
    Text(
      "Abra o Layout Inspector com \"Show Recomposition Counts\" e alterne o modo.",
      style = MaterialTheme.typography.bodySmall,
    )
    OutlinedButton(onClick = { onEvent(AnimationEvent.TogglePause) }) {
      Text(if (state is AnimationUiState.Running) "Pausar" else "Retomar")
    }
    AnimationLab(mode = state.mode, running = state is AnimationUiState.Running)
  }
}

@Preview(showBackground = true)
@Composable
private fun AnimationScreenPreview() {
  AppTheme { AnimationScreen(AnimationUiState.Running(PerfMode.OPTIMIZED), onEvent = {}) }
}
```

**O teste.** O PDF propunha um microbenchmark chamando `measure()`/`layout()` e assumia que isso
recompunha. Não recompõe: quem recompõe é o `Recomposer`, no próximo frame. Aqui o relógio de frames é
controlado pelo teste e contamos trabalho, não tempo.
`feature/animation/src/androidTest/kotlin/com/br/androidbenchmark/feature/animation/RecompositionCountTest.kt`:

```kotlin
package com.br.androidbenchmark.feature.animation

import androidx.compose.runtime.Recomposer
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.br.androidbenchmark.core.common.PerfMode
import com.br.androidbenchmark.feature.animation.presentation.component.AnimationLab
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Substitui o "microbenchmark de recomposição" do PDF (que chamava measure()/layout() e assumia
 * que isso recompõe: não recompõe, quem recompõe é o Recomposer no próximo frame).
 *
 * Aqui o RELÓGIO é nosso: avançamos 60 frames e lemos quantas vezes o Recomposer aplicou mudanças.
 * Não mede tempo (instável), mede TRABALHO (determinístico). Ótimo para o CI.
 */
@RunWith(AndroidJUnit4::class)
class RecompositionCountTest {

  @get:Rule
  val compose = createComposeRule()

  private fun recompositionsDuring60Frames(mode: PerfMode): Long {
    compose.mainClock.autoAdvance = false
    compose.setContent { AnimationLab(mode = mode, running = true) }
    compose.mainClock.advanceTimeByFrame() // primeiro frame: composição inicial
    val before = changeCount()
    repeat(60) { compose.mainClock.advanceTimeByFrame() }
    return changeCount() - before
  }

  private fun changeCount(): Long = compose.runOnIdle {
    Recomposer.runningRecomposers.value.sumOf { it.changeCount }
  }

  @Test
  fun janky_recompoeEmTodoFrame() {
    val count = recompositionsDuring60Frames(PerfMode.JANKY)
    assertTrue("esperava ~60, veio $count", count >= 55)
  }

  @Test
  fun optimized_naoRecompoeDuranteAAnimacao() {
    val count = recompositionsDuring60Frames(PerfMode.OPTIMIZED)
    assertTrue("esperava ~0, veio $count", count <= 2)
  }
}
```

E o Macrobenchmark com `TraceSectionMetric`.
`benchmark/macro/…/benchmark/macro/AnimationBenchmark.kt`:

```kotlin
package com.br.androidbenchmark.benchmark.macro

import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.ExperimentalMetricApi
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.TraceSectionMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * TraceSectionMetric lê o trace do Perfetto e agrega as seções trace("...") que pusemos no código.
 *  - Mode.Count: QUANTAS vezes a seção rodou (= quantas recomposições daquela função).
 *  - Mode.Sum:   quanto TEMPO somado ela levou.
 * O PDF usava Mode.Sum e lia o resultado como contagem: são métricas diferentes.
 */
@OptIn(ExperimentalMetricApi::class)
@RunWith(AndroidJUnit4::class)
class AnimationBenchmark {

  @get:Rule
  val rule = MacrobenchmarkRule()

  private fun metrics(prefix: String) = listOf(
    FrameTimingMetric(),
    // Cada métrica precisa de um `label` próprio: as duas leituras da mesma seção gerariam nomes iguais.
    TraceSectionMetric("AnimationLab:${prefix}Wave", TraceSectionMetric.Mode.Count, label = "wave"),
    TraceSectionMetric("AnimationLab:${prefix}Wave", TraceSectionMetric.Mode.Sum, label = "waveTime"),
    TraceSectionMetric("Recomposer:recompose", TraceSectionMetric.Mode.Count, label = "recompose"), // seção do Compose
  )

  @Test
  fun animateJanky() = animate("janky", "Janky")

  @Test
  fun animateOptimized() = animate("optimized", "Optimized")

  private fun animate(mode: String, prefix: String) = rule.measureRepeated(
    packageName = PACKAGE_NAME,
    metrics = metrics(prefix),
    compilationMode = CompilationMode.DEFAULT,
    startupMode = StartupMode.WARM,
    iterations = 5,
    setupBlock = { pressHome() },
  ) {
    startLab("animation", mode)
    Thread.sleep(3_000) // 3 s de animação (~180 frames a 60 Hz) dentro da janela medida
  }
}
```

Ligue no `:app` (`AppNavigation`):

```kotlin
entry<AnimationKey> { AnimationRoute(it.mode, onBack = back) }
```

✅ **Como verificar:**

```bash
./gradlew :feature:animation:connectedDebugAndroidTest       # ~60 recomposições × 0–2 em 60 frames
./gradlew :benchmark:macro:connectedBenchmarkReleaseAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=com.br.androidbenchmark.benchmark.macro.AnimationBenchmark
```

Resultado no emulador (3 s de animação por iteração, mediana de 5):

| Métrica | `JANKY` | `OPTIMIZED` |
|---|---:|---:|
| `waveCount` (quantas vezes `JankyWave`/`OptimizedWave` **compôs**) | **197** | **1** |
| `waveTimeSumMs` (tempo somado dessas composições) | 1,5 ms | 0 ms |
| `recomposeCount` (`Recomposer:recompose`) | 197 | 198 |
| `frameDurationCpuMs` P90 | 18,6 ms | **8,9 ms** |

Três lições escondidas nessa tabela:

1. **Contagem × soma.** A onda sabotada compôs 197 vezes, mas o tempo somado da *composição* dela é só
   1,5 ms. O custo de verdade está no que a recomposição dispara depois (layout, desenho, o `Path` novo a
   cada frame), e aparece no P90 do frame: 18,6 × 8,9 ms. Por isso o PDF errava ao ler `Mode.Sum` como
   "quantidade": as duas medidas respondem perguntas diferentes, e você quase sempre quer as duas.
2. **`Recomposer:recompose` não conta recomposições.** Ele marca cada frame que o `Recomposer` processa,
   inclusive os que só avançam a animação. Deu ~197 nos dois modos. Métrica que não separa o bom do ruim
   não serve de critério: por isso o código tem seções `trace("AnimationLab:…")` próprias.
3. **`label`.** Na primeira execução o benchmark falhou com `Multiple metrics produced measurements with
   overlapping names`: o `Mode.Sum` também publica uma contagem, e as duas métricas da mesma seção geravam
   o mesmo nome. Cada `TraceSectionMetric` precisa de um `label` distinto.

O teste de contagem de recomposição é o que vai para o CI: é determinístico (não depende de clock de CPU)
e quebra no PR que reintroduzir a leitura na composição.

💥 **Quebre de propósito:** no `OptimizedBouncingHeader`, troque `offset { IntOffset(0, …) }` por
`offset(y = bounceDp().dp)`. O teste de recomposição pega? (Deveria: agora a lambda é chamada durante a
composição.) E se você trocar o `drawWithCache` da onda por um `Canvas` que lê `phase()`? Recompõe ou
só redesenha?

🎤 **Entrevista:** "Explique as fases do Compose e como adiar uma leitura." → [Q13](../02_perguntas_e_respostas.md#q13--fases-do-compose-e-leitura-adiada).

---

## Passo 12: cold start (TTID, TTFD e o `Application` gordo)

🎯 **Objetivo:** sabotar o `Application.onCreate` com três erros clássicos, medir o cold start e
corrigir.

📚 **Conceito:** cold start = processo criado do zero: `ContentProvider`s → `Application.onCreate` →
`Activity.onCreate` → primeiro frame (**TTID**) → dados na tela (**TTFD**, quando o app chama
`reportFullyDrawn`). Tudo o que roda síncrono no `Application.onCreate` atrasa **todas** as telas, até
as que não usam aquilo. Veja [teoria §6](../01_teoria.md#6-startup).

🛠️ **Implementação.**

**Por que build e não runtime?** O PDF tinha um `var isOptimizedMode` no `Application`. Ele é lido no
`onCreate`, antes de qualquer tela existir: não há como mudá-lo a tempo. Aqui o experimento é escolhido
no build: `app/build.gradle.kts` já tem

```kotlin
buildConfigField("boolean", "JANKY_STARTUP", providers.gradleProperty("jankyStartup").getOrElse("false"))
```

`app/…/startup/JankyStartup.kt`:

```kotlin
package com.br.androidbenchmark.startup

import android.content.Context
import androidx.tracing.trace
import com.br.androidbenchmark.core.database.PulseDatabase
import com.br.androidbenchmark.core.database.SeedData
import com.br.androidbenchmark.core.engine.parser.TickParser
import com.br.androidbenchmark.di.AppContainer

/**
 * ❌ Tudo SÍNCRONO na main thread, antes da primeira Activity existir.
 * Cada bloco tem um trace(...) para aparecer com nome próprio no Perfetto, logo após bindApplication.
 *
 * Detalhe que separa um experimento de startup útil de um inútil: a sabotagem precisa custar em
 * TODO cold start. A primeira versão deste arquivo semeava o banco "se estiver vazio" e gravava nas
 * prefs sempre os mesmos valores: da 2ª abertura em diante quase nada acontecia (commit() sem
 * mudanças nem toca no disco) e o benchmark mostrou ~9 ms de diferença. Apps reais pagam todo dia:
 * SDKs que inicializam, caches reconstruídos, "último acesso" gravado.
 */
object JankyStartup {

  @Suppress("UNUSED_PARAMETER")
  fun run(context: Context, container: AppContainer) = trace("JankyStartup") {
    // 1. "Reconstrói o cache local" a cada abertura: abre um banco (arquivo + schema) e insere
    //    linha a linha (uma transação por linha) na main thread.
    trace("Startup:CacheRebuild") {
      val db = PulseDatabase.build(context, name = "startup_cache.db", allowMainThreadQueries = true)
      val dao = db.tradeDao()
      dao.clearTrades()
      dao.upsertAssets(SeedData.assets())
      dao.insertOneByOne(SeedData.trades(300))
      db.close()
    }
    // 2. "Aquece" um SDK parseando um lote com o parser de Regex por linha.
    trace("Startup:SdkWarmup") {
      TickParser.parseNaive(List(800) { "SYM:PETR4|PRC:38.45|VOL:15000|TS:1729590000" })
    }
    // 3. 100 commit() com valores novos = 100 escritas SÍNCRONAS (cada uma reescreve o XML inteiro).
    trace("Startup:BlockingPrefs") {
      val prefs = context.getSharedPreferences("janky_config", Context.MODE_PRIVATE)
      val now = System.currentTimeMillis()
      for (i in 1..100) prefs.edit().putLong("last_seen_$i", now + i).commit()
    }
  }
}
```

`app/…/startup/OptimizedStartup.kt`:

```kotlin
package com.br.androidbenchmark.startup

import android.content.Context
import androidx.tracing.trace
import com.br.androidbenchmark.di.AppContainer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * ✅ O caminho crítico do cold start fica vazio. Cada item do JankyStartup tem um destino:
 *  1. Banco: NADA aqui. `database` é `by lazy` e o lab de portfólio semeia em Dispatchers.IO quando abrir.
 *  2. "Warmup" do parser: APAGADO. O código mais rápido é o que não roda; se fosse necessário, iria para
 *     depois do primeiro frame, em background.
 *  3. Preferências: UMA transação, aplicada fora da main (apply() já é assíncrono, mas o edit/IO inicial
 *     de carregar o arquivo não é: por isso a coroutine em IO).
 */
object OptimizedStartup {

  fun run(context: Context, container: AppContainer) {
    container.applicationScope.launch(Dispatchers.IO) {
      trace("Startup:DeferredPrefs") {
        val prefs = context.getSharedPreferences("optimized_config", Context.MODE_PRIVATE)
        prefs.edit().apply { for (i in 1..100) putString("config_$i", "value_$i") }.apply()
      }
    }
  }
}
```

No `JankyPulseApp.onCreate`, troque o comentário do passo 12 por:

```kotlin
if (BuildConfig.JANKY_STARTUP) {
  JankyStartup.run(this, container)
} else {
  OptimizedStartup.run(this, container)
}
```

O TTFD do dashboard já está no `DashboardRoute` do passo 9:

```kotlin
ReportDrawnWhen { state !is DashboardUiState.Loading }
```

> O PDF chamava `ReportDrawnWhen` com dados síncronos, que já estão prontos no primeiro frame: TTFD = TTID
> e a métrica não diz nada. Ele só faz sentido quando "pronto" depende de algo assíncrono.

`benchmark/macro/…/benchmark/macro/StartupBenchmark.kt`:

```kotlin
package com.br.androidbenchmark.benchmark.macro

import androidx.benchmark.macro.BaselineProfileMode
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Cold start: o processo é morto antes de cada iteração. Rode duas vezes para comparar o Application:
 *   ./gradlew :benchmark:macro:connectedBenchmarkReleaseAndroidTest -PjankyStartup=true  (sabotado)
 *   ./gradlew :benchmark:macro:connectedBenchmarkReleaseAndroidTest                       (corrigido)
 */
@RunWith(AndroidJUnit4::class)
class StartupBenchmark {

  @get:Rule
  val rule = MacrobenchmarkRule()

  /** Como o usuário real recebe da Play Store: com o Baseline Profile aplicado (se existir). */
  @Test
  fun coldStartHome() = startup(CompilationMode.DEFAULT) { startActivityAndWait() }

  /** Pior caso (sem nenhuma compilação AOT): mostra quanto o Baseline Profile vale. */
  @Test
  fun coldStartHome_noCompilation() = startup(CompilationMode.None()) { startActivityAndWait() }

  /** Exige o perfil: falha se ele não foi gerado/instalado, em vez de medir outra coisa em silêncio. */
  @Test
  fun coldStartHome_baselineProfile() =
    startup(CompilationMode.Partial(BaselineProfileMode.Require)) { startActivityAndWait() }

  /** TTFD de verdade: a tela só está "pronta" quando os dados chegam (ReportDrawnWhen no Dashboard). */
  @Test
  fun coldStartDashboard_ttfd() = startup(CompilationMode.DEFAULT) { startLab("dashboard", "optimized") }

  private fun startup(mode: CompilationMode, launch: androidx.benchmark.macro.MacrobenchmarkScope.() -> Unit) =
    rule.measureRepeated(
      packageName = PACKAGE_NAME,
      metrics = listOf(StartupTimingMetric()), // timeToInitialDisplayMs e, se houver reportFullyDrawn, timeToFullDisplayMs
      compilationMode = mode,
      startupMode = StartupMode.COLD,
      iterations = 10, // startup varia muito: 5 iterações (como no PDF) dão uma mediana pouco confiável
      setupBlock = { pressHome() },
      measureBlock = launch,
    )
}
```

✅ **Como verificar:**

```bash
# sabotado
./gradlew :benchmark:macro:connectedBenchmarkReleaseAndroidTest -PjankyStartup=true \
  -Pandroid.testInstrumentationRunnerArguments.class=com.br.androidbenchmark.benchmark.macro.StartupBenchmark
# corrigido
./gradlew :benchmark:macro:connectedBenchmarkReleaseAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=com.br.androidbenchmark.benchmark.macro.StartupBenchmark
```

Aqui este projeto tropeçou duas vezes, e as duas valem mais que o número final:

1. **A sabotagem precisa custar em todo cold start.** A primeira versão do `JankyStartup` semeava o banco
   "se estivesse vazio" e gravava nas prefs sempre os mesmos valores. Da 2ª abertura em diante quase nada
   acontecia (`commit()` sem mudança nem toca no disco) e o benchmark mostrou ~9 ms de diferença. A versão
   acima reconstrói um cache e grava valores novos a cada abertura, como SDKs e caches reais fazem.
2. **No emulador, o `StartupTimingMetric` não enxergou o `Application.onCreate`.** Mesmo com a sabotagem
   corrigida, o Macrobenchmark mediu ~100 ms nos dois modos. Abrindo o trace: não havia `bindApplication`
   nem `JankyPulseApp.onCreate`. O buffer do trace estava cheio de eventos `glBindTexture encode` da GPU
   emulada e perdeu o começo do processo. **Sempre confira no trace que as seções que você espera estão
   lá** antes de acreditar numa métrica.

Medição de controle com `am start -W` (10 cold starts, `benchmarkRelease`, mediana do `TotalTime`):

```bash
adb shell am force-stop com.br.androidbenchmark && adb shell am start -W -n com.br.androidbenchmark/.MainActivity
```

| Build | Cold start (mediana) |
|---|---:|
| `-PjankyStartup=true` | **361 ms** |
| padrão (`OptimizedStartup`) | **158 ms** (−56%) |

Num aparelho físico, sem esse problema de buffer, espere ver a diferença também em
`timeToInitialDisplayMs`, e os três blocos sabotados no trace logo depois de `bindApplication` (este
projeto não teve um aparelho físico para confirmar: anote o seu número no README). O `coldStartDashboard_ttfd` mede também
o TTFD: no emulador, TTID ≈ 83 ms e TTFD ≈ 125 ms (a diferença é a primeira emissão do
`FakeTickerRepository` chegando ao `ReportDrawnWhen`).

No trace de uma iteração sabotada, abaixo de `bindApplication` aparecem, em sequência,
`Startup:CacheRebuild`, `Startup:SdkWarmup` e `Startup:BlockingPrefs`. É assim que você acha os
culpados num app real: `trace("…")` nas inicializações e um Macrobenchmark de startup.

💥 **Quebre de propósito:** no `OptimizedStartup`, troque `apply()` por `commit()` *dentro* da coroutine
em IO. Piora o startup? (Não deveria: está fora da main.) Agora volte com `commit()` mas na main.
Por que `apply()` também pode travar a main, no `onPause`/`onStop`? (Procure por `QueuedWork`.)

🎤 **Entrevista:** "Como medir e reduzir o cold start? TTID × TTFD?" → [Q11](../02_perguntas_e_respostas.md#q11--medir-e-reduzir-cold-start-ttid--ttfd).

---

## Passo 13: Baseline Profiles

🎯 **Objetivo:** gerar um Baseline Profile das jornadas críticas e medir quanto ele economiza.

📚 **Conceito:** no primeiro uso, o ART interpreta e compila em JIT; o código "esquenta" aos poucos. Um
Baseline Profile lista as classes e métodos das jornadas críticas; o `profileinstaller` faz o ART
compilá-los **AOT** já na instalação (ou logo depois). O plugin também gera um *startup profile*, que
reorganiza o DEX para o código de startup ficar junto. Veja [teoria §6](../01_teoria.md#6-startup).

🛠️ **Implementação.**

`benchmark/macro/…/benchmark/macro/BaselineProfileGenerator.kt`:

```kotlin
package com.br.androidbenchmark.benchmark.macro

import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Percorre as JORNADAS CRÍTICAS (abrir o app, abrir o dashboard, rolar) e registra as classes e
 * métodos usados. O plugin grava em app/src/release/generated/baselineProfiles/ e o profileinstaller
 * manda o ART compilar AOT esse código já na instalação.
 *   ./gradlew :app:generateBaselineProfile
 */
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {

  @get:Rule
  val rule = BaselineProfileRule()

  @Test
  fun generate() = rule.collect(packageName = PACKAGE_NAME, includeInStartupProfile = true) {
    pressHome()
    startActivityAndWait()
    startLab("dashboard", "optimized")
    device.wait(Until.hasObject(By.res("ticker_list")), 5_000)
    val list = device.findObject(By.res("ticker_list"))
    list.setGestureMargin(device.displayWidth / 5)
    list.fling(Direction.DOWN)
    device.waitForIdle()
    list.fling(Direction.UP)
    device.waitForIdle()
  }
}
```

O `:app` já tem o plugin `androidx.baselineprofile`, a dependência `profileinstaller` e
`"baselineProfile"(project(":benchmark:macro"))`.

✅ **Como verificar:**

```bash
./gradlew :app:generateBaselineProfile
ls app/src/release/generated/baselineProfiles/   # baseline-prof.txt e startup-prof.txt
```

Abra o `baseline-prof.txt`: são linhas como `HSPLcom/br/androidbenchmark/…;->…`
(H = quente, S = startup, P = pós-startup). Versione esse arquivo no Git: ele faz parte do app.

Rode o `StartupBenchmark` de novo. O teste `coldStartHome_baselineProfile` usa
`CompilationMode.Partial(BaselineProfileMode.Require)`: ele **falha** se o perfil não existir, em vez de
medir outra coisa em silêncio.

No emulador, com o perfil gerado (`timeToInitialDisplayMs`, mediana de 10; lembre que nele a métrica não
inclui o `Application.onCreate`, então compare os modos entre si):

| `CompilationMode` | TTID |
|---|---:|
| `None()` (tudo interpretado/JIT) | 102,5 ms |
| `DEFAULT` | 93,9 ms |
| `Partial(BaselineProfileMode.Require)` | **82,5 ms** (−20% contra `None`) |

O `DEFAULT` mede o que a Play Store entrega e depende de quando o ART processou o perfil. O
`Partial(Require)` garante que o perfil foi aplicado. Em aparelhos de entrada, onde o JIT é mais caro, o
ganho costuma ser maior. O perfil também ajuda o scroll: compare o passo 10 com e sem ele.

💥 **Quebre de propósito:** apague o perfil gerado e rode `coldStartHome_baselineProfile`. Ele deve
falhar. Depois gere o perfil percorrendo só a Home (sem o dashboard) e compare o scroll do passo 10.

🎤 **Entrevista:** "O que é um Baseline Profile e como você sabe que ele está funcionando?" → [Q12](../02_perguntas_e_respostas.md#q12--baseline-profiles).

---

## Passo 14: vazamento de memória (listener em singleton)

🎯 **Objetivo:** reproduzir o vazamento mais comum do Android (um objeto de vida longa segurando a
`Activity`), encontrá-lo com o LeakCanary, corrigi-lo pelo **ciclo de vida** e transformar a detecção em
teste.

📚 **Conceito:** um objeto só é coletado se nenhuma *GC root* o alcança. O `LiveQuoteFeed` vive no
`AppContainer` (o processo inteiro). Um listener registrado nele que captura a `Activity` mantém a
`Activity` viva depois do `onDestroy`: a cada rotação, uma `Activity` inteira (views, bitmaps, Compose)
fica presa. `WeakReference`, a solução do PDF, só esconde o sintoma: o listener continua registrado,
recebendo cotações e gastando CPU. A correção é amarrar o registro ao ciclo de vida de quem consome.
Veja [teoria §10](../01_teoria.md#10-vazamentos-de-memória).

🛠️ **Implementação.**

`feature/telemetry/…/domain/model/Quote.kt` e `domain/repository/QuoteRepository.kt` (o repositório é
usado no passo 16):

```kotlin
package com.br.androidbenchmark.feature.telemetry.domain.model

data class Quote(val symbol: String, val price: Double, val serverTimeMs: Long)
```

```kotlin
package com.br.androidbenchmark.feature.telemetry.domain.repository

import com.br.androidbenchmark.feature.telemetry.domain.model.Quote

/** Contrato único; duas implementações (ingênua e com cache + single-flight). O modo escolhe qual. */
interface QuoteRepository {
  suspend fun quote(symbol: String): Quote
}
```

`data/remote/LiveQuoteFeed.kt`: API de listener, como `SensorManager` e muitos SDKs, mais a ponte
segura com `callbackFlow`:

```kotlin
package com.br.androidbenchmark.feature.telemetry.data.remote

import com.br.androidbenchmark.feature.telemetry.domain.model.Quote
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Feed de cotações com API de LISTENER, como SensorManager, LocationManager e muitos SDKs.
 * Vive no AppContainer (o processo inteiro). Tudo que ele referencia também vive o processo inteiro.
 */
class LiveQuoteFeed(private val scope: CoroutineScope, private val intervalMs: Long = 500) {

  fun interface Listener {
    fun onQuote(quote: Quote)
  }

  private val listeners = CopyOnWriteArrayList<Listener>()
  private val _listenerCount = MutableStateFlow(0)
  val listenerCount: StateFlow<Int> = _listenerCount.asStateFlow()
  private var ticker: Job? = null

  fun addListener(listener: Listener) {
    listeners += listener
    _listenerCount.value = listeners.size
    startIfNeeded()
  }

  fun removeListener(listener: Listener) {
    listeners -= listener
    _listenerCount.value = listeners.size
    if (listeners.isEmpty()) {
      ticker?.cancel() // ninguém ouvindo = nenhum trabalho (CPU, rádio, bateria)
      ticker = null
    }
  }

  /** Só para testes: desfaz os vazamentos que o lab provoca de propósito. */
  fun removeAllListeners() = listeners.toList().forEach(::removeListener)

  /**
   * ✅ A ponte segura: callbackFlow registra ao começar a coleta e awaitClose REMOVE quando a coleta
   * termina (tela saiu, escopo cancelado). Impossível esquecer o unregister.
   */
  fun quotes(): Flow<Quote> = callbackFlow {
    val listener = Listener { trySend(it) }
    addListener(listener)
    awaitClose { removeListener(listener) }
  }

  @Synchronized
  private fun startIfNeeded() {
    if (ticker?.isActive == true) return
    ticker = scope.launch {
      var i = 0
      while (isActive) {
        delay(intervalMs)
        val quote = Quote("PETR4", 38.0 + (i++ % 20) / 10.0, System.currentTimeMillis())
        listeners.forEach { it.onQuote(quote) }
      }
    }
  }
}
```

Estado e eventos. `presentation/state/LeakUiState.kt` e `presentation/event/TelemetryEvents.kt` (este
arquivo já traz os eventos do passo 15):

```kotlin
package com.br.androidbenchmark.feature.telemetry.presentation.state

import com.br.androidbenchmark.core.common.PerfMode

/**
 * No modo JANKY a cotação NÃO passa pelo ViewModel: a própria tela registra um listener (é o bug).
 * No OPTIMIZED o ViewModel expõe a cotação como estado.
 */
sealed class LeakUiState {
  abstract val mode: PerfMode
  abstract val listenerCount: Int
  abstract val heapUsedMb: Long?

  data class Janky(override val listenerCount: Int, override val heapUsedMb: Long?) : LeakUiState() {
    override val mode: PerfMode get() = PerfMode.JANKY
  }

  data class Optimized(
    override val listenerCount: Int,
    override val heapUsedMb: Long?,
    val lastQuote: String,
  ) : LeakUiState() {
    override val mode: PerfMode get() = PerfMode.OPTIMIZED
  }
}
```

```kotlin
package com.br.androidbenchmark.feature.telemetry.presentation.event

sealed interface LeakEvent {
  data object ToggleMode : LeakEvent
  data object MeasureHeap : LeakEvent
}

sealed interface SyncEvent {
  data object ToggleMode : SyncEvent
  data object ScheduleSync : SyncEvent
  data object CancelSyncs : SyncEvent
  /** 10 "cards" pedem a mesma cotação ao mesmo tempo. */
  data object FireBurst : SyncEvent
}
```

`presentation/viewmodel/LeakViewModel.kt`:

```kotlin
package com.br.androidbenchmark.feature.telemetry.presentation.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.br.androidbenchmark.core.common.PerfMode
import com.br.androidbenchmark.feature.telemetry.data.remote.LiveQuoteFeed
import com.br.androidbenchmark.feature.telemetry.presentation.event.LeakEvent
import com.br.androidbenchmark.feature.telemetry.presentation.state.LeakUiState
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update

@OptIn(ExperimentalCoroutinesApi::class)
class LeakViewModel(private val feed: LiveQuoteFeed, initialMode: PerfMode) : ViewModel() {

  private val mode = MutableStateFlow(initialMode)
  private val heapUsedMb = MutableStateFlow<Long?>(null)

  // Formata sem Context (java.time): nada aqui segura uma Activity.
  private val timeFormat = DateTimeFormatter.ofLocalizedTime(FormatStyle.MEDIUM).withZone(ZoneId.systemDefault())

  /** No modo otimizado assinamos o Flow; ao trocar de modo (ou sair da tela) o flatMapLatest cancela → unregister. */
  private val lastQuote = mode.flatMapLatest { mode ->
    if (mode == PerfMode.OPTIMIZED) {
      feed.quotes().map { "${it.symbol} R$ %.2f às %s".format(it.price, timeFormat.format(Instant.ofEpochMilli(it.serverTimeMs))) }
        .onStart { emit("aguardando…") }
    } else {
      flowOf("")
    }
  }

  val state: StateFlow<LeakUiState> =
    combine(mode, feed.listenerCount, heapUsedMb, lastQuote) { mode, listeners, heap, quote ->
      when (mode) {
        PerfMode.JANKY -> LeakUiState.Janky(listeners, heap)
        PerfMode.OPTIMIZED -> LeakUiState.Optimized(listeners, heap, quote)
      }
    }.stateIn(
      viewModelScope,
      // 5 s de tolerância: sobrevive à rotação sem desregistrar e registrar de novo.
      SharingStarted.WhileSubscribed(5_000),
      // ⚠️ O valor inicial PRECISA respeitar o modo pedido. Começar sempre em Janky renderiza o ramo
      //    sabotado no 1º frame, e aquele ramo registra um listener: o modo "corrigido" vazava.
      //    (Achado pelo LeakTest do :app. Estado inicial também dispara efeitos.)
      initialState(initialMode, feed.listenerCount.value),
    )

  private fun initialState(mode: PerfMode, listeners: Int): LeakUiState = when (mode) {
    PerfMode.JANKY -> LeakUiState.Janky(listeners, null)
    PerfMode.OPTIMIZED -> LeakUiState.Optimized(listeners, null, "aguardando…")
  }

  fun onEvent(event: LeakEvent) {
    when (event) {
      LeakEvent.ToggleMode -> mode.update { it.toggled() }
      LeakEvent.MeasureHeap -> heapUsedMb.value = measureHeapAfterGc()
    }
  }

  /** gc() é só um PEDIDO à VM; serve para o lab, nunca para código de produção. */
  private fun measureHeapAfterGc(): Long {
    val runtime = Runtime.getRuntime()
    runtime.gc()
    return (runtime.totalMemory() - runtime.freeMemory()) / (1024 * 1024)
  }
}
```

`presentation/screen/LeakScreen.kt`: o ramo `JANKY` registra o listener **na própria tela**, capturando
o `Context`:

```kotlin
package com.br.androidbenchmark.feature.telemetry.presentation.screen

import android.content.Context
import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.br.androidbenchmark.core.common.PerfMode
import com.br.androidbenchmark.core.designsystem.AppTheme
import com.br.androidbenchmark.core.designsystem.LabScaffold
import com.br.androidbenchmark.core.designsystem.MetricCard
import com.br.androidbenchmark.feature.telemetry.data.remote.LiveQuoteFeed
import com.br.androidbenchmark.feature.telemetry.presentation.event.LeakEvent
import com.br.androidbenchmark.feature.telemetry.presentation.state.LeakUiState
import com.br.androidbenchmark.feature.telemetry.presentation.viewmodel.LeakViewModel
import java.util.Date

@Composable
fun LeakRoute(feed: LiveQuoteFeed, initialMode: PerfMode, onBack: () -> Unit) {
  val viewModel: LeakViewModel = viewModel { LeakViewModel(feed, initialMode) }
  val state by viewModel.state.collectAsStateWithLifecycle()
  LabScaffold(
    title = "Vazamento de memória",
    mode = state.mode,
    onToggleMode = { viewModel.onEvent(LeakEvent.ToggleMode) },
    onBack = onBack,
  ) {
    LeakScreen(
      state = state,
      onEvent = viewModel::onEvent,
      // O slot existe só para o caminho sabotado: a TELA registra o listener por conta própria.
      jankyQuote = { JankyLiveQuote(feed) },
    )
  }
}

/**
 * ❌ O vazamento clássico: um objeto de vida longa (o feed, singleton do processo) recebe um listener
 * que captura a Activity (`context`) e NUNCA é removido. Gire a tela 5 vezes: 5 Activities mortas
 * continuam vivas no heap, presas pela cadeia  feed → listeners → lambda → context (Activity).
 * De brinde: cada listener esquecido continua recebendo cotações (CPU e bateria para ninguém).
 */
@Composable
private fun JankyLiveQuote(feed: LiveQuoteFeed) {
  val context: Context = LocalContext.current // é a Activity
  var text by remember { mutableStateOf("aguardando…") }
  LaunchedEffect(Unit) {
    feed.addListener { quote ->
      text = "${quote.symbol} R$ %.2f às %s".format(quote.price, DateFormat.getTimeFormat(context).format(Date(quote.serverTimeMs)))
    }
    // ❌ cadê o removeListener? Um LaunchedEffect não tem "onDispose". O certo seria DisposableEffect
    //    com onDispose { feed.removeListener(listener) }, ou melhor: um Flow coletado no ViewModel.
  }
  Text(text, style = MaterialTheme.typography.titleMedium)
}

@Composable
fun LeakScreen(
  state: LeakUiState,
  onEvent: (LeakEvent) -> Unit,
  modifier: Modifier = Modifier,
  jankyQuote: @Composable () -> Unit = {},
) {
  Column(modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
    when (state) {
      is LeakUiState.Janky -> jankyQuote()
      is LeakUiState.Optimized -> Text(state.lastQuote, style = MaterialTheme.typography.titleMedium)
    }
    MetricCard(
      title = "Sintomas",
      description = "Gire a tela algumas vezes e observe os números.",
      lines = listOf(
        "listeners registrados no feed: ${state.listenerCount}",
        "heap usado após GC: ${state.heapUsedMb?.let { "$it MB" } ?: "—"}",
      ),
    )
    Button(onClick = { onEvent(LeakEvent.MeasureHeap) }) { Text("Forçar GC e medir heap") }
    Text(
      "Ferramentas: LeakCanary (notificação em debug), Memory Profiler → Heap Dump → filtro \"Activity\".",
      style = MaterialTheme.typography.bodySmall,
    )
  }
}

@Preview(showBackground = true)
@Composable
private fun LeakScreenPreview() {
  AppTheme { LeakScreen(LeakUiState.Optimized(1, 42, "PETR4 R$ 38,40"), onEvent = {}) }
}
```

Ligue no `:app`. `AppContainer`:

```kotlin
val liveQuoteFeed: LiveQuoteFeed by lazy { LiveQuoteFeed(applicationScope) }
```

`AppNavigation`:

```kotlin
entry<LeakKey> { LeakRoute(container.liveQuoteFeed, it.mode, onBack = back) }
```

**O teste.** `app/src/androidTest/kotlin/com/br/androidbenchmark/LeakTest.kt`: o LeakCanary 2.14 já é
`debugImplementation`, e `leakcanary-android-instrumentation` dá o `LeakAssertions`:

```kotlin
package com.br.androidbenchmark

import android.content.Intent
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import leakcanary.LeakAssertions
import leakcanary.NoLeakAssertionFailedError
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Vazamento como TESTE: recria a Activity (= girar a tela) e pede ao LeakCanary um heap dump.
 * Se a Activity antiga continuar alcançável a partir de uma GC root, a asserção falha e imprime a cadeia.
 */
@RunWith(AndroidJUnit4::class)
class LeakTest {

  private val app = ApplicationProvider.getApplicationContext<JankyPulseApp>()

  private fun openLeakLab(mode: String) = ActivityScenario.launch<MainActivity>(
    Intent(app, MainActivity::class.java).putExtra(MainActivity.EXTRA_LAB, "leaks").putExtra(MainActivity.EXTRA_MODE, mode),
  )

  @After
  fun cleanUp() = app.container.liveQuoteFeed.removeAllListeners() // o singleton sobrevive entre testes

  @Test
  fun janky_vazaAActivityAoRecriar() {
    openLeakLab("janky").use { it.recreate() }
    assertThrows(NoLeakAssertionFailedError::class.java) { LeakAssertions.assertNoLeaks() }
  }

  @Test
  fun optimized_naoVaza() {
    openLeakLab("optimized").use { it.recreate() }
    LeakAssertions.assertNoLeaks()
  }
}
```

✅ **Como verificar:**

1. Manual: abra o lab em `JANKY`, gire a tela 3 vezes. "listeners registrados" vai a 4. Espere a
   notificação do LeakCanary e abra a cadeia: `JankyPulseApp.container → AppContainer.liveQuoteFeed →
   LiveQuoteFeed.listeners → lambda.f$0 → MainActivity (mDestroyed = true)`. Em `OPTIMIZED`, o contador
   fica em 1 e volta a 0 cinco segundos depois de sair da tela (`WhileSubscribed(5_000)`).
2. Automático: `./gradlew :app:connectedDebugAndroidTest`.

> **Achado real deste projeto (e o melhor exercício do guia).** Na primeira execução, o teste
> `optimized_naoVaza` **falhou**: o LeakCanary achou a cadeia acima, com a lambda do
> `JankyLiveQuote`, no modo otimizado. A causa: o `stateIn` começava com `LeakUiState.Janky(…)` fixo.
> O primeiro frame renderizava o ramo sabotado, que registrava o listener, e só depois o estado
> `Optimized` chegava. Correção: `initialState(initialMode, …)`. A lição vale para produção: **o valor
> inicial de um `StateFlow` é renderizado e executa efeitos**. Um teste de vazamento automatizado pegou
> um bug que nenhuma revisão de código tinha visto.

💥 **Quebre de propósito:**

- No `JankyLiveQuote`, troque `LaunchedEffect` por `DisposableEffect(feed) { …; onDispose { feed.removeListener(listener) } }`.
  O vazamento some? (Sim.) Por que ainda assim o ViewModel + `callbackFlow` é a solução melhor?
  (Sobrevive à rotação sem re-registrar, e a regra fica num lugar testável.)
- No Memory Profiler, faça um heap dump antes e depois de 5 rotações em `JANKY` e filtre por
  `MainActivity`: quantas instâncias? Compare com o "dente de serra" do gráfico de memória no
  dashboard `JANKY`: aquilo é **churn** (alocação e coleta), não leak. Leak é a linha de base que só sobe.

🎤 **Entrevista:** "Como você encontra e corrige um memory leak? `WeakReference` resolve?" → [Q18](../02_perguntas_e_respostas.md#q18--encontrar-e-corrigir-memory-leak-weakreference);
"Leak × churn" → [Q19](../02_perguntas_e_respostas.md#q19--leak--churn).

---

## Passo 15: bateria, ou WorkManager duplicado e o WakeLock desnecessário

🎯 **Objetivo:** reproduzir dois erros de background que aparecem em todo app grande (sync periódico
duplicado a cada abertura e wakelock manual) e corrigir com trabalho único, constraints e backoff.

📚 **Conceito:** `enqueue` de um `PeriodicWorkRequest` em todo `onCreate` cria **mais um** sync a cada
abertura do app. O WorkManager já segura um wakelock enquanto o `Worker` roda; um `WakeLock` manual
dentro dele só acrescenta risco (e aparece como "excessive wakelock" no Android vitals). Polling dentro
do worker liga o rádio várias vezes para o mesmo dado. Veja [teoria §11](../01_teoria.md#11-bateria-e-rede).

🛠️ **Implementação.**

`data/remote/FakeQuoteApi.kt`: "rede" com 350 ms de latência e contador de chamadas:

```kotlin
package com.br.androidbenchmark.feature.telemetry.data.remote

import androidx.tracing.traceAsync
import com.br.androidbenchmark.feature.telemetry.domain.model.Quote
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.delay

/** "Rede" simulada: 350 ms de latência e um contador de chamadas para provar a deduplicação. */
class FakeQuoteApi(private val latencyMs: Long = 350) {

  private val hits = AtomicInteger(0)
  private val cookies = AtomicInteger(0)

  val hitCount: Int get() = hits.get()

  suspend fun fetch(symbol: String): Quote {
    // Cookie ÚNICO por chamada. O PDF usava symbol.hashCode(): 10 chamadas simultâneas do mesmo
    // símbolo teriam o mesmo cookie e o Perfetto não conseguiria separar as fatias.
    val cookie = cookies.incrementAndGet()
    return traceAsync("Network:fetchQuote", cookie) {
      hits.incrementAndGet()
      delay(latencyMs)
      Quote(symbol, price = 38.0 + cookie % 10 / 10.0, serverTimeMs = System.currentTimeMillis())
    }
  }
}
```

`data/worker/QuoteSyncWorker.kt`:

```kotlin
package com.br.androidbenchmark.feature.telemetry.data.worker

import android.content.Context
import android.os.PowerManager
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.br.androidbenchmark.feature.telemetry.data.remote.FakeQuoteApi
import kotlinx.coroutines.delay

/**
 * Sincroniza cotações em background. Construído pela [SyncWorkerFactory] (DI manual):
 * o WorkManager só sabe instanciar Workers com (Context, WorkerParameters).
 */
class QuoteSyncWorker(
  appContext: Context,
  params: WorkerParameters,
  private val api: FakeQuoteApi,
) : CoroutineWorker(appContext, params) {

  override suspend fun doWork(): Result =
    if (inputData.getBoolean(KEY_JANKY, false)) doWorkJanky() else doWorkOptimized()

  /**
   * ❌ O que o PDF propõe, e por que está errado:
   * 1. WakeLock manual DENTRO de um Worker: o WorkManager já segura um wakelock enquanto o worker roda.
   *    Este só acrescenta risco: timeout de 10 min, e se o processo morrer antes do release...
   * 2. Polling a cada 2 s dentro do worker: liga o rádio 5 vezes para buscar o mesmo dado.
   */
  private suspend fun doWorkJanky(): Result {
    val powerManager = applicationContext.getSystemService(Context.POWER_SERVICE) as PowerManager
    val wakeLock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "JankyPulse:RogueSync")
    wakeLock.acquire(10 * 60 * 1000L)
    try {
      repeat(5) {
        api.fetch("PETR4")
        delay(2_000)
      }
    } finally {
      if (wakeLock.isHeld) wakeLock.release()
    }
    return Result.success()
  }

  /** ✅ Uma busca, e deixa o sistema decidir QUANDO (constraints) e COMO repetir (backoff). */
  private suspend fun doWorkOptimized(): Result = try {
    api.fetch("PETR4")
    Result.success()
  } catch (e: kotlinx.coroutines.CancellationException) {
    throw e // o WorkManager cancela workers (constraint perdida, cota): nunca engula o cancelamento
  } catch (e: Exception) {
    if (runAttemptCount < 3) Result.retry() else Result.failure()
  }

  companion object {
    const val KEY_JANKY = "janky"
  }
}
```

`data/worker/SyncWorkerFactory.kt`: DI manual para Workers:

```kotlin
package com.br.androidbenchmark.feature.telemetry.data.worker

import android.content.Context
import androidx.work.ListenableWorker
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import com.br.androidbenchmark.feature.telemetry.data.remote.FakeQuoteApi

/** DI manual para Workers: o Application entrega esta fábrica na Configuration do WorkManager. */
class SyncWorkerFactory(private val api: FakeQuoteApi) : WorkerFactory() {
  override fun createWorker(appContext: Context, workerClassName: String, workerParameters: WorkerParameters): ListenableWorker? =
    when (workerClassName) {
      QuoteSyncWorker::class.java.name -> QuoteSyncWorker(appContext, workerParameters, api)
      else -> null // null = deixa a fábrica padrão tentar
    }
}
```

`data/worker/QuoteSyncScheduler.kt`:

```kotlin
package com.br.androidbenchmark.feature.telemetry.data.worker

import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.workDataOf
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class QuoteSyncScheduler(private val workManager: () -> WorkManager) {

  /**
   * ❌ `enqueue` de um periódico a cada chamada (ex.: em todo onCreate). Nada impede duplicatas:
   * depois de 10 aberturas do app, 10 syncs periódicos idênticos acordam o aparelho.
   */
  fun scheduleJanky() {
    val request = PeriodicWorkRequestBuilder<QuoteSyncWorker>(15, TimeUnit.MINUTES)
      .addTag(TAG)
      .setInputData(workDataOf(QuoteSyncWorker.KEY_JANKY to true))
      .build()
    workManager().enqueue(request)
  }

  /**
   * ✅ Trabalho ÚNICO por nome (UPDATE: substitui a configuração sem duplicar), só com rede e bateria ok,
   * e backoff exponencial em caso de falha. Chamar 10 vezes = continua existindo 1.
   */
  fun scheduleOptimized() {
    val constraints = Constraints.Builder()
      .setRequiredNetworkType(NetworkType.CONNECTED)
      .setRequiresBatteryNotLow(true)
      .build()
    val request = PeriodicWorkRequestBuilder<QuoteSyncWorker>(15, TimeUnit.MINUTES)
      .addTag(TAG)
      .setConstraints(constraints)
      .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
      .build()
    workManager().enqueueUniquePeriodicWork(UNIQUE_NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
  }

  fun cancelAll() {
    workManager().cancelAllWorkByTag(TAG)
  }

  /** Quantos syncs estão agendados/rodando agora: o número que deveria ser sempre 0 ou 1. */
  fun scheduledCount(): Flow<Int> = workManager().getWorkInfosByTagFlow(TAG).map { infos ->
    infos.count { it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.RUNNING }
  }

  private companion object {
    const val TAG = "quote-sync"
    const val UNIQUE_NAME = "quote-sync-periodic"
  }
}
```

**WorkManager sob demanda.** Por padrão o WorkManager se inicializa sozinho por um `ContentProvider`
(androidx.startup), **antes** do `Application.onCreate`: custo no cold start, mesmo que o usuário nunca
abra o lab. Remova o inicializador automático no `app/src/main/AndroidManifest.xml` (no lugar do
comentário do passo 15):

```xml
<provider
    android:name="androidx.startup.InitializationProvider"
    android:authorities="${applicationId}.androidx-startup"
    android:exported="false"
    tools:node="merge">
    <meta-data
        android:name="androidx.work.WorkManagerInitializer"
        android:value="androidx.startup"
        tools:node="remove" />
</provider>
```

E entregue a configuração pelo `Application`. A versão final do `JankyPulseApp`:

```kotlin
package com.br.androidbenchmark

import android.app.Application
import android.os.StrictMode
import androidx.tracing.trace
import androidx.work.Configuration
import com.br.androidbenchmark.di.AppContainer
import com.br.androidbenchmark.startup.JankyStartup
import com.br.androidbenchmark.startup.OptimizedStartup

class JankyPulseApp : Application(), Configuration.Provider {

  lateinit var container: AppContainer
    private set

  override fun onCreate() {
    super.onCreate()
    // StrictMode em debug: acusa disco/rede na main thread no Logcat (tag StrictMode).
    if (BuildConfig.DEBUG) enableStrictMode()

    trace("JankyPulseApp.onCreate") {
      container = AppContainer(this)
      // Escolhido no BUILD (-PjankyStartup=true). Ver app/build.gradle.kts e o passo 12 do GUIA.
      if (BuildConfig.JANKY_STARTUP) {
        JankyStartup.run(this, container)
      } else {
        OptimizedStartup.run(this, container)
      }
    }
  }

  /** WorkManager sob demanda + DI manual dos Workers (o inicializador automático foi removido no manifest). */
  override val workManagerConfiguration: Configuration
    get() = Configuration.Builder().setWorkerFactory(container.syncWorkerFactory).build()

  private fun enableStrictMode() {
    StrictMode.setThreadPolicy(
      StrictMode.ThreadPolicy.Builder().detectDiskReads().detectDiskWrites().detectNetwork().penaltyLog().build(),
    )
    StrictMode.setVmPolicy(
      StrictMode.VmPolicy.Builder().detectActivityLeaks().detectLeakedClosableObjects().penaltyLog().build(),
    )
  }
}
```

O lab na tela (o mesmo arquivo serve o passo 16). `presentation/state/SyncUiState.kt`,
`presentation/effect/SyncEffect.kt`, `presentation/viewmodel/SyncViewModel.kt` e
`presentation/screen/SyncScreen.kt`:

```kotlin
package com.br.androidbenchmark.feature.telemetry.presentation.state

import com.br.androidbenchmark.core.common.PerfMode

/** Bateria e rede: quantos syncs existem e quantas chamadas de rede o último teste gerou. */
sealed class SyncUiState {
  abstract val mode: PerfMode
  abstract val scheduledSyncs: Int

  data class Idle(override val mode: PerfMode, override val scheduledSyncs: Int, val lastBurst: String?) : SyncUiState()
  data class FetchingBurst(override val mode: PerfMode, override val scheduledSyncs: Int) : SyncUiState()
}
```

```kotlin
package com.br.androidbenchmark.feature.telemetry.presentation.effect

sealed interface SyncEffect {
  data class ShowMessage(val text: String) : SyncEffect
}
```

```kotlin
package com.br.androidbenchmark.feature.telemetry.presentation.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.br.androidbenchmark.core.common.PerfMode
import com.br.androidbenchmark.feature.telemetry.data.remote.FakeQuoteApi
import com.br.androidbenchmark.feature.telemetry.data.worker.QuoteSyncScheduler
import com.br.androidbenchmark.feature.telemetry.domain.repository.QuoteRepository
import com.br.androidbenchmark.feature.telemetry.presentation.effect.SyncEffect
import com.br.androidbenchmark.feature.telemetry.presentation.event.SyncEvent
import com.br.androidbenchmark.feature.telemetry.presentation.state.SyncUiState
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class SyncViewModel(
  private val scheduler: QuoteSyncScheduler,
  private val api: FakeQuoteApi,
  private val naiveRepository: QuoteRepository,
  private val cachingRepository: QuoteRepository,
  initialMode: PerfMode,
) : ViewModel() {

  private data class Local(val mode: PerfMode, val fetching: Boolean = false, val lastBurst: String? = null)

  private val local = MutableStateFlow(Local(initialMode))

  val state: StateFlow<SyncUiState> = combine(local, scheduler.scheduledCount()) { local, scheduled ->
    if (local.fetching) SyncUiState.FetchingBurst(local.mode, scheduled)
    else SyncUiState.Idle(local.mode, scheduled, local.lastBurst)
  }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SyncUiState.Idle(initialMode, 0, null))

  private val _effects = Channel<SyncEffect>(Channel.BUFFERED)
  val effects: Flow<SyncEffect> = _effects.receiveAsFlow()

  fun onEvent(event: SyncEvent) {
    when (event) {
      SyncEvent.ToggleMode -> local.update { it.copy(mode = it.mode.toggled()) }
      SyncEvent.ScheduleSync -> {
        if (local.value.mode == PerfMode.JANKY) scheduler.scheduleJanky() else scheduler.scheduleOptimized()
      }
      SyncEvent.CancelSyncs -> {
        scheduler.cancelAll()
        viewModelScope.launch { _effects.send(SyncEffect.ShowMessage("Todos os syncs cancelados")) }
      }
      SyncEvent.FireBurst -> fireBurst()
    }
  }

  private fun fireBurst() {
    if (local.value.fetching) return
    val mode = local.value.mode
    val repository = if (mode == PerfMode.JANKY) naiveRepository else cachingRepository
    local.update { it.copy(fetching = true) }
    viewModelScope.launch {
      val hitsBefore = api.hitCount
      val start = System.nanoTime()
      // 10 "cards" pedem a mesma cotação no mesmo instante (ex.: todos no onStart da tela).
      List(10) { async { repository.quote("PETR4") } }.awaitAll()
      val elapsed = (System.nanoTime() - start) / 1_000_000
      val hits = api.hitCount - hitsBefore
      local.update { it.copy(fetching = false, lastBurst = "10 pedidos → $hits chamada(s) de rede em $elapsed ms") }
    }
  }
}
```

```kotlin
package com.br.androidbenchmark.feature.telemetry.presentation.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.br.androidbenchmark.core.common.ObserveAsEvents
import com.br.androidbenchmark.core.common.PerfMode
import com.br.androidbenchmark.core.designsystem.AppTheme
import com.br.androidbenchmark.core.designsystem.LabScaffold
import com.br.androidbenchmark.core.designsystem.MetricCard
import com.br.androidbenchmark.feature.telemetry.presentation.effect.SyncEffect
import com.br.androidbenchmark.feature.telemetry.presentation.event.SyncEvent
import com.br.androidbenchmark.feature.telemetry.presentation.state.SyncUiState
import com.br.androidbenchmark.feature.telemetry.presentation.viewmodel.SyncViewModel
import kotlinx.coroutines.launch

/** Recebe uma fábrica do ViewModel: o :app monta as dependências (DI manual). */
@Composable
fun SyncRoute(createViewModel: () -> SyncViewModel, onBack: () -> Unit) {
  val viewModel: SyncViewModel = viewModel { createViewModel() }
  val state by viewModel.state.collectAsStateWithLifecycle()
  val snackbar = remember { SnackbarHostState() }
  val scope = rememberCoroutineScope()
  ObserveAsEvents(viewModel.effects) { effect ->
    when (effect) {
      is SyncEffect.ShowMessage -> scope.launch { snackbar.showSnackbar(effect.text) }
    }
  }
  LabScaffold(
    title = "Bateria e rede",
    mode = state.mode,
    onToggleMode = { viewModel.onEvent(SyncEvent.ToggleMode) },
    onBack = onBack,
    snackbarHostState = snackbar,
  ) {
    SyncScreen(state = state, onEvent = viewModel::onEvent)
  }
}

@Composable
fun SyncScreen(state: SyncUiState, onEvent: (SyncEvent) -> Unit, modifier: Modifier = Modifier) {
  Column(modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
    MetricCard(
      title = "Sync periódico (WorkManager)",
      description = "Toque várias vezes em \"Agendar\" e abra App Inspection → Background Task Inspector.",
      lines = listOf("syncs agendados/rodando: ${state.scheduledSyncs}"),
    ) {
      Button(onClick = { onEvent(SyncEvent.ScheduleSync) }) { Text("Agendar sync") }
      OutlinedButton(onClick = { onEvent(SyncEvent.CancelSyncs) }) { Text("Cancelar todos") }
    }
    MetricCard(
      title = "Requisições duplicadas",
      description = "10 cards pedem a cotação de PETR4 ao mesmo tempo.",
      lines = listOfNotNull((state as? SyncUiState.Idle)?.lastBurst ?: if (state is SyncUiState.FetchingBurst) "buscando…" else null),
    ) {
      Button(onClick = { onEvent(SyncEvent.FireBurst) }, enabled = state is SyncUiState.Idle) { Text("Disparar 10 pedidos") }
    }
    Text(
      "Perfetto: as fatias \"Network:fetchQuote\" aparecem empilhadas (janky) ou uma só (optimized).",
      style = MaterialTheme.typography.bodySmall,
    )
  }
}

@Preview(showBackground = true)
@Composable
private fun SyncScreenPreview() {
  AppTheme { SyncScreen(SyncUiState.Idle(PerfMode.JANKY, 3, "10 pedidos → 10 chamada(s) de rede em 360 ms"), onEvent = {}) }
}
```

O `SyncViewModel` tem cinco dependências: em vez de passá-las à Route, o `:app` entrega uma **fábrica**.
A versão final do `AppContainer` (com tudo dos passos 7 a 16):

```kotlin
package com.br.androidbenchmark.di

import android.app.Application
import android.os.SystemClock
import androidx.work.WorkManager
import com.br.androidbenchmark.core.common.PerfMode
import com.br.androidbenchmark.core.database.PulseDatabase
import com.br.androidbenchmark.feature.dashboard.data.repository.FakeTickerRepository
import com.br.androidbenchmark.feature.dashboard.domain.repository.TickerRepository
import com.br.androidbenchmark.feature.portfolio.data.repository.PortfolioLabRepository
import com.br.androidbenchmark.feature.telemetry.data.remote.FakeQuoteApi
import com.br.androidbenchmark.feature.telemetry.data.remote.LiveQuoteFeed
import com.br.androidbenchmark.feature.telemetry.data.repository.CachingQuoteRepository
import com.br.androidbenchmark.feature.telemetry.data.repository.NaiveQuoteRepository
import com.br.androidbenchmark.feature.telemetry.data.worker.QuoteSyncScheduler
import com.br.androidbenchmark.feature.telemetry.data.worker.SyncWorkerFactory
import com.br.androidbenchmark.feature.telemetry.presentation.viewmodel.SyncViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * Injeção de dependência MANUAL. Regras:
 *  - `val ... by lazy` = singleton criado no PRIMEIRO uso (não no startup). É o `single {}` do Koin.
 *  - `fun new...()`    = fábrica, uma instância por chamada. É o `factory {}` do Koin.
 * Criar o container é barato (nada é construído); cada dependência paga seu custo quando alguém pede.
 */
class AppContainer(private val app: Application) {

  /** Vive o processo inteiro. SupervisorJob: a falha de um filho não cancela os outros. */
  val applicationScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

  // allowMainThreadQueries só porque o lab de banco PRECISA conseguir errar. Nunca em produção.
  val database: PulseDatabase by lazy { PulseDatabase.build(app, allowMainThreadQueries = true) }

  val tickerRepository: TickerRepository by lazy { FakeTickerRepository() }
  val portfolioLabRepository: PortfolioLabRepository by lazy { PortfolioLabRepository(database) }

  val quoteApi: FakeQuoteApi by lazy { FakeQuoteApi() }
  val liveQuoteFeed: LiveQuoteFeed by lazy { LiveQuoteFeed(applicationScope) }
  private val naiveQuoteRepository by lazy { NaiveQuoteRepository(quoteApi) }
  private val cachingQuoteRepository by lazy {
    CachingQuoteRepository(quoteApi, applicationScope, nowMs = SystemClock::elapsedRealtime)
  }

  val syncWorkerFactory: SyncWorkerFactory by lazy { SyncWorkerFactory(quoteApi) }
  private val syncScheduler by lazy { QuoteSyncScheduler { WorkManager.getInstance(app) } }

  fun newSyncViewModel(mode: PerfMode): SyncViewModel =
    SyncViewModel(syncScheduler, quoteApi, naiveQuoteRepository, cachingQuoteRepository, mode)
}
```

E a navegação completa, sem nenhum placeholder:

```kotlin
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
      entry<DashboardKey> { DashboardRoute(container.tickerRepository, it.mode, onBack = back) }
      entry<AnimationKey> { AnimationRoute(it.mode, onBack = back) }
      entry<PortfolioKey> { PortfolioRoute(container.portfolioLabRepository, it.mode, onBack = back) }
      entry<LeakKey> { LeakRoute(container.liveQuoteFeed, it.mode, onBack = back) }
      entry<SyncKey> { key -> SyncRoute(createViewModel = { container.newSyncViewModel(key.mode) }, onBack = back) }
    },
  )
}
```

✅ **Como verificar:**

1. Lab "Bateria e rede" em `JANKY`: toque 5 vezes em "Agendar sync". O contador vai a 5. Em
   **App Inspection → Background Task Inspector** aparecem 5 workers idênticos.
2. "Cancelar todos", mude para `OPTIMIZED` e toque 5 vezes: o contador fica em **1**.
3. Wakelocks: `adb shell dumpsys power | grep -i JankyPulse` enquanto o worker `JANKY` roda. Para forçar a
   execução sem esperar 15 minutos, use o Background Task Inspector ou
   `adb shell cmd jobscheduler run -f com.br.androidbenchmark <job-id>` (o id aparece em
   `adb shell dumpsys jobscheduler | grep androidbenchmark`).

💥 **Quebre de propósito:** volte o manifest ao padrão (sem `tools:node="remove"`) mas mantenha o
`Configuration.Provider`. O que acontece? (O inicializador automático roda primeiro, com a configuração padrão, e a sua
é ignorada em silêncio: a `SyncWorkerFactory` nunca é usada, a fábrica padrão não acha um construtor
`(Context, WorkerParameters)` no `QuoteSyncWorker` e o worker falha. Procure no Logcat por `WM-`.) Depois, no
`doWorkOptimized`, troque `catch (e: CancellationException) { throw e }` por nada: o que muda quando o
WorkManager cancela o worker porque a rede caiu?

🎤 **Entrevista:** "Como você agenda trabalho periódico sem drenar bateria?" → [Q20](../02_perguntas_e_respostas.md#q20--workmanager-duplicatas-wakelocks).

---

## Passo 16: rede, ou requisições duplicadas e single-flight

🎯 **Objetivo:** fazer 10 componentes que pedem a mesma cotação ao mesmo tempo gerarem **uma** chamada de
rede, com cache de validade curta, e provar isso com teste em tempo virtual.

📚 **Conceito:** num app real, a mesma tela tem vários componentes (card, gráfico, widget, header) que
pedem o mesmo dado no `onStart`. Sem coordenação, são N chamadas idênticas: rádio ligado por mais tempo,
mais dados, mais carga no backend (*cache stampede*). **Single-flight**: a primeira chamada cria a
requisição, as outras esperam o mesmo `Deferred`. Veja [teoria §11](../01_teoria.md#11-bateria-e-rede).

🛠️ **Implementação.** Os dois repositórios ficam em
`data/repository/QuoteRepositories.kt`:

```kotlin
package com.br.androidbenchmark.feature.telemetry.data.repository

import com.br.androidbenchmark.feature.telemetry.data.remote.FakeQuoteApi
import com.br.androidbenchmark.feature.telemetry.domain.model.Quote
import com.br.androidbenchmark.feature.telemetry.domain.repository.QuoteRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** ❌ 10 cards pedem PETR4 ao mesmo tempo → 10 chamadas de rede idênticas (cache stampede). */
class NaiveQuoteRepository(private val api: FakeQuoteApi) : QuoteRepository {
  override suspend fun quote(symbol: String): Quote = api.fetch(symbol)
}

/**
 * ✅ Cache com validade + single-flight (coalescência de requisições em voo).
 *
 * @param scope escopo de APLICAÇÃO com SupervisorJob: a requisição compartilhada não pertence a
 *   nenhum chamador. Se o 1º chamador sair da tela, os outros 9 continuam esperando o mesmo resultado.
 *   (Com um Job comum, UMA falha cancelaria o escopo e todas as requisições futuras.)
 * @param nowMs relógio MONOTÔNICO injetado (SystemClock.elapsedRealtime no app, tempo virtual no teste).
 *   O PDF comparava o horário do SERVIDOR com System.currentTimeMillis() do aparelho: relógios
 *   diferentes, e o do aparelho pode andar para trás.
 */
class CachingQuoteRepository(
  private val api: FakeQuoteApi,
  private val scope: CoroutineScope,
  private val nowMs: () -> Long,
  private val ttlMs: Long = 10_000,
) : QuoteRepository {

  private class Entry(val quote: Quote, val fetchedAtMs: Long)

  private val mutex = Mutex()
  private val cache = HashMap<String, Entry>()           // protegido pelo mutex
  private val inFlight = HashMap<String, Deferred<Quote>>() // protegido pelo mutex

  override suspend fun quote(symbol: String): Quote {
    val request = mutex.withLock {
      cache[symbol]?.takeIf { nowMs() - it.fetchedAtMs < ttlMs }?.let { return it.quote } // cache válido
      inFlight.getOrPut(symbol) {                                                         // já tem alguém buscando?
        scope.async {
          try {
            api.fetch(symbol).also { fresh -> mutex.withLock { cache[symbol] = Entry(fresh, nowMs()) } }
          } finally {
            mutex.withLock { inFlight.remove(symbol) }
          }
        }
      }
    }
    return request.await() // cancelar ESTE chamador não cancela a requisição compartilhada
  }
}
```

Quatro decisões que o PDF errava:

1. **Escopo da requisição = escopo da aplicação**, com `SupervisorJob`. Se a requisição pertencesse ao
   primeiro chamador, ele sair da tela cancelaria a busca dos outros nove. Sem `SupervisorJob`, uma falha
   cancelaria o escopo e **todas** as requisições futuras.
2. **Relógio monotônico e injetado.** O PDF comparava o horário do servidor com o do aparelho: relógios
   de máquinas diferentes, e o do aparelho pode andar para trás (NTP, usuário). `elapsedRealtime` só anda
   para frente; e injetado, o teste usa tempo virtual.
3. **Cookie único no `traceAsync`** (no `FakeQuoteApi`): com `hashCode()` do símbolo, as 10 fatias
   simultâneas teriam o mesmo cookie e o Perfetto não as separaria.
4. **Estado protegido por `Mutex`**, nunca segurado durante a chamada de rede (o `await` é fora do
   `withLock`).

O teste. `feature/telemetry/src/test/kotlin/com/br/androidbenchmark/feature/telemetry/data/repository/CachingQuoteRepositoryTest.kt`:

```kotlin
package com.br.androidbenchmark.feature.telemetry.data.repository

import com.br.androidbenchmark.feature.telemetry.data.remote.FakeQuoteApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/** Tempo VIRTUAL: os 350 ms de "rede" e os 10 s de TTL passam instantaneamente e de forma determinística. */
class CachingQuoteRepositoryTest {

  @Test
  fun `ingenuo - 10 pedidos simultaneos viram 10 chamadas`() = runTest {
    val api = FakeQuoteApi()
    val repo = NaiveQuoteRepository(api)
    List(10) { async { repo.quote("PETR4") } }.awaitAll()
    assertEquals(10, api.hitCount)
  }

  @Test
  fun `single-flight - 10 pedidos simultaneos viram 1 chamada`() = runTest {
    val api = FakeQuoteApi()
    val repo = CachingQuoteRepository(api, backgroundScope, nowMs = { testScheduler.currentTime })
    val quotes = List(10) { async { repo.quote("PETR4") } }.awaitAll()
    assertEquals(1, api.hitCount)
    assertEquals(1, quotes.toSet().size) // todos receberam o MESMO resultado
  }

  @Test
  fun `cache vale ate o TTL e depois busca de novo`() = runTest {
    val api = FakeQuoteApi()
    val repo = CachingQuoteRepository(api, backgroundScope, nowMs = { testScheduler.currentTime }, ttlMs = 10_000)
    repo.quote("PETR4")
    advanceTimeBy(9_000)
    repo.quote("PETR4")
    assertEquals(1, api.hitCount) // ainda no cache
    advanceTimeBy(2_000)
    repo.quote("PETR4")
    assertEquals(2, api.hitCount) // expirou
  }

  @Test
  fun `cancelar o primeiro chamador nao cancela a requisicao compartilhada`() = runTest {
    val api = FakeQuoteApi()
    val repo = CachingQuoteRepository(api, backgroundScope, nowMs = { testScheduler.currentTime })
    val first = async { repo.quote("PETR4") }
    val second = async { repo.quote("PETR4") }
    advanceTimeBy(100)
    first.cancel()
    assertEquals("PETR4", second.await().symbol)
    assertEquals(1, api.hitCount)
  }
}
```

✅ **Como verificar:**

```bash
./gradlew :feature:telemetry:testDebugUnitTest
```

Na tela, "Disparar 10 pedidos": em `JANKY`, **10 chamadas** de rede; em `OPTIMIZED`, **1** (e 0 se você
disparar de novo antes de 10 s, porque vem do cache). Grave um System Trace enquanto dispara: as fatias
assíncronas `Network:fetchQuote` aparecem empilhadas (10) ou sozinha (1).

💥 **Quebre de propósito:** no `CachingQuoteRepository`, troque `scope.async` por `coroutineScope { async { … } }`
(a requisição passa a pertencer ao chamador). O teste
`cancelar o primeiro chamador nao cancela a requisicao compartilhada` pega?

🎤 **Entrevista:** "Vários componentes pedem o mesmo dado. Como evitar requisições duplicadas?" → [Q21](../02_perguntas_e_respostas.md#q21--requisições-duplicadas-single-flight).

---

## Passo 17: bônus de nível staff

Cada bônus é um projeto pequeno. Faça medindo antes e depois, como nos passos anteriores.

### 17.1 Koin no lugar do `AppContainer`

🎯 Migrar a DI manual para Koin sem mudar nenhuma feature, e **medir** o custo no startup.

<details><summary>Solução</summary>

`gradle/libs.versions.toml`:

```toml
[versions]
koin-bom = "x.y.z"   # use a versão estável mais recente (este bônus não foi compilado no projeto)

[libraries]
koin-bom = { group = "io.insert-koin", name = "koin-bom", version.ref = "koin-bom" }
koin-android = { group = "io.insert-koin", name = "koin-android" }
koin-androidx-compose = { group = "io.insert-koin", name = "koin-androidx-compose" }
koin-androidx-workmanager = { group = "io.insert-koin", name = "koin-androidx-workmanager" }
```

`app/…/di/AppModule.kt`: o mapeamento é um para um com o `AppContainer`:

```kotlin
val appModule = module {
  single { CoroutineScope(SupervisorJob() + Dispatchers.Default) }
  single { PulseDatabase.build(androidApplication(), allowMainThreadQueries = true) }
  single<TickerRepository> { FakeTickerRepository() }
  single { PortfolioLabRepository(get()) }
  single { FakeQuoteApi() }
  single { LiveQuoteFeed(get()) }
  single(named("naive")) { NaiveQuoteRepository(get()) }
  single(named("caching")) { CachingQuoteRepository(get(), get(), SystemClock::elapsedRealtime) }
  single { QuoteSyncScheduler { WorkManager.getInstance(androidContext()) } }
  workerOf(::QuoteSyncWorker)
  viewModel { (mode: PerfMode) -> DashboardViewModel(get(), mode) }
  viewModel { (mode: PerfMode) -> SyncViewModel(get(), get(), get(named("naive")), get(named("caching")), mode) }
}
```

`JankyPulseApp.onCreate`: `startKoin { androidContext(this@JankyPulseApp); workManagerFactory(); modules(appModule) }`,
e a Route passa a usar `koinViewModel { parametersOf(mode) }`.

Meça com o `StartupBenchmark` (mesmo aparelho, mesmo `CompilationMode`). O que observar: o Koin resolve
o grafo em runtime (mapas, lambdas) e o `startKoin` roda no `onCreate`. Com `single` preguiçoso o custo é
pequeno, mas **meça**: "a biblioteca X deixa o startup lento" é uma afirmação que se prova com trace,
não com opinião. Compare também com `createdAtStart = true` num `single` pesado.

</details>

### 17.2 AndroidX App Startup para as inicializações

🎯 Trocar inicializações no `Application.onCreate` por `Initializer<T>` com dependências explícitas, e
deixar as que não são necessárias no startup como **preguiçosas**.

<details><summary>Solução</summary>

```kotlin
class DatabaseInitializer : Initializer<PulseDatabase> {
  override fun create(context: Context): PulseDatabase = PulseDatabase.build(context)
  override fun dependencies(): List<Class<out Initializer<*>>> = emptyList()
}

class SyncInitializer : Initializer<Unit> {
  override fun create(context: Context) {
    QuoteSyncScheduler { WorkManager.getInstance(context) }.scheduleOptimized()
  }
  // WorkManager precisa existir antes: dependência explícita, ordem garantida.
  override fun dependencies() = listOf(WorkManagerInitializer::class.java)
}
```

No manifest, `<meta-data android:name="….SyncInitializer" android:value="androidx.startup" />` dentro do
`InitializationProvider` roda no startup; **sem** o `meta-data` (e com `tools:node="remove"`), o
initializer só roda quando você chama `AppInitializer.getInstance(context).initializeComponent(SyncInitializer::class.java)`.

Discussão de staff: App Startup **não deixa nada mais rápido** sozinho. Ele junta vários
`ContentProvider`s de bibliotecas num só (cada provider custa alguns ms) e torna a ordem explícita. O
ganho real vem de decidir o que **não** precisa rodar no startup.

</details>

### 17.3 Benchmarks no CI

🎯 Impedir que um PR reintroduza os problemas.

- **Barato e determinístico, em todo PR:** testes JVM (`MovingVolatilityTest`, `TickParserTest`,
  `CachingQuoteRepositoryTest`), `QueryPlanTest` e `RecompositionCountTest` num emulador. Eles contam
  trabalho, não tempo: não são instáveis.
- **Caro, em aparelho dedicado (Firebase Test Lab ou device farm), noturno ou por label:** micro e
  macrobenchmarks. Compare com a mediana da `main` e falhe acima de um limite (ex.: +10% no P50 do
  startup). O JSON de saída (`*benchmarkData.json`) tem tudo para isso.
- **Baseline Profile** regenerado no pipeline de release, não à mão.

### 17.4 Produção: JankStats e Android vitals

🎯 Medir no campo o que o laboratório mediu no emulador.

```kotlin
// MainActivity.onCreate, depois do setContent
val jankStats = JankStats.createAndTrack(window) { frame ->
  if (frame.isJank) analytics.log("jank", frame.frameDurationUiNanos, frame.states)
}
// Contexto: em que tela/estado o jank aconteceu
PerformanceMetricsState.getHolderForHierarchy(window.decorView).state?.putState("lab", "dashboard")
```

Amostre (não envie todo frame), agregue por tela e versão, e cruze com Android vitals (frames lentos e
congelados, ANR, startup). Veja [teoria §12](../01_teoria.md#12-performance-em-produção-e-prevenção-de-regressões) e [Q23](../02_perguntas_e_respostas.md#q23--staff-monitorar-em-produção).

### 17.5 Outras ideias

- **R8 em modo completo e análise do mapping**: quanto o R8 encolheu o `JankyDashboard`? (`r8-analyzer`)
- **Compose compiler reports** (`composeCompiler { reportsDestination = … }`): quais classes são estáveis
  e quais funções são *skippable*. Leia o relatório sabendo que, com strong skipping, "unstable" não
  significa mais "nunca pula".
- **Paging 3** no dashboard com 10.000 ativos e `PagingSource` do Room.
- **Criptografia/hash** no `:core:engine` (o "crypto" da arquitetura original): `MessageDigest`
  reutilizado × criado por chamada, medido no microbenchmark.

🎤 **Entrevista:** [Q22](../02_perguntas_e_respostas.md#q22--staff-impedir-regressões-numa-org-grande) (regressões numa org grande), [Q24](../02_perguntas_e_respostas.md#q24--staff-priorizar-o-que-otimizar) (priorizar), [Q25](../02_perguntas_e_respostas.md#q25--staff-di-modularização-e-custo-de-startup) (DI e startup).

---

## Apêndice A: comandos

| O que | Comando |
|---|---|
| Testes JVM | `./gradlew test` |
| Testes instrumentados (banco, recomposição, vazamento) | `./gradlew connectedDebugAndroidTest` |
| Microbenchmarks | `./gradlew :benchmark:micro:connectedReleaseAndroidTest` |
| Uma classe de benchmark | `… -Pandroid.testInstrumentationRunnerArguments.class=<FQN>` |
| Macrobenchmarks | `./gradlew :benchmark:macro:connectedBenchmarkReleaseAndroidTest` |
| Startup sabotado | acrescente `-PjankyStartup=true` |
| Baseline Profile | `./gradlew :app:generateBaselineProfile` |
| Abrir um lab direto | `adb shell am start -n com.br.androidbenchmark/.MainActivity --es lab dashboard --es mode optimized` |

## Apêndice B: o que mudou em relação ao PDF

A tabela completa, com as 21 correções, está na seção 10 da [arquitetura](docs/arquitetura.md#10-o-que-mudou-em-relação-à-proposta-original-pdf).
As que mais rendem conversa numa entrevista:

1. A "otimização" da volatilidade estava **numericamente errada** (passo 2).
2. O parser "70× mais rápido" **não validava entrada** (passo 3).
3. A flag de startup **nunca poderia ser lida a tempo** (passo 12).
4. O teste de recomposição **não recompunha** (passo 11).
5. `WakeLock` dentro de `Worker` e `WeakReference` contra leak são **curativos que escondem a causa**
   (passos 14 e 15).
6. Achado deste projeto: um **valor inicial de `StateFlow`** fazia o modo corrigido vazar (passo 14).
7. Achado deste projeto: a sabotagem de startup **só custava na primeira abertura**, e no emulador o
   `StartupTimingMetric` **não enxergava o `Application.onCreate`** (passo 12). Os dois foram descobertos
   porque um número não fazia sentido e alguém foi olhar o trace.
