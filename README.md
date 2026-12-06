# android-benchmark-lab

Estudo **profundo e prático** de performance Android: como medir, encontrar e corrigir os problemas que
engenheiros sênior e staff resolvem em apps com milhões de usuários. O formato é hands-on: você implementa
cada problema do jeito errado, mede com a ferramenta certa, corrige e mede de novo.

O ponto de partida foi a proposta do documento
[Projeto JankyPulse de Performance Android.pdf](Projeto%20JankyPulse%20de%20Performance%20Android.pdf).
Ela foi implementada, medida e **corrigida**: os erros do documento viraram parte do conteúdo.

## Como estudar

1. **[01_teoria.md](01_teoria.md)**: o mecanismo por trás de cada problema (frame budget, fases do
   Compose, ART e GC, SQLite, startup, vazamentos, bateria e rede) e como provar que ele existe.
2. **[AndroidBenchmark/GUIA.md](AndroidBenchmark/GUIA.md)**: o laboratório passo a passo (0 a 17) sobre o
   esqueleto em [AndroidBenchmark/](AndroidBenchmark/). Leia antes o
   [README do projeto](AndroidBenchmark/README.md) e a [arquitetura](AndroidBenchmark/docs/arquitetura.md).
3. **[02_perguntas_e_respostas.md](02_perguntas_e_respostas.md)**: 25 perguntas de entrevista, com o que
   diferencia uma resposta sênior de uma staff, e um simulado de 45 minutos.

## Estrutura

```
android-benchmark-lab/
├── README.md                          este arquivo
├── 01_teoria.md                       teoria
├── 02_perguntas_e_respostas.md        perguntas de entrevista
├── Projeto JankyPulse de Performance Android.pdf   proposta original
├── arch_android_atualizada.jpeg       arquitetura de referência das features
└── AndroidBenchmark/                  projeto prático (app "JankyPulse")
    ├── README.md                      como rodar, checklist, números de referência
    ├── GUIA.md                        passo a passo
    ├── PROMPT.md                      prompt reutilizável para criar laboratórios como este
    ├── docs/arquitetura.md            propósito, módulos, componentes e comunicação
    ├── app/  core/  feature/  benchmark/
    └── …
```

## O que o laboratório cobre

| Área | Problemas | Ferramentas |
|---|---|---|
| CPU e memória | boxing, complexidade, Regex no loop, otimização numericamente errada | Microbenchmark |
| Banco de dados | transações, índices, N+1, main thread | Microbenchmark, `EXPLAIN QUERY PLAN`, StrictMode |
| Renderização | jank em lista, fases do Compose, alocação no draw | Layout Inspector, Macrobenchmark, Perfetto |
| Startup | `Application` gordo, código frio | `StartupTimingMetric`, Baseline Profiles |
| Memória | listener em singleton segurando a `Activity` | LeakCanary, heap dump |
| Bateria e rede | WorkManager duplicado, wakelock, requisições repetidas | Background Task Inspector, testes com tempo virtual |
| Staff | regressões no CI, produção, DI e startup | JankStats, Android vitals, benchmarks no CI |
