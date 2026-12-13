# Revisão de Literatura: Grafos em Redes de Colaboração no GitHub e em Gestão de Projetos / PMO

Levantamento de **8 artigos revisados por pares** para apoio à fundamentação teórica, escolha dos algoritmos (Sprint 4) e redação do artigo SBC (`docs/artigo.tex`), acompanhados das entradas BibTeX em [`docs/referencias.bib`](referencias.bib):
- **Eixo 1 (Artigos 1–4):** trabalhos similares de modelagem e análise de redes de colaboração no GitHub / software open source.
- **Eixo 2 (Artigos 5–8):** aplicação de teoria de grafos e Análise de Redes Sociais (SNA) à gestão de projetos, portfólios e PMO (*Project Management Office*).

## Quadro Comparativo

| # | Artigo | Eixo | Técnicas / Métricas de Grafos | Conexão com o trabalho |
| --- | --- | --- | --- | --- |
| 1 | Thung et al. (2013) | GitHub / OSS | Grau, PageRank em grafos dev–dev e projeto–projeto | Justifica PageRank para identificar colaboradores centrais além da contagem bruta |
| 2 | Lima, Rossi & Musolesi (2014) | GitHub / OSS | Grafos multicamada, distribuição de graus (lei de potência), reciprocidade | Fundamenta a separação entre interações técnicas reais e popularidade superficial |
| 3 | Joblin et al. (2017) | GitHub / OSS | Centralidade de autovetor, núcleo-periferia (*core-periphery*) | Sustenta diretamente a distinção entre **volume de participação** e **importância estrutural** |
| 4 | Moradi-Jamei et al. (2021) | GitHub / OSS | Caminhos aleatórios (RNBRW) + Louvain (detecção de comunidades) | Fundamenta detecção de comunidades ponderadas pela força da colaboração |
| 5 | Killen & Kjaer (2012) | Gestão de Projetos / PMO | Mapeamento visual de redes (*Visual Project Mapping*) de interdependências | Mostra o valor da visualização de grafos (ex.: Gephi) combinada a processos de governança |
| 6 | Ellinas et al. (2015) | Gestão de Projetos / PMO | Grafos direcionados AON, simulação de falhas em cascata, risco sistêmico | Demonstra por que métricas locais isoladas não capturam criticidade estrutural em projetos |
| 7 | Al Zaabi & Bashir (2020) | Portfólio / PMO | SNA (graus de entrada/saída, centralidades) + Fuzzy TOPSIS + MICMAC | Modela interdependências direcionadas entre projetos para priorização em PMO |
| 8 | Nunes & Abreu (2020) | Gestão de Projetos / PMO | SNA (grau, intermediação, proximidade) integrada a riscos e fatores críticos | Usa centralidade e intermediação para detectar gargalos e silos comportamentais no PMO |

---

## Eixo 1 — Trabalhos Similares: Redes de Colaboração no GitHub

### 1. Network Structure of Social Coding in GitHub
- **Autores:** Ferdian Thung, Tegawendé F. Bissyandé, David Lo, Lingxiao Jiang (2013)
- **Veículo:** *17th European Conference on Software Maintenance and Reengineering (CSMR)* — IEEE
- **DOI:** [10.1109/CSMR.2013.41](https://doi.org/10.1109/CSMR.2013.41)
- **Chave BibTeX:** `thung2013network`

- **Resumo:** Um dos primeiros estudos empíricos a modelar o GitHub como uma rede de "codificação social", analisando a estrutura macroscópica de interações entre projetos e desenvolvedores.
- **Metodologia:** Mineração de repositórios públicos do GitHub, construção de dois grafos distintos (**desenvolvedor–desenvolvedor** e **projeto–projeto**) e cálculo de métricas de conectividade (grau dos vértices) e ranqueamento de influência com o algoritmo **PageRank**.
- **O que foi feito:** Os autores coletaram dados de **100.000 projetos** e **30.000 desenvolvedores**, construíram as duas redes a partir de colaborações e projetos compartilhados e aplicaram PageRank para identificar projetos âncora e desenvolvedores influentes no ecossistema.
- **Conclusão:** As redes do GitHub apresentam estrutura livre de escala (*scale-free*), com forte concentração de conexões em um núcleo pequeno de hubs e uma longa cauda de nós pouco conectados. O PageRank mostrou-se eficaz para revelar atores e projetos estruturalmente centrais, superando métricas isoladas como contagem simples de commits ou seguidores.
- **Limitações:**
  - Amostra limitada a um recorte estático de 100 mil projetos e 30 mil usuários em um momento de rápido crescimento da plataforma.
  - Arestas construídas a partir de metadados públicos podem misturar colaborações técnicas profundas com interações superficiais (ex.: *stars* ou contribuições triviais).

---

### 2. Coding Together at Scale: GitHub as a Collaborative Social Network
- **Autores:** Antonio Lima, Luca Rossi, Mirco Musolesi (2014)
- **Veículo:** *8th International AAAI Conference on Weblogs and Social Media (ICWSM)*
- **DOI:** [10.1609/icwsm.v8i1.14552](https://doi.org/10.1609/icwsm.v8i1.14552)
- **Chave BibTeX:** `lima2014coding`

- **Resumo:** Estudo quantitativo em larga escala que analisa o GitHub simultaneamente como rede social tradicional e como plataforma de desenvolvimento colaborativo de software.
- **Metodologia:** Análise de logs de eventos do GitHub Archive ao longo de **18 meses** (março de 2012 a setembro de 2013), construindo múltiplas camadas de grafos (grafo social de *followers* e redes de colaboração mediadas por repositórios: *forks*, *pushes*, *pull requests* e *watches*) e avaliando distribuição de graus, reciprocidade e proximidade geográfica.
- **O que foi feito:** Foram processados **183,54 milhões de eventos**, cobrindo **2,19 milhões de usuários** e **5,68 milhões de repositórios**, comparando atividade técnica real com popularidade social e analisando o impacto da localização física nas colaborações.
- **Conclusão:** Contribuidores por projeto, observadores e seguidores seguem distribuições de **lei de potência**. A rede social do GitHub tem **baixa reciprocidade** (usuários seguem mantenedores para acompanhar novidades, não por vínculo mútuo) e existe forte desconexão entre volume de atividade técnica e número de seguidores (fenômeno dos *"programming rock stars"*). Além disso, a proximidade geográfica influencia significativamente quem colabora com quem.
- **Limitações:**
  - Restrito a eventos e repositórios públicos (projetos privados e corporativos ficaram fora da análise).
  - Contagem uniforme de eventos da plataforma não distingue automaticamente ações de bots ou gestos rasos de colaboração técnica real.
  - Dados de geolocalização dependem de preenchimento voluntário no perfil do usuário, gerando lacunas e necessidade de aproximação.

---

### 3. Classifying Developers into Core and Peripheral: An Empirical Study on Count and Network Metrics
- **Autores:** Mitchell Joblin, Sven Apel, Claus Hunsen, Wolfgang Mauerer (2017)
- **Veículo:** *39th IEEE/ACM International Conference on Software Engineering (ICSE)*
- **DOI:** [10.1109/ICSE.2017.23](https://doi.org/10.1109/ICSE.2017.23)
- **Chave BibTeX:** `joblin2017classifying`

- **Resumo:** Investiga empiricamente como classificar desenvolvedores em **núcleo (*core*)** e **periferia (*peripheral*)** em projetos de software livre, comparando métricas tradicionais de contagem (commits, linhas alteradas) com métricas baseadas em grafos de colaboração.
- **Metodologia:** Estudo misto em **10 projetos open source maduros**, comparando classificações obtidas por métricas de contagem (ex.: regra 80/20 de commits) contra métricas relacionais sobre redes de colaboração (como **centralidade de autovetor** e modelagem de blocos núcleo–periferia). Como referência (*ground truth*), aplicaram um questionário a **166 desenvolvedores** desses projetos.
- **O que foi feito:** Construíram redes relacionais granulares de co-alteração/colaboração entre desenvolvedores, calcularam estabilidade posicional ao longo do tempo e validaram qual família de métricas (contagem vs. grafo) melhor reproduzia a percepção real das equipes sobre quem compõe o núcleo técnico.
- **Conclusão:** Embora métricas de contagem tenham consistência interna entre si, **métricas baseadas em redes/grafos alinham-se muito mais à percepção real dos desenvolvedores** sobre quem é *core* ou periférico. Desenvolvedores de núcleo exibem maior estabilidade estrutural ao longo do tempo e se coordenam fortemente com outros membros do núcleo.
- **Limitações:**
  - Validade externa restrita a 10 projetos open source grandes e maduros (não necessariamente generalizável a projetos pequenos ou corporativos fechados).
  - A validação por *survey* está sujeita a viés de memória e visão parcial de cada respondente sobre outros subtimes.
  - A dicotomização em *core* vs. *peripheral* depende de limiares (*thresholds*) escolhidos para converter escores contínuos em categorias.
  - Interações fora do controle de versão (listas de e-mail, chats, discussões de design) não aparecem em grafos construídos apenas a partir de commits.

---

### 4. Community Formation and Detection on GitHub Collaboration Networks
- **Autores:** Behnaz Moradi-Jamei, Brandon L. Kramer, J. Bayoán Santiago Calderón, Gizem Korkmaz (2021)
- **Veículo:** *IEEE/ACM International Conference on Advances in Social Networks Analysis and Mining (ASONAM)*
- **DOI:** [10.1145/3487351.3488278](https://doi.org/10.1145/3487351.3488278) | **arXiv:** [2109.11587](https://arxiv.org/abs/2109.11587)
- **Chave BibTeX:** `moradijamei2021community`

- **Resumo:** Propõe um método mais preciso para detectar comunidades reais de colaboração no GitHub, mitigando o limite de resolução de algoritmos clássicos de modularidade em redes muito grandes.
- **Metodologia:** Combina pré-processamento por **caminhos aleatórios sem retrocesso com renovação ponderados pela força da colaboração (CSRNBRW)** seguido do algoritmo **Louvain** para detecção de comunidades, avaliando depois fatores explicativos (linguagem de programação principal e país) com testes de homogeneidade qui-quadrado.
- **O que foi feito:** Aplicaram o método a uma base histórica de **1,8 milhão de usuários do GitHub** e suas contribuições em repositórios, comparando as partições obtidas pelo Louvain padrão contra o pipeline CSRNBRW + Louvain.
- **Conclusão:** Enquanto o Louvain puro tendia a gerar macro-comunidades artificiais (acima de 150 membros), o CSRNBRW + Louvain recuperou equipes realistas de desenvolvimento open source (predominantemente grupos de 1–4 ou pequenos times coesos). O crescimento das comunidades segue padrão *scale-free* com apego preferencial a hubs estabelecidos, e a **linguagem de programação principal** atua como forte eixo gravitacional de formação de comunidades.
- **Limitações:**
  - Esparsidade de dados demográficos/geográficos (muitos países têm poucos usuários representados), prejudicando a significância estatística dos testes de homogeneidade por país.
  - Mesmo com o pré-processamento por caminhadas aleatórias, heurísticas gulosas baseadas em modularidade mantêm limitações estruturais em grafos dinâmicos de altíssima escala.

---

## Eixo 2 — Grafos e Análise de Redes em Gestão de Projetos e PMO

### 5. Understanding Project Interdependencies: The Role of Visual Representation, Culture and Process
- **Autores:** Catherine P. Killen, Cai Kjaer (2012)
- **Veículo:** *International Journal of Project Management (IJPM)* — Elsevier
- **DOI:** [10.1016/j.ijproman.2012.01.018](https://doi.org/10.1016/j.ijproman.2012.01.018)
- **Chave BibTeX:** `killen2012understanding`

- **Resumo:** Analisa como organizações que gerenciam múltiplos projetos simultâneos (ambientes de portfólio e PMO) podem compreender e governar interdependências entre projetos por meio de representações visuais em grafos, processos e cultura organizacional.
- **Metodologia:** Estudo de casos múltiplos exploratório conduzido em duas frentes paralelas: (1) aplicação de mapeamento visual em rede (**Visual Project Mapping — VPM**, no qual projetos são nós e interdependências técnicas, estratégicas ou de recursos são arestas direcionadas) e (2) avaliação de um modelo conceitual sobre o papel da cultura e dos processos de governança.
- **O que foi feito:** Investigaram empiricamente portfólios complexos em **duas grandes organizações** (uma do setor de telecomunicações e outra do setor de defesa), gerando grafos visuais de interdependências e acompanhando como gestores de portfólio e PMO os utilizavam nas decisões.
- **Conclusão:** A visualização em grafos aumenta significativamente a transparência das interdependências, facilita a comunicação entre projetos e permite identificar rapidamente gargalos e agrupamentos críticos. Contudo, a ferramenta visual isolada não basta: o benefício só se sustenta quando combinado com **processos recorrentes de atualização** e uma **cultura organizacional** aberta ao compartilhamento entre áreas.
- **Limitações:**
  - Estudo exploratório restrito a duas organizações de setores específicos, sem generalização estatística ampla.
  - O mapeamento das arestas depende de percepções qualitativas e julgamento de especialistas, podendo omitir dependências informais ou introduzir vieses.
  - Grafos estáticos perdem validade rapidamente em portfólios dinâmicos caso não haja rotina contínua de atualização pelo PMO.

---

### 6. How Robust Is Your Project? From Local Failures to Global Catastrophes: A Complex Networks Approach to Project Systemic Risk
- **Autores:** Christos Ellinas, Neil Allan, Christopher Durugbo, Anders Johansson (2015)
- **Veículo:** *PLOS ONE*
- **DOI:** [10.1371/journal.pone.0142469](https://doi.org/10.1371/journal.pone.0142469)
- **Chave BibTeX:** `ellinas2015robust`

- **Resumo:** Aplica teoria de redes complexas e modelos de propagação de falhas em cascata para avaliar o risco sistêmico de projetos de engenharia, mostrando como falhas locais pequenas podem escalar para catástrofes globais no cronograma.
- **Metodologia:** Modelagem do plano do projeto como grafo direcionado **Activity-on-Node (AON)** extraído de dados empíricos de cronograma (gráficos de Gantt), com tarefas como vértices e precedências como arestas direcionadas, acoplado a um **modelo de cascata baseado em limiares** (análogo a contágio) executado via simulações numéricas.
- **O que foi feito:** Simularam falhas iniciais em tarefas individuais de dados reais de projetos de engenharia/construção (incluindo um empreendimento comercial de grande porte), medindo o tamanho das cascatas geradas e comparando a criticidade real de cada tarefa contra métricas tradicionais (duração, custo e centralidades locais isoladas).
- **Conclusão:** A distribuição do impacto de falhas tem cauda pesada (*heavy-tailed*): a maioria das tarefas causa disrupções nulas ou locais, mas um pequeno subconjunto desencadeia falhas sistêmicas massivas, em comportamento similar à **criticalidade auto-organizada**. Métricas tradicionais de tarefas (custo, duração ou centralidade simples isolada) falham em prever quais nós geram grandes cascatas, revelando o papel decisivo da topologia global do grafo.
- **Limitações:**
  - O grafo AON extraído do Gantt retrata a linha de base estática e não incorpora replanejamentos dinâmicos nem ações corretivas tomadas em tempo real por gerentes de projeto.
  - Regras matemáticas de limiar simplificam o comportamento humano, a negociação com fornecedores e a comunicação da equipe.
  - Alta dependência da qualidade e granularidade do cronograma original; a transposição direta para projetos ágeis de software exige recalibração da rede.

---

### 7. Modeling and Analyzing Project Interdependencies in Project Portfolios Using an Integrated Social Network Analysis–Fuzzy TOPSIS MICMAC Approach
- **Autores:** Helal Al Zaabi, Hamdi Bashir (2020)
- **Veículo:** *International Journal of System Assurance Engineering and Management* — Springer
- **DOI:** [10.1007/s13198-020-00962-3](https://doi.org/10.1007/s13198-020-00962-3)
- **Chave BibTeX:** `alzaabi2020modeling`

- **Resumo:** Propõe um arcabouço híbrido combinando grafos/SNA com tomada de decisão multicritério para modelar, classificar e priorizar projetos interdependentes em gestão de portfólio (PPM/PMO).
- **Metodologia:** Integra três técnicas: (1) **Análise de Redes Sociais (SNA)** para representar o portfólio como grafo direcionado e calcular centralidades (como grau de entrada e grau de saída); (2) **Fuzzy TOPSIS** para lidar com incerteza na ponderação dos critérios e forças de dependência atribuídas por especialistas; e (3) **MICMAC** para classificar projetos segundo poder de influência (*driving power*) e nível de dependência (*dependence power*).
- **O que foi feito:** O método foi aplicado a um portfólio industrial real para mapear ligações ocultas entre iniciativas, classificar cada projeto em quadrantes (independente, de ligação, dependente e autônomo) e identificar nós críticos que atuam como gargalos ou habilitadores estratégicos do portfólio.
- **Conclusão:** A integração SNA + Fuzzy TOPSIS + MICMAC supera matrizes isoladas tradicionais (como DSM pura), oferecendo ao PMO uma visão holística e quantitativa de quais projetos dirigem o portfólio e quais são vulneráveis a atrasos em cadeia, apoiando alocação de recursos e alinhamento estratégico.
- **Limitações:**
  - Dependência de julgamentos de especialistas para preencher comparações e pesos fuzzy, mantendo margem de subjetividade humana.
  - Modelo estático (fotografia de um instante), exigindo remodelagem periódica quando escopos e prioridades do portfólio mudam.
  - Esforço cognitivo e complexidade de preenchimento crescem rapidamente conforme o portfólio escala para dezenas ou centenas de projetos.
  - Validado em um caso real específico, demandando aplicação em outros setores para confirmar generalização.

---

### 8. Applying Social Network Analysis to Identify Project Critical Success Factors
- **Autores:** Marco Nunes, António Abreu (2020)
- **Veículo:** *Sustainability* (MDPI), v. 12, n. 4, 1503
- **DOI:** [10.3390/su12041503](https://doi.org/10.3390/su12041503)
- **Chave BibTeX:** `nunes2020applying`

- **Resumo:** Propõe um modelo heurístico que aplica Análise de Redes Sociais (SNA) à gestão de projetos e governança de PMO para quantificar interações humanas informais e identificar fatores críticos de sucesso (CSFs) e riscos colaborativos.
- **Metodologia:** Integra práticas de gestão de projetos e gestão de riscos a métricas de grafos de comunicação e colaboração (**grau**, **centralidade de intermediação / *betweenness*** e **centralidade de proximidade / *closeness***), analisando dimensões colaborativas ao longo do ciclo de vida do projeto (comunicação, dependência de informação, colaboração interna/cruzada e controle organizacional), apoiado em entrevistas com gerentes de projeto e estudos exploratórios.
- **O que foi feito:** Mapearam redes formais e informais de comunicação e troca de informação em fases do ciclo de vida de projetos, transformando aspectos normalmente subjetivos (silos, sobrecarga colaborativa, confiança e gargalos de comunicação) em indicadores estruturais quantificáveis para apoio à decisão em PMOs.
- **Conclusão:** O sucesso ou fracasso de projetos está fortemente ligado à saúde da rede informal de colaboração: silos isolados, sobrecarga em poucos intermediadores (*brokers* de alta intermediação) e fluxos desequilibrados degradam desempenho. Monitorar a rede permite ao PMO antecipar riscos comportamentais antes que se convertam em estouros de prazo ou custo.
- **Limitações:**
  - Coleta de dados fortemente baseada em questionários, entrevistas e autorrelatos de comunicação/confiança, sujeitos a viés de resposta e omissão de conflitos internos.
  - As redes mudam rapidamente entre fases do projeto (iniciação, execução, encerramento), exigindo reavaliações frequentes.
  - Custo operacional, necessidade de ferramentas/competência analítica em grafos e sensibilidade política para expor estruturas informais de poder dentro de um PMO.
  - Limiares observados em setores específicos (como inovação aberta ou contratos governamentais) não se traduzem automaticamente para todas as culturas corporativas.

---

## Como aproveitar esses artigos na Etapa 2 e no Artigo SBC

- **Escolha dos 2 algoritmos da Sprint 4:** **PageRank** (ou Centralidade de Intermediação) + **Detecção de Comunidades** (ex.: Propagação de Rótulos ou modularidade/Louvain) ficam diretamente fundamentados por **Thung et al. (2013)**, **Joblin et al. (2017)**, **Moradi-Jamei et al. (2021)** e **Nunes & Abreu (2020)**.
- **Volume vs. importância estrutural (exigência da §3.6 do enunciado):** **Lima et al. (2014)**, **Joblin et al. (2017)** e **Ellinas et al. (2015)** demonstram por que contagem bruta de atividade não equivale à criticidade estrutural na rede.
- **Ponte com Gestão de Projetos / PMO:** **Killen & Kjaer (2012)**, **Al Zaabi & Bashir (2020)** e **Nunes & Abreu (2020)** fundamentam como grafos de colaboração e visualizações no Gephi servem de diagnóstico prático para PMOs e líderes técnicos (gargalos de revisão, silos e dependência de poucos mantenedores).
