package br.pucminas.grafos.cli;

import br.pucminas.grafos.codeanalysis.HistoryAnalysis;
import br.pucminas.grafos.codeanalysis.OwnershipReplayer.ReplayError;
import br.pucminas.grafos.codeanalysis.TopOwnersWriter;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Aplica os algoritmos (PageRank e Tarjan) à linha do tempo gerada pelo {@link CodeTimelineMain}.
 *
 * <p>Lê {@code code-commits.csv}, {@code code-files.csv} e {@code code-edges.csv} da pasta indicada
 * e grava na mesma pasta:
 *
 * <ul>
 *   <li>{@code pagerank-history.csv}: o ranking completo a cada commit que mudou o grafo;
 *   <li>{@code cycle-events.csv}: ciclos fechados e quebrados, com quem e quando;
 *   <li>{@code cycles-head.csv}: componentes com ciclo no último commit (Tarjan);
 *   <li>{@code pagerank-owners.csv}: donos das linhas dos 20 primeiros a cada commit (só com {@code --repo}).
 * </ul>
 *
 * <p>Uso: {@code --data data/processed [--repo caminho/do/clone] [--verify 5]}
 */
public final class CodeAnalysisMain {

    private CodeAnalysisMain() {
    }

    public static void main(String[] args) {
        try {
            if (args.length == 0 || List.of(args).contains("--help")) {
                System.out.println("PageRank e ciclos sobre a linha do tempo das dependências (Java 21).");
                System.out.println("--data data/processed [--repo caminho/do/clone] [--verify 5]");
                System.out.println("--repo grava também os donos das linhas dos 20 primeiros (pagerank-owners.csv).");
                System.out.println("--verify N confere, em N commits, a detecção de ciclos contra o Tarjan.");
                return;
            }
            Map<String, String> options = parse(args);
            Path data = Path.of(required(options, "data"));
            int verify = Integer.parseInt(options.getOrDefault("verify", "0"));

            long start = System.nanoTime();
            HistoryAnalysis.Summary summary = HistoryAnalysis.run(data, verify);
            System.out.printf("Commits analisados: %d | linhas do PageRank: %,d%n", summary.commits(), summary.pageRankRows());
            System.out.printf("Ciclos fechados: %d reais + %d só por tipo | quebrados: %d reais + %d só por tipo%n",
                    summary.closedReal(), summary.closedTypeOnly(), summary.brokenReal(), summary.brokenTypeOnly());
            System.out.printf("Componentes com ciclo no último commit: %d (%d com ciclo real)%n",
                    summary.headCycles(), summary.headRealCycles());
            if (summary.checkpoints() > 0) {
                System.out.printf("Verificação contra o Tarjan em %d commits: %s%n", summary.checkpoints(),
                        summary.verificationFailures().isEmpty() ? "tudo confere"
                                : summary.verificationFailures().size() + " diferenças");
                summary.verificationFailures().stream().limit(10).forEach(f -> System.out.println("  " + f));
            }
            System.out.printf("Tempo da análise: %.1f s%n", (System.nanoTime() - start) / 1e9);

            boolean ok = summary.verificationFailures().isEmpty();
            if (options.containsKey("repo")) {
                long ownersStart = System.nanoTime();
                List<ReplayError> errors = TopOwnersWriter.write(Path.of(options.get("repo")), data, summary.topByCommit());
                System.out.printf("Donos dos %d primeiros gravados (%.1f s). Erros de autoria: %d%n",
                        HistoryAnalysis.TOP, (System.nanoTime() - ownersStart) / 1e9, errors.size());
                ok &= errors.isEmpty();
            }
            System.out.println("Saída: " + data.toAbsolutePath());
            System.exit(ok ? 0 : 2);
        } catch (Exception e) {
            System.err.println("Análise não concluída: " + e.getMessage());
            System.exit(1);
        }
    }

    private static Map<String, String> parse(String[] args) {
        Set<String> allowed = Set.of("data", "repo", "verify");
        Map<String, String> options = new HashMap<>();
        for (int i = 0; i < args.length; i++) {
            if (!args[i].startsWith("--")) {
                throw new IllegalArgumentException("Use opções --nome valor");
            }
            String key = args[i].substring(2);
            if (!allowed.contains(key) || i + 1 == args.length || args[i + 1].startsWith("--")) {
                throw new IllegalArgumentException("Opção inválida ou sem valor: --" + key);
            }
            if (options.put(key, args[++i]) != null) {
                throw new IllegalArgumentException("Opção repetida: --" + key);
            }
        }
        return options;
    }

    private static String required(Map<String, String> options, String key) {
        String value = options.get(key);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Informe --" + key);
        }
        return value;
    }
}
