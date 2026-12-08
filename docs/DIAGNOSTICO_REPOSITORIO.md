# Diagnóstico do trabalho de Grafos

Revisão em 04/12/2026. Referência: `docs/enunciado.pdf`, 6 páginas. Foram examinados arquivos, branches, histórico, issues e PRs do repositório `caioceo/github-collaboration-graphs`.

## Base examinada

| Branch | Commit consultado | Situação encontrada |
| --- | --- | --- |
| `main` | `39d9d60fd2ac965464ccefa16763e3395bffc391` | Versão antiga; `AdjacencyListGraph.java` contém chaves/construtores fora de posição e `if hasVertex(u)` incompleto. Não é uma base compilável. |
| `dev` | `5b3c134262de945349b0bd20d79e717170c6d201` | Integra as estruturas e os testes mais recentes; escolhida como base desta implementação. |
| `dev-Enzo` | `b06f5418a90789b7afdf215a6634213fb288d7ad` | Testes da lista e equivalência, já incorporados em `dev` pelo PR #20. |
| `dev-thiago` | `b2b8eaa550ab5041f5ee92b44bcc3eeb23dd5ed6` | Implementações anteriores das estruturas; alterações posteriores já integradas em `dev`. |

As issues #2 a #14 permaneciam abertas. Isso não significa ausência de código: os PRs #16, #17, #19 e #20 já entregaram partes da biblioteca. Os estados abaixo refletem o conteúdo efetivo, não apenas as caixas do README ou o estado das issues.

## Comparação com o enunciado antes desta entrega

| Etapa/tarefa | Exigência do PDF | Estado em `dev` antes da implementação da API |
| --- | --- | --- |
| T1.1 | Abstração comum, índices e pesos | Parcial. Há atributos, validações e pesos de vértices; vários métodos da classe base são implementações vazias ou valores fixos, sem contrato abstrato efetivo. |
| T1.2 | Matriz direcionada, pesos, exceções e idempotência | Implementada com pendências: adicionar aresta existente lança exceção, contrariando §2.4. |
| T1.3 | Lista/mapas com comportamento equivalente | Implementada com a mesma pendência de idempotência. |
| T1.4 | Relações, conectividade fraca e completude | Parcial, com problemas descritos abaixo. |
| T1.5 | Testes de resultados, exceções e equivalência | Há 38 métodos `@Test`, dos quais 2 estão desativados. Alguns testes reforçam comportamentos diferentes do PDF. |
| T2.1 | `exportToGEPHI` público e funcional | Ausente: existe um método vazio, sem modificador `public`. |
| T2.2 | Aplicação separada demonstrando ambas as representações e toda a API | Parcial: `Main` demonstra poucas operações da matriz. O pacote `demo` contém apenas documentação. |
| T2.3 | Instruções e decisões de implementação | README e documentação estrutural existentes; parte descreve classes e fluxos ainda não implementados. |
| T2.4 | Auditoria e entrega formal da Etapa 1 | Não verificável como concluída; há inconformidades técnicas em aberto. Prazos/submissão do Canvas não estão disponíveis no repositório. |
| T3.1 | HTTP GitHub, token, paginação, limites e erros | Ausente: apenas descrição no README de `controller`. |
| T3.2 | Usuários, interações, pesos e filtros | Ausente. |
| T3.3 | Persistência e reprodução dos dados | Ausente; `data/raw` continha somente `.gitkeep`. |
| T3.4 | Índices contínuos e correspondência com usuários | Ausente. |
| T3.5 | Três redes e grafo consolidado com pesos acumulados | Ausente. |
| T4.1/T4.2 | Dois algoritmos fundamentados e implementados pelo grupo | Ausentes; pacote `algorithms` vazio. Não há seleção dos métodos documentada. |
| T4.3 | Exportações e visualizações | Ausentes; `data/gephi` vazio. |
| T4.4 | CLI final com construção, métricas, algoritmos e exportação | Ausente. |
| T4.5 | Artigo SBC de 7 a 15 páginas, PDF e fontes | Ausente; `docs/artigo.tex` vazio. |

## Inconformidades técnicas que permanecem na biblioteca

1. **Idempotência:** `AdjacencyMatrixGraph.addEdge` e `AdjacencyListGraph.addEdge` lançam exceção quando a aresta já existe. O enunciado exige que a chamada repetida não duplique a aresta. Os testes `testAddDuplicateEdgeThrowsException` precisam acompanhar a correção.
2. **Conectividade fraca:** `edgeCount >= numVertex - 1` é uma condição insuficiente. Um triângulo entre três vértices e um quarto isolado satisfaz a contagem e continua desconectado. É necessário percorrer as adjacências em ambos os sentidos.
3. **Completude direcionada:** a comparação com `n*n/2` está incorreta. Sem laços, são necessárias `n*(n-1)` arestas, ambas as direções em cada par.
4. **Predecessor:** a definição normativa de §2.4 determina que `isSuccessor(u,v)` e `isPredecessor(u,v)` sejam verdadeiros quando existe `u -> v`. O código atual usa `hasEdge(v,u)` em `isPredecessor`. A tabela de §2.3 tem um erro textual; essa divergência deve ser tratada explicitamente, seguindo §2.4 ou orientação posterior do professor.
5. **Convergência/divergência:** os métodos comparam somente índices, sem verificar se as duas arestas existem. O PDF exige arestas existentes e exceções para operações inconsistentes.
6. **Incidência:** o método não valida os índices ou a existência da aresta.
7. **Exportação:** `exportToGEPHI` não escreve nenhum arquivo e não é público.
8. **Testes desativados:** os casos de componentes desconectados e completude direcionada já indicam duas dessas falhas. Passar os testes atuais não comprova conformidade integral com o PDF.

Essas correções não foram misturadas à implementação da coleta, para manter a revisão e as responsabilidades do grupo identificáveis.

## Entrega da parte da API

Foram implementadas as camadas de T3.1, T3.2 e T3.3 necessárias para entregar dados ao indexador e ao construtor de grafos:

- Cliente HTTP GET com token do ambiente ou `.env`, paginação por `Link`, timeouts, tratamento dos limites primário/secundário, novas tentativas limitadas e mensagens de erro.
- Coleta de comentários de issues/PRs, comentários no código, aberturas, fechamentos de issues, revisões/aprovações e merges.
- Modelos `User`, `Interaction`, `InteractionType`, `Opening`, `CollectionRequest` e `CollectedData`.
- Intervalo explícito `[since, until)`, com filtragem pela data do evento, preservando interações em issues criadas antes do início.
- Pesos 2/3/4/5, direção ator → autor do recurso, identificação por id do GitHub, deduplicação e filtros documentados.
- Respostas brutas preservadas por página, retomada pelo cache, execução offline e exportação normalizada.
- CLI própria `GitHubCollectMain`, sem substituir a demonstração existente.
- Fixture sintética, 15 cenários verificáveis sem rede e adaptadores JUnit para os mesmos cenários.
- Workflow de CI para executar a suíte Maven com Java 21 ao revisar a entrega.

T3.4/T3.5 continuam com os responsáveis do grupo. A saída da coleta fornece ids estáveis, participantes, tipos, datas e pesos; ela não implementa índices contínuos nem substitui a biblioteca própria por outra biblioteca de grafos.

## Informação científica ainda ausente

O README chama o alvo de **OpenClaude**, mas não apresenta `owner/repo`, link canônico, justificativa ou datas da análise. O PDF deixa a escolha a cargo do grupo. Não é possível identificar univocamente o projeto apenas por esse nome.

Por isso, nenhum repositório foi escolhido por suposição e nenhum conjunto sintético foi apresentado como resultado científico. A aplicação exige `--repo`, `--since` e `--until`. O repositório deste trabalho pode ser usado em um teste técnico, mas isso não constitui uma escolha justificada do alvo da análise acadêmica.

Também faltam a escolha/fundamentação dos dois algoritmos, os grafos efetivos, as visualizações, os resultados e o relatório SBC.

## Validação realizada nesta entrega

- Compilação de **todas as classes de produção**, incluindo a biblioteca existente, com JDK 24 usando `javac --release 21`.
- Dependência JSON validada com fontes oficiais de `stleary/JSON-java`, tag `20250517`, equivalentes à versão declarada no Maven. As fontes auxiliares ficaram fora dos arquivos entregues/versionados.
- **15 cenários da API executados e aprovados**, usando transporte simulado em memória e esperas simuladas. O runner é `GitHubApiChecks` e os mesmos cenários estão expostos ao JUnit em `GitHubApiTest`.
- Teste da CLI real em modo offline: 14 páginas reutilizadas, **0 requisições HTTP**, 3 usuários, 2 aberturas e 9 interações; peso acumulado esperado 29. Os números são exclusivamente da fixture de teste.
- Verificação da direção das interações, histórico de dois fechamentos, aprovação sem duplicação, filtros, início inclusivo/fim exclusivo e igualdade do resultado online simulado/offline.
- A suíte Maven/JUnit completa não pôde ser executada localmente: o ambiente não resolve os hosts de download e bloqueia conexões. Não se afirma aprovação dos testes antigos ou validação online contra o alvo acadêmico. O CI permite completar essa verificação em um ambiente com acesso às dependências.

## Próximas dependências do grupo

1. Registrar o `owner/repo` e o período escolhidos; executar e preservar a coleta real.
2. ~~Corrigir as inconformidades da biblioteca e revisar os testes que contradizem o PDF.~~ **(Concluído na `dev`: contratos abstratos, idempotência, conectividade fraca por BFS, completude direcionada `n*(n-1)`, validação nos predicados, `isPredecessor` conforme §2.4, `exportToGEPHI` GEXF 1.3 e `GraphLibraryDemo`.)**
3. ~~Implementar T3.4/T3.5 sobre `CollectedData`, usando a API da biblioteca própria e agregando cada evento uma única vez.~~ **(Concluído na `dev`: `UserIndexer`, `GraphBuilderController`, `CollaborationGraphs`, deserialização `CollectedData.loadFromFile` e testes unitários.)**
4. Implementar e testar os dois algoritmos (Sprint 4); produzir exportações da coleta real, análises e artigo SBC.

Instruções de uso e contrato de integração: [`API_GITHUB.md`](API_GITHUB.md).
