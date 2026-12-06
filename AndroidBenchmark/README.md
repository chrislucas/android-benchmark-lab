# JankyPulse: laboratório de performance Android

App de cotações "ao vivo" construído para **quebrar de propósito** e consertar com medição. Cada problema
existe em duas versões no mesmo APK, `JANKY` (o bug real) e `OPTIMIZED` (a correção), alternáveis por um
switch na tela ou por um extra da Intent, e cada correção é validada por teste ou benchmark.

> Projeto de estudo para entrevistas **Android sênior e staff**: problemas que aparecem em apps com
> milhões de usuários, medidos com as ferramentas que esses times usam.

## O que você vai aprender

| Lab / módulo | Problema real | Ferramenta | Teoria |
|---|---|---|---|
| `:core:engine` | Boxing, O(N·W), Regex no loop, otimização numericamente errada | Microbenchmark | [§4](../01_teoria.md#4-microbenchmark), [§8](../01_teoria.md#8-cpu-e-memória) |
| `:core:database` + lab "Banco de dados" | Inserts sem transação, falta de índice, N+1, main thread | Microbenchmark, `EXPLAIN QUERY PLAN`, StrictMode | [§9](../01_teoria.md#9-banco-de-dados) |
| Lab "Dashboard" | Jank em lista ao vivo: estado lido na composição, cálculo na UI, alocação no draw | Layout Inspector, Macrobenchmark `FrameTimingMetric`, Perfetto | [§7](../01_teoria.md#7-renderização-e-jank-no-compose) |
| Lab "Animações" | Estado lido na fase errada do Compose | Teste de contagem de recomposição, `TraceSectionMetric` | [§7](../01_teoria.md#7-renderização-e-jank-no-compose) |
| `Application` | Cold start lento | `StartupTimingMetric` (TTID/TTFD), Baseline Profiles | [§6](../01_teoria.md#6-startup) |
| Lab "Vazamento" | Listener em singleton segurando a `Activity` | LeakCanary, `LeakAssertions`, heap dump | [§10](../01_teoria.md#10-vazamentos-de-memória) |
| Lab "Bateria e rede" | WorkManager duplicado, wakelock, requisições repetidas | Background Task Inspector, testes com tempo virtual | [§11](../01_teoria.md#11-bateria-e-rede) |

## Pré-requisitos

- Android Studio recente (AGP 9.5), JDK 17.
- Um emulador **API 28+** (o Macrobenchmark exige) ou, melhor, um aparelho físico. Os números de emulador
  só servem para comparar as versões entre si.
- `local.properties` com `sdk.dir` (o Android Studio cria).

## Como rodar

```bash
./gradlew :app:installDebug                       # o app
./gradlew test                                    # testes JVM
./gradlew connectedDebugAndroidTest               # testes instrumentados (banco, recomposição, vazamento)
./gradlew :benchmark:micro:connectedReleaseAndroidTest            # microbenchmarks
./gradlew :benchmark:macro:connectedBenchmarkReleaseAndroidTest   # macrobenchmarks
./gradlew :benchmark:macro:connectedBenchmarkReleaseAndroidTest -PjankyStartup=true   # startup sabotado
./gradlew :app:generateBaselineProfile                            # Baseline Profile
```

Abrir um lab direto (é o que o Macrobenchmark faz):

```bash
adb shell am start -n com.br.androidbenchmark/.MainActivity --es lab dashboard --es mode optimized
```

`lab`: `dashboard`, `animation`, `portfolio`, `leaks`, `sync`. `mode`: `janky`, `optimized`.

## Mapa dos documentos

| Documento | Para quê |
|---|---|
| [GUIA.md](GUIA.md) | O passo a passo (0 a 17). Comece aqui |
| [docs/arquitetura.md](docs/arquitetura.md) | Propósito, módulos, camadas, contrato MVVM+MVI, como os componentes conversam, o que mudou em relação ao PDF |
| [../01_teoria.md](../01_teoria.md) | A teoria por trás de cada passo |
| [../02_perguntas_e_respostas.md](../02_perguntas_e_respostas.md) | 25 perguntas de entrevista (sênior e staff) e um simulado |
| [PROMPT.md](PROMPT.md) | O prompt para gerar um laboratório como este sobre outro tema |

## O esqueleto

O projeto já compila e roda: Gradle, catálogo de versões, todos os módulos com seus `build.gradle.kts`,
tema, `LabScaffold`, Home, navegação (Navigation 3), `MainActivity` (com o contrato da Intent) e um
`AppContainer` vazio. Os labs abrem um placeholder que diz em que passo eles nascem. As pastas da
arquitetura (`data/`, `domain/`, `presentation/{state,event,effect,viewmodel,screen,component}`) já
existem, com `.gitkeep`. Todo o código de performance você escreve seguindo o GUIA.

## Checklist

Anote os números do **seu** aparelho. Os de referência são de um emulador (Pixel Tablet, API 33).

| ✔ | Passo | Referência (emulador) | Seu número |
|---|---|---|---|
| ☐ | 0. Ambiente e esqueleto | | |
| ☐ | 1. Volatilidade ingênua | 20,1 ms · 994 mil alocações | |
| ☐ | 2. Welford | 11,8 µs · 1 alocação (~1.700×) | |
| ☐ | 3. Parser | Regex 8,57 ms → split 0,53 ms → single pass 0,19 ms | |
| ☐ | 4. Inserts | 180 ms → 0,89 ms (~200×) | |
| ☐ | 5. Índice | 298 µs → 26 µs (~11×) | |
| ☐ | 6. N+1 | 4,97 ms (N+1) ≈ 5,06 ms (`@Relation`) → 1,44 ms (SQL) | |
| ☐ | 7. Lab de banco | snackbar "main thread bloqueada por … ms" | |
| ☐ | 8. Dashboard sabotado | | |
| ☐ | 9. Dashboard corrigido | | |
| ☐ | 10. Scroll | frame P50 17,2 ms → 6,1 ms | |
| ☐ | 11. Animações | onda: 197 × 1 composições em 3 s; frame P90 18,6 → 8,9 ms | |
| ☐ | 12. Cold start | `am start -W`: 361 ms → 158 ms | |
| ☐ | 13. Baseline Profile | TTID `None` 102,5 ms → `Require` 82,5 ms | |
| ☐ | 14. Vazamento | `LeakTest` verde nos dois modos | |
| ☐ | 15. WorkManager | 5 cliques → 5 syncs × 1 sync | |
| ☐ | 16. Single-flight | 10 pedidos → 10 chamadas × 1 | |
| ☐ | 17. Bônus staff | | |

## Perguntas de entrevista que o projeto cobre

- Como investigar "o app está lento"? Micro × Macrobenchmark? Por que não medir em debug?
- Uma versão O(N) sempre ganha? Você aprovaria um parser 70× mais rápido?
- Por que 500 inserts levam 200 ms? Como escolher e validar um índice? N+1 importa no Room?
- Como medir e reduzir cold start? TTID × TTFD? O que é um Baseline Profile?
- Fases do Compose, strong skipping, `derivedStateOf`, `key`/`contentType`: quando cada um importa?
- Como achar um memory leak? `WeakReference` resolve? Leak × churn?
- WorkManager duplicado, wakelocks, requisições repetidas: como evitar?
- **Staff:** como impedir regressões numa organização grande, monitorar em produção, priorizar, e quanto
  a DI e a modularização custam no startup?
