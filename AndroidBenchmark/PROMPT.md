# Prompt reutilizável: transformar um documento num laboratório hands-on de engenharia Android

> Copie o bloco abaixo para o Claude Code, aberto na pasta onde o projeto deve nascer.
> Preencha as variáveis `{{ }}` (tabela no fim). Os blocos marcados como **[AJUSTÁVEL]** são os que
> você costuma mudar de um projeto para outro (arquitetura, bibliotecas, DI). O resto é o contrato
> que mantém todos os projetos com o mesmo formato: JankyPulse (`android-benchmark-lab`),
> `flow/stateflow_vs_sharedflow`, `flow/server_sent_events` e `android-lab-2048-game`.

---

```text
Quero estudar a fundo {{TEMA}} construindo um laboratório prático, a partir do documento
{{CAMINHO_DO_DOCUMENTO}} (e, se houver, {{DOCUMENTOS_EXTRAS}}).

A ESSÊNCIA (não negociável)
- O objetivo é me preparar para entrevistas de Android SÊNIOR e STAFF estudando problemas REAIS
  que esses engenheiros resolvem em apps com milhões de usuários: não exemplos de tutorial.
- O aprendizado é hands-on: eu digito o código, QUEBRO DE PROPÓSITO, observo o sintoma com a
  ferramenta certa, MEÇO, corrijo e meço de novo. Errar, medir e entender é o objetivo.
- O documento de entrada é um PONTO DE PARTIDA, não a verdade. Leia-o inteiro, implemente o que
  ele propõe, e corrija o que estiver errado, desatualizado ou mal medido. Toda correção vira
  conteúdo: tabela "O que mudou em relação ao documento" (proposta | problema | correção) e uma
  explicação didática no passo do guia em que o erro aparece.
- Profundidade de staff: além do "como", o "porquê", os trade-offs, quando NÃO fazer, como isso
  se comporta em produção, como evitar regressão numa organização grande (CI, métricas, donos).

REFERÊNCIAS DE FORMA E TOM (leia antes de começar)
- {{PROJETOS_DE_REFERENCIA}}
  Leia README, GUIA, ARQUITETURA, 01_teoria e 02_perguntas de pelo menos um, e copie a estrutura.
- Se houver uma imagem de arquitetura ({{IMAGEM_DE_ARQUITETURA}}), siga-a para organizar pastas.

STACK [AJUSTÁVEL]
- Android nativo, Kotlin, Jetpack Compose + Material 3. Nada de XML de layout.
- Versões estáveis mais recentes. AGP 9 com Kotlin embutido (não aplique
  org.jetbrains.kotlin.android), KSP quando houver processador, version catalog, JDK toolchain 17,
  minSdk {{MIN_SDK}} (26 por padrão), targetSdk/compileSdk mais recentes.
- Navegação (se houver mais de uma tela): Navigation 3, chaves @Serializable : NavKey,
  rememberSaveableStateHolderNavEntryDecorator + rememberViewModelStoreNavEntryDecorator.
- Bibliotecas obrigatórias deste projeto: {{BIBLIOTECAS}}.
- Bibliotecas proibidas: {{BIBLIOTECAS_PROIBIDAS}}.
- Testes: JUnit4, kotlinx-coroutines-test (runTest, tempo virtual), Turbine. Instrumentação só
  quando o tema exigir (ex.: banco, Compose, LeakCanary, benchmark).

ARQUITETURA [AJUSTÁVEL]
- {{ARQUITETURA}}
  Padrão (se eu não disser outra coisa): MVVM + MVI, fluxo unidirecional
  Screen → Event → ViewModel → State/Effect → Screen.
  * Estado: sealed class <Feature>UiState. Eventos: sealed interface <Feature>Event com UMA entrada
    fun onEvent(event). Efeitos one-shot: sealed interface <Feature>Effect via
    Channel(BUFFERED).receiveAsFlow() + ObserveAsEvents (repeatOnLifecycle, Main.immediate).
  * StateFlow com stateIn(viewModelScope, WhileSubscribed(5_000), inicial) quando o estado deriva
    de fontes reativas. Nunca exponha tipos mutáveis.
  * <Feature>Route (stateful: ViewModel, coleta) + <Feature>Screen (stateless, com @Preview).
  * Feature: data/{remote,repository,mapper}, domain/{model,repository,usecase},
    presentation/{screen,component,state,event,effect,viewmodel}. Crie só as pastas usadas.
  * UseCase só com regra de negócio compartilhada; se não criar, explique onde entraria.
- Modularização: {{MODULARIZACAO}} (ex.: ":app, :core:*, :feature:*, :benchmark:*" ou
  "single module com pacotes core/ e feature/"). Feature não depende de feature.
- Injeção de dependência: {{DI}}
  Padrão: sem biblioteca na v1 (AppContainer manual com `by lazy` = single e `fun new…()` =
  factory). Migrar para Koin/Hilt e para AndroidX App Startup fica como passo BÔNUS, medindo
  o impacto.

FORMATO DO LABORATÓRIO
- Cada problema existe em DUAS versões lado a lado, alternáveis em runtime (switch na tela +
  extra de Intent para testes/benchmarks) ou em build (flag Gradle → BuildConfig) quando o
  problema acontece antes de qualquer tela (ex.: startup). Mesma build, mesmos dados: muda UMA
  variável por vez.
- Cada correção é VALIDADA por algo automatizado: teste unitário, teste instrumentado,
  microbenchmark, macrobenchmark, asserção de plano de query, asserção de vazamento.
- Instrumente o código para as ferramentas (trace sections com nomes estáveis, testTag como
  resource-id, ReportDrawnWhen etc.) e diga em que ferramenta cada sintoma aparece.

ENTREGÁVEIS
Na pasta {{PASTA_DO_TEMA}}:
1. 01_teoria.md: seções numeradas e estáveis (o guia linka para elas), do "por que importa" até
   armadilhas (⚠️) e a tabela de correções do documento. Referências oficiais no fim.
2. 02_perguntas_e_respostas.md: perguntas numeradas (Q1…), resposta de nível sênior, o que torna
   a resposta de nível staff e 💡 follow-up provável. Feche com um simulado de entrevista
   (como contar a história do projeto: problema, medição, causa, correção, validação, números).
3. README.md da pasta: o que é, mapa dos documentos e como começar.
Na pasta do projeto {{PASTA_DO_PROJETO}}:
4. Projeto Gradle ESQUELETO que compila e cujos testes passam (assembleDebug + testes unitários):
   Gradle, catálogo, módulos com build files, tema, Activity/Application, navegação, design
   system, pastas da arquitetura com .gitkeep e telas placeholder para os labs. O código do tema
   NÃO fica no esqueleto: fica no guia.
5. GUIA.md: passos numerados. Cada passo tem 🎯 Objetivo · 📚 Conceito (link para a teoria) ·
   🛠️ Implementação (caminho de cada arquivo + código) · ✅ Como verificar · 💥 Quebre de
   propósito · 🎤 Pergunta de entrevista (link para as perguntas). Partes que eu escrevo sozinho
   ficam como exercício com dica e solução em <details>. Inclua os NÚMEROS que você mediu
   (com a ressalva de aparelho/emulador) e termine com passos bônus de nível staff.
6. README.md do projeto: o que o app faz, o que vou aprender, pré-requisitos, como rodar cada tipo
   de teste/benchmark, checklist dos passos, perguntas que o projeto cobre.
7. docs/arquitetura.md (ou ARQUITETURA.md): propósito, mapa e grafo de módulos, anatomia de uma
   feature, contrato MVVM+MVI com exemplos do projeto, como os componentes conversam
   (inicialização, DI, navegação, fluxo de dados de cada lab, threads e escopos), onde cada
   ferramenta encosta no código, variantes de build, como a arquitetura evolui quando o app
   cresce, e a tabela "o que mudou em relação ao documento".
8. PROMPT.md: este prompt, atualizado com o que você aprendeu fazendo o projeto.

QUALIDADE (não negociável)
- Antes de escrever o guia, implemente a SOLUÇÃO COMPLETA numa cópia temporária (fora do projeto),
  rode build, testes e, quando houver, benchmarks no emulador/aparelho conectado. Só então copie
  os trechos para o guia (de preferência extraindo regiões marcadas do código que compilou).
  Código do guia que não compila é bug seu, não aprendizado meu.
- Não deixe a solução completa dentro do projeto: o esqueleto é para eu digitar.
- Kotlin idiomático, CancellationException sempre relançada, nada de GlobalScope, estado
  imutável, update {} para read-modify-write, relógios monotônicos e injetáveis, seeds fixas.
- Números de emulador são só relativos: diga isso sempre que mostrar um.
- Textos em português do Brasil; nomes de código em inglês.
- Não apague nada meu sem perguntar; se substituir um template, diga.

AO TERMINAR
- Liste o que foi criado, o resultado de build/testes/benchmarks (com os números), quantos passos
  o guia tem e o que ficou de fora (e por quê).
```

---

## Variáveis

| Variável | Exemplo (JankyPulse) |
|---|---|
| `{{TEMA}}` | análise de performance de apps Android (jank, startup, memória, banco, bateria, rede) |
| `{{CAMINHO_DO_DOCUMENTO}}` | `android-benchmark-lab/Projeto JankyPulse de Performance Android.pdf` |
| `{{DOCUMENTOS_EXTRAS}}` | `AndroidBenchmark/docs/arquitetura.md` |
| `{{PROJETOS_DE_REFERENCIA}}` | `flow/stateflow_vs_sharedflow`, `flow/server_sent_events`, `android-lab-2048-game` |
| `{{IMAGEM_DE_ARQUITETURA}}` | `arch_android_atualizada.jpeg` |
| `{{MIN_SDK}}` | 26 |
| `{{BIBLIOTECAS}}` | Room, WorkManager, androidx.benchmark (micro e macro), baselineprofile, profileinstaller, LeakCanary, androidx.tracing, kotlinx-collections-immutable |
| `{{BIBLIOTECAS_PROIBIDAS}}` | Hilt, Koin (na v1), Retrofit (rede fake), Robolectric |
| `{{ARQUITETURA}}` | MVVM + MVI, sealed class para UiState, sealed interface para Event e Effect |
| `{{MODULARIZACAO}}` | `:app`, `:core:{common,designsystem,engine,database}`, `:feature:{home,dashboard,animation,portfolio,telemetry}`, `:benchmark:{micro,macro}` |
| `{{DI}}` | manual (AppContainer); Koin e App Startup como passos bônus |
| `{{PASTA_DO_TEMA}}` | `android-benchmark-lab/` |
| `{{PASTA_DO_PROJETO}}` | `android-benchmark-lab/AndroidBenchmark/` |

## Ajustes pontuais comuns

Acrescente uma linha ao fim do prompt em vez de reescrevê-lo:

- **Outra arquitetura:** "Use MVVM puro com data class de estado (sem sealed) e explique o trade-off no
  arquitetura.md."
- **Outra DI:** "Use Koin desde a v1 (koin-bom, koin-android, koin-androidx-compose); o passo bônus
  passa a ser migrar para Hilt."
- **Single module:** "Um módulo só (`:app`) com pacotes `core/` e `feature/`; modularizar vira passo bônus."
- **Menos ajuda:** "Nos passos X a Y mostre só a assinatura e os testes que devem passar; a
  implementação fica em `<details>`."
- **Sem aparelho conectado:** "Não rode instrumentação/benchmarks; marque no guia quais números eu
  devo medir e onde anotá-los."
- **Tema sem tela** (Gradle, R8, build): "O app é um laboratório com uma tela por experimento que só
  mostra o resultado; os experimentos são módulos/tarefas Gradle."
- **Foco em um subtema:** "Só os labs de startup e Baseline Profile; aprofunde em App Startup,
  dex layout e Cloud Profiles."

## Dicas de uso

- **Um tema por vez.** O prompt manda ler o documento inteiro, implementar e medir: consome contexto
  e tempo de emulador. Deixe um emulador (ou aparelho) ligado antes de começar.
- **Documento ruim também serve.** Quanto mais erros o documento tiver, mais rica fica a tabela de
  correções: é exatamente a habilidade que a entrevista staff testa (revisar uma proposta e achar
  o que está errado, com evidência).
- **Guarde os números.** Os do seu aparelho valem mais do que os do guia; anote-os no checklist do
  README do projeto.
