# Documentação e Relatório Técnico (docs/)

Relatório final do projeto e arquivos de apoio.

## Requisitos do Relatório
* **Formato:** artigo técnico-científico de 7 a 15 páginas.
* **Modelo:** SBC (Sociedade Brasileira de Computação).
* **Conteúdo mínimo:**
  1. Introdução, contexto, objetivos e justificativa da escolha do repositório OpenClaude (incluindo o período analisado).
  2. Fundamentação teórica sobre redes de colaboração e os dois algoritmos escolhidos.
  3. Arquitetura da biblioteca de grafos, classes, representações e decisões técnicas.
  4. Coleta e modelagem: dados, interações, direção das arestas e pesos.
  5. Metodologia de construção dos grafos e implementação dos algoritmos.
  6. Resultados e discussão, com visualizações e comparação das redes.
  7. Limitações do trabalho.
  8. Conclusão e trabalhos futuros.
  9. Referências.
  10. Contribuições individuais de cada integrante.

## Arquivos
* `enunciado.pdf`: enunciado oficial do trabalho.
* `REVISAO_LITERATURA.md`: levantamento estruturado de 8 artigos de referência (redes de colaboração no GitHub e grafos aplicados a gestão de projetos/PMO).
* `referencias.bib`: referências BibTeX usadas no artigo SBC (10 referências).
* `sbc-template.sty`: estilo LaTeX no padrão SBC (compatível com XeLaTeX e pdfLaTeX/Overleaf).
* `figuras/`: 6 figuras analíticas (300 DPI) geradas a partir dos arquivos GEXF reais em `data/gephi/`.
* `artigo.tex`: fonte principal do artigo técnico-científico em LaTeX.
* `relatorio_final.pdf`: PDF compilado (15 páginas, dentro do limite de 7 a 15 páginas do enunciado).

## Compilação local (XeLaTeX + BibTeX)
```powershell
cd docs
xelatex artigo.tex
bibtex artigo
xelatex artigo.tex
xelatex artigo.tex
```
