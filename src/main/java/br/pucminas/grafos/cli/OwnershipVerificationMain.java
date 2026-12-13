package br.pucminas.grafos.cli;

import br.pucminas.grafos.codeanalysis.CommitInfo;
import br.pucminas.grafos.codeanalysis.GitHistoryReader;
import br.pucminas.grafos.codeanalysis.OwnershipReplayer;
import br.pucminas.grafos.codeanalysis.OwnershipReplayer.ReplayError;
import br.pucminas.grafos.codeanalysis.OwnershipVerifier;
import br.pucminas.grafos.codeanalysis.OwnershipVerifier.Result;
import br.pucminas.grafos.codeanalysis.PathFilter;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * Confere a reprodução da autoria contra o {@code git blame} de um repositório real.
 *
 * <p>Reproduz o histórico inteiro com a regra do próprio {@code git blame} (todo commit transfere a
 * posse, dono = e-mail do autor). Em alguns commits da linha principal, escolhidos em intervalos
 * iguais (sempre incluindo o último), sorteia arquivos que contam para a autoria e compara linha a
 * linha com o {@code git blame} naquele commit.
 *
 * <p>Uso:
 * <pre>
 * --repo caminho/do/clone [--rev HEAD] [--sample 200] [--snapshots 5] [--seed 42]
 * </pre>
 */
public final class OwnershipVerificationMain {

    private OwnershipVerificationMain() {
    }

    public static void main(String[] args) {
        try {
            if (args.length == 0 || List.of(args).contains("--help")) {
                help();
                return;
            }
            Map<String, String> options = parse(args);
            Path repository = Path.of(required(options, "repo"));
            String revision = options.getOrDefault("rev", "HEAD");
            int sample = positive(options.getOrDefault("sample", "200"), "sample");
            int snapshots = positive(options.getOrDefault("snapshots", "5"), "snapshots");
            long seed = Long.parseLong(options.getOrDefault("seed", "42"));
            System.exit(run(repository, revision, sample, snapshots, seed) ? 0 : 2);
        } catch (IllegalArgumentException | IOException | UncheckedIOException e) {
            System.err.println("Verificação não concluída: " + e.getMessage());
            System.exit(1);
        }
    }

    /** @return {@code true} se não houve erro de reprodução e todos os arquivos bateram */
    static boolean run(Path repository, String revision, int sample, int snapshots, long seed) throws IOException {
        GitHistoryReader reader = new GitHistoryReader(repository, List.of("*.ts", "*.tsx"));
        long start = System.nanoTime();
        List<CommitInfo> commits = reader.readCommits(revision);
        System.out.printf("Commits: %d%n", commits.size());

        Set<String> checkpoints = chooseCheckpoints(commits, snapshots);
        OwnershipVerifier verifier = new OwnershipVerifier(repository);
        Random random = new Random(seed);
        List<Result> results = new ArrayList<>();

        OwnershipReplayer replayer = new OwnershipReplayer(commit -> true, CommitInfo::authorEmail);
        List<ReplayError> errors = replayer.replay(reader, commits, (commit, state) -> {
            if (!checkpoints.contains(commit.sha())) {
                return;
            }
            List<String> candidates = new ArrayList<>();
            for (String path : state.paths()) {
                if (PathFilter.countsForAuthorship(path)) {
                    candidates.add(path);
                }
            }
            Collections.sort(candidates);
            Collections.shuffle(candidates, random);
            List<String> chosen = candidates.subList(0, Math.min(sample, candidates.size()));
            try {
                Result result = verifier.verify(commit.sha(), state, chosen);
                results.add(result);
                print(commit, result);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });

        System.out.printf("Tempo total: %.1f s%n", (System.nanoTime() - start) / 1e9);
        System.out.printf("Erros de reprodução: %d%n", errors.size());
        errors.stream().limit(10).forEach(error ->
                System.out.printf("  %s %s: %s%n", error.sha(), error.path(), error.message()));

        boolean allMatch = errors.isEmpty() && results.stream().allMatch(Result::allMatch);
        System.out.println(allMatch ? "RESULTADO: tudo confere com o git blame."
                : "RESULTADO: há diferenças (veja acima).");
        return allMatch;
    }

    /** Commits da linha principal (primeiro pai) em intervalos iguais, incluindo o último. */
    static Set<String> chooseCheckpoints(List<CommitInfo> commits, int count) {
        Map<String, CommitInfo> bySha = new HashMap<>();
        for (CommitInfo commit : commits) {
            bySha.put(commit.sha(), commit);
        }
        List<String> mainLine = new ArrayList<>();
        CommitInfo current = commits.isEmpty() ? null : commits.get(commits.size() - 1);
        while (current != null) {
            mainLine.add(current.sha());
            current = current.parents().isEmpty() ? null : bySha.get(current.parents().get(0));
        }
        Collections.reverse(mainLine);
        Set<String> chosen = new LinkedHashSet<>();
        for (int i = 1; i <= count && !mainLine.isEmpty(); i++) {
            int index = (int) ((long) i * mainLine.size() / count) - 1;
            chosen.add(mainLine.get(Math.max(0, index)));
        }
        return chosen;
    }

    private static void print(CommitInfo commit, Result result) {
        System.out.printf("Commit %s (%tF): %d arquivos, %d linhas, %.3f%% iguais, %d arquivos perfeitos, "
                        + "%d com tamanho diferente%n",
                commit.sha().substring(0, 10), commit.timestamp() * 1000L, result.files().size(),
                result.comparedLines(),
                result.comparedLines() == 0 ? 100.0 : 100.0 * result.matchingLines() / result.comparedLines(),
                result.perfectFiles(), result.lengthMismatches());
        result.files().stream().filter(file -> !file.perfect()).limit(5).forEach(file ->
                System.out.printf("    %s: blame %d linhas, calculado %d, iguais %d%n",
                        file.path(), file.blameLines(), file.trackedLines(), file.matching()));
    }

    private static Map<String, String> parse(String[] args) {
        Set<String> allowed = Set.of("repo", "rev", "sample", "snapshots", "seed");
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

    private static int positive(String value, String name) {
        int parsed = Integer.parseInt(value);
        if (parsed <= 0) {
            throw new IllegalArgumentException("--" + name + " deve ser positivo");
        }
        return parsed;
    }

    private static void help() {
        System.out.println("Confere a autoria por linhas contra o git blame (Java 21).");
        System.out.println("--repo caminho/do/clone [--rev HEAD] [--sample 200] [--snapshots 5] [--seed 42]");
        System.out.println("Código de saída: 0 tudo confere, 2 há diferenças, 1 erro.");
    }
}
