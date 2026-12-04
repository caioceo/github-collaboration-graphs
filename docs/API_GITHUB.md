# Coleta e normalização da API do GitHub

Esta entrega implementa a coleta da Etapa 2 (§3.2 e os dados necessários a §3.3). O repositório analisado e as datas são parâmetros obrigatórios. O nome “OpenClaude” presente no README ainda não identifica um endereço canônico.

## Arquitetura

| Componente | Responsabilidade |
| --- | --- |
| `cli/GitHubCollectMain` | Valida argumentos, carrega token e executa coleta/exportação. |
| `controller/GitHubCollectorController` | Orquestra endpoints e transforma eventos em dados do domínio. |
| `controller/github/GitHubApiClient` | Requisições GET, paginação, timeouts, retries e limites. |
| `controller/github/RawResponseStore` | Persistência atômica por URL e leitura para reprodução. |
| `controller/github/Environment` | Leitura segura do `.env`; ambiente tem precedência. |
| `model/github/*` | Contrato dos usuários, aberturas, eventos e período. |

O coletor não importa `model/graph`. A etapa seguinte consome `CollectedData` e constrói os grafos com a biblioteca própria. A única dependência nova em produção é `org.json:json:20250517`, usada para parsing/serialização; nenhuma biblioteca externa de grafos foi incluída.

## Preparação

Requer JDK 21 ou superior e Maven, pelo Wrapper do projeto ou por instalação local. A primeira execução precisa de internet para baixar as dependências.

```powershell
Copy-Item .env.example .env
# Preencha GITHUB_TOKEN no arquivo .env, sem adicioná-lo ao Git.
.\mvnw.cmd test
```

Alternativa para quem já tem Maven: `mvn test`.

`GITHUB_TOKEN` definido no ambiente tem precedência sobre `.env`. São aceitos valores sem aspas, com aspas simples/duplas e prefixo `export`. Nenhum arquivo é executado como script. Sem token, o GitHub permite requisições a dados públicos, com um limite menor por IP.

Para token fino, use somente leitura de Issues/Pull requests do alvo quando a configuração exigir permissões. Confira acesso e políticas do proprietário do repositório. Não conceda escrita para esta coleta.

## Executar

Substitua `OWNER/REPO` e as datas pela escolha documentada do grupo. Os valores abaixo ilustram a sintaxe e não definem o alvo científico.

```powershell
.\mvnw.cmd compile exec:java "-Dexec.mainClass=br.pucminas.grafos.cli.GitHubCollectMain" "-Dexec.args=--repo OWNER/REPO --since 2026-11-01T00:00:00Z --until 2026-12-01T00:00:00Z --raw data/raw/coleta-01 --output data/processed/coleta-01.json"
```

No Linux/macOS, use `./mvnw` no lugar de `.\mvnw.cmd`. Os argumentos são iguais. Datas usam ISO 8601 com fuso, como `2026-11-01T00:00:00Z`; internamente são convertidas em instantes UTC.

| Argumento | Regra |
| --- | --- |
| `--repo` | Nome canônico `owner/repo`, sem URL e sem sufixo `.git`. |
| `--since` | Início inclusivo pela data de cada evento. |
| `--until` | Fim exclusivo, posterior ao início. |
| `--raw` | Pasta das páginas brutas desta coleta. |
| `--output` | JSON normalizado, fora da pasta `raw`. |
| `--env` | Opcional; padrão `.env` no diretório de execução. |
| `--offline` | Opcional; proíbe chamadas à API e exige todas as páginas no cache. |
| `--help` | Mostra a sintaxe. |

A saída no terminal informa usuários, aberturas, interações, número de requisições, páginas reutilizadas e motivos de exclusão. A exportação só acontece após todas as consultas necessárias terminarem. Falhas retornam código diferente de zero; uma exportação anterior no mesmo caminho não é apagada em caso de falha.

### Retomar e reproduzir

Se a coleta parar por erro ou limite, execute novamente **com a mesma pasta `raw` e os mesmos parâmetros**. Páginas já salvas são reutilizadas. Para atualizar a fotografia dos dados, use uma **nova pasta `raw`**: a reutilização de cache é deliberada e não faz atualização condicional por ETag.

```powershell
.\mvnw.cmd compile exec:java "-Dexec.mainClass=br.pucminas.grafos.cli.GitHubCollectMain" "-Dexec.args=--repo OWNER/REPO --since 2026-11-01T00:00:00Z --until 2026-12-01T00:00:00Z --raw data/raw/coleta-01 --output data/processed/reproducao.json --offline"
```

`--offline` se refere à **coleta de dados**. Para executar também o Maven sem rede, instale dependências/plugins e compile antes; depois é possível usar a opção Maven `-o` com os componentes já disponíveis. Páginas ausentes ou corrompidas causam falha explícita, sem fallback para rede no modo offline.

## Endpoints e transformação

| Endpoint relativo a `/repos/{owner}/{repo}` | Uso |
| --- | --- |
| raiz do repositório | Nome canônico, visibilidade pública, URL e estrelas. |
| `/issues?state=all&sort=created&direction=asc&per_page=100&since=...` | Issues e PRs, incluindo fechados. Autor e data de abertura. |
| `/issues/{n}/comments?per_page=100` | Comentários de conversa em issues e PRs. |
| `/issues/{n}/timeline?per_page=100` | Fechamentos de issues; cada fechamento tem id e ator próprios. |
| `/pulls/{n}/comments?per_page=100` | Comentários nas linhas/diffs do PR. |
| `/pulls/{n}/reviews?per_page=100` | Revisões submetidas e aprovações. |
| `/pulls/{n}` | `merged_at` e `merged_by` para integração do PR. |

Todas as listas seguem `Link: rel="next"` até a última página. O cliente recusa links fora da origem da API e ciclos de paginação. Redirecionamentos não são seguidos automaticamente: em caso de repositório movido, a mensagem orienta usar o nome canônico em outra coleta.

`since` no endpoint de issues filtra **atualizações**, não apenas criação. Por isso uma issue antiga pode produzir uma interação válida no intervalo. A seleção final usa `created_at` dos comentários/fechamentos, `submitted_at` das revisões e `merged_at` do merge. Recursos criados a partir do fim exclusivo são descartados. Não há limite artificial de páginas ou amostragem silenciosa.

## Regras da modelagem

| Evento normalizado | Rede | Direção | Peso |
| --- | --- | --- | --- |
| `ISSUE_COMMENT` | Discussões | Comentador → autor da issue | 2 |
| `PULL_REQUEST_COMMENT` | Discussões | Comentador → autor do PR | 2 |
| `REVIEW_COMMENT` | Discussões | Autor do comentário no código → autor do PR | 2 |
| `ISSUE_CLOSED` | Gerenciamento de issues | Usuário que fechou → autor da issue | 3 |
| `PULL_REQUEST_REVIEW` | Revisão/integração | Revisor → autor do PR | 4 |
| `PULL_REQUEST_APPROVAL` | Revisão/integração | Aprovador → autor do PR | 4 |
| `PULL_REQUEST_MERGE` | Revisão/integração | Responsável pelo merge → autor do PR | 5 |

- `APPROVED` produz uma aprovação de peso 4; não produz uma segunda revisão para o mesmo id. `COMMENTED` e `CHANGES_REQUESTED` produzem revisões. `PENDING` e `DISMISSED` são excluídos e contabilizados.
- Comentário inline e submissão de revisão possuem ids/tipos distintos e representam ações diferentes. O comentário não é extraído novamente do texto ou da timeline da revisão.
- Fechamentos de PR sem merge não são tratados como fechamento de issue. Merges são obtidos exclusivamente dos detalhes do PR; não são repetidos pela timeline.
- Reabrir e fechar uma issue novamente pode gerar dois eventos de fechamento distintos. Deduplicar por par de usuários ou número de issue destruiria essa informação.
- Cada `eventId` inclui repositório, categoria de endpoint e id do evento. Categorias diferentes não colidem. O merge usa o número único do PR.
- Usuários usam o **id numérico estável do GitHub**. O login é preservado como rótulo; não é utilizado como índice contínuo do grafo. Os usuários são ordenados por id para saída determinística.
- Contas com tipo diferente de `User`, logins terminados em `[bot]`, `ghost` e `deleted-user` são excluídos. Usuário/ator ausente, id ausente ou timestamp inválido é diagnosticado e não gera aresta.
- Interações consigo mesmo são excluídas por id ou login igual sem distinção de maiúsculas. Usuários humanos já identificados podem permanecer como vértices isolados.
- **Aberturas são preservadas em `openings`** como `ISSUE_OPENED` e `PULL_REQUEST_OPENED`. Uma abertura identifica seu autor, mas não fornece outro participante obrigatório. Ela não gera um destinatário inventado nem laço. A rede de gerenciamento recebe o fechamento quando há ator e autor distintos; o autor da abertura é o destino. Aberturas de PR também preservam sua autoria para as revisões/merges.
- Não são criadas arestas para menções no texto, assignees, autores de commits ou participantes inferidos. Cada evento modelado tem uma única origem e um único destino.

## Contrato de saída e integração

`CollectedData` pode ser usado diretamente em Java:

```java
var api = new GitHubApiClient(token, new RawResponseStore(Path.of("data/raw/coleta-01")),
        GitHubApiClient.Mode.ONLINE);
var request = new CollectionRequest("owner/repo", Instant.parse("2026-11-01T00:00:00Z"),
        Instant.parse("2026-12-01T00:00:00Z"));
CollectedData data = new GitHubCollectorController(api).collect(request);
// data.users(): ids/logins; data.interactions(): eventos; data.openings(): aberturas.
```

O JSON contém `schemaVersion`, `complete`, repositório/estrelas, limites do período, `users`, `openings`, `interactions` e `exclusions`. `complete=true` significa que todas as páginas requisitadas para o recorte foram processadas; não significa que eventos apagados/ocultos pela plataforma possam ser recuperados. Exclusões documentam a perda de registros não modeláveis.

Exemplo ilustrativo de uma interação:

```json
{
  "eventId": "owner/repo:issue_comment:12345",
  "sourceUserId": 20,
  "targetUserId": 10,
  "type": "ISSUE_COMMENT",
  "weight": 2,
  "network": "DISCUSSIONS",
  "occurredAt": "2026-11-05T12:00:00Z",
  "resourceNumber": 7,
  "url": "https://github.com/owner/repo/issues/7#issuecomment-12345"
}
```

T3.4 deve produzir uma correspondência única entre `users.id` e índices `0..n-1`, compartilhada pelas três redes e pelo consolidado. T3.5 deve acumular `weight` por par ordenado, consultar/inserir a aresta usando a biblioteca própria e acrescentar cada interação **uma vez** ao consolidado. `openings` não entram automaticamente na soma de pesos.

## Persistência e limites operacionais

Cada página é salva como `SHA256(URL).json`, contendo URL, instante da consulta, status, cabeçalhos de paginação/limites e **corpo original da resposta como string**. O SHA da URL é uma chave de arquivo, não um comprovante criptográfico de autenticidade do conteúdo. Tokens e cabeçalhos de requisição não são persistidos. Escritas usam arquivo temporário e substituição atômica quando suportada pelo sistema.

O cliente usa timeout de conexão de 15 s e de requisição de 30 s. São até quatro tentativas por página. Falhas de conexão e HTTP 5xx usam esperas 1/2/4 s; HTTP 429 e limites HTTP 403 respeitam `Retry-After` e/ou `X-RateLimit-Reset`. O limite secundário sem indicação de prazo usa 60 s. O orçamento total de espera por página é 60 s: se o prazo exigido for maior, a coleta para e preserva o cache para uma tentativa posterior.

HTTP 401, 403 sem sinal de rate limit, 404, 410 e demais erros permanentes interrompem a coleta sem insistência. Não há fallback para uma lista vazia em caso de erro.

Limitações: a API expõe o estado público disponível na consulta, não uma fotografia histórica perfeita. Dados apagados, contas removidas, revisões dispensadas e mudanças de login podem reduzir a reconstrução histórica. Consultas paginadas a um repositório em alteração também não formam uma transação atômica; retomadas podem misturar instantes de coleta. Preserve a pasta bruta efetivamente analisada e registre essas limitações no artigo. O filtro de bots depende dos metadados e padrões documentados, podendo não identificar automações que usam contas humanas.

`data/raw/*/` e `data/processed/` estão ignorados no Git para evitar commits involuntários de grandes coletas. O enunciado permite entregar scripts/instruções em lugar dos dados. Para a entrega final, inclua deliberadamente o conjunto utilizado no pacote ou registre suas instruções de obtenção e versão.

## Testes e estado de validação

```powershell
# Somente os testes da API
.\mvnw.cmd "-Dtest=GitHubApiTest" test

# Suíte completa do projeto
.\mvnw.cmd test
```

Há 15 cenários sem rede: paginação/cache, bloqueio de origem externa, ciclos, retries 5xx/429, falha de conexão, limites primário/secundário, orçamento de espera, erros permanentes, esgotamento de tentativas, cache ausente/corrompido, JSON inválido, `.env`, transformação/reprodução/CLI, interrupção e validação dos parâmetros. Uma fixture inclui issue antiga, aprovação, merge, dois fechamentos, bots, dados ausentes e limites temporais.

O mesmo código pode ser executado por `GitHubApiChecks.main` com classes de teste/fixtures no classpath. Isso permitiu validar localmente todos os cenários apesar do bloqueio a sockets/downloads. O caminho HTTP real e a suíte JUnit completa precisam ser executados em ambiente com rede e dependências disponíveis. Nenhum dado da fixture representa resultados reais do alvo acadêmico.

## Referências técnicas

- [GitHub: paginação REST](https://docs.github.com/en/rest/using-the-rest-api/using-pagination-in-the-rest-api).
- [GitHub: limites REST](https://docs.github.com/en/rest/using-the-rest-api/rate-limits-for-the-rest-api).
- [GitHub: timeline de issues e PRs](https://docs.github.com/en/rest/issues/timeline).
- [GitHub: revisões de PRs](https://docs.github.com/en/rest/pulls/reviews).
- [JSON-java, versão utilizada](https://github.com/stleary/JSON-java/tree/20250517).
