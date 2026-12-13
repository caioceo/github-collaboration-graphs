package br.pucminas.grafos.cli;

import br.pucminas.grafos.codeanalysis.BlobReader;
import br.pucminas.grafos.codeanalysis.CommitInfo;
import br.pucminas.grafos.codeanalysis.Csv;
import br.pucminas.grafos.codeanalysis.DependencyTimeline;
import br.pucminas.grafos.codeanalysis.DependencyTimeline.EdgeEvent;
import br.pucminas.grafos.codeanalysis.DependencyTimeline.FileEvent;
import br.pucminas.grafos.codeanalysis.DependencyTimeline.Problem;
import br.pucminas.grafos.codeanalysis.TimelineVerifier;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Gera a linha do tempo das dependências entre arquivos de um repositório e grava em CSV:
 *
 * <ul>
 *   <li>{@code code-commits.csv}: commits da linha principal que mudaram o grafo, numerados em ordem
 *       ({@code commit_index}), com os dados de integração;
 *   <li>{@code code-files.csv}: arquivos do grafo que surgem, mudam de caminho ou somem;
 *   <li>{@code code-edges.csv}: dependências (arestas) que surgem ou somem.
 * </ul>
 *
 * <p>Cada linha traz o commit da linha principal em que o evento entrou ({@code integration_*}),
 * o número do PR quando o título termina em {@code (#123)} e quem integrou, quando o git sabe.
 * Em PRs integrados pelo botão do GitHub, o integrador fica vazio e deve ser completado pela API
 * a partir do número do PR. Nos eventos de aresta, {@code origin_*} indica o commit que escreveu
 * (ou removeu) o import, mesmo que tenha sido em uma branch.
 *
 * <p>Com {@code --verify N}, em N commits da linha principal o estado é conferido contra um cálculo
 * feito do zero com os arquivos daquele commit.
 *
 * <p>Uso: {@code --repo caminho/do/clone --output data/processed [--rev HEAD] [--verify 0]}
 */
public final class CodeTimelineMain {

    private static final Pattern PR_IN_TITLE = Pattern.compile("\\(#(\\d+)\\)\\s*$");
    private static final Pattern PR_IN_MERGE = Pattern.compile("^Merge pull request #(\\d+)\\b");

    private CodeTimelineMain() {
    }

    public static void main(String[] args) {
        try {
            if (args.length == 0 || List.of(args).contains("--help")) {
                help();
                return;
            }
            Map<String, String> options = parse(args);
            Path repository = Path.of(required(options, "repo"));
            Path output = Path.of(required(options, "output"));
            String revision = options.getOrDefault("rev", "HEAD");
            int verify = Integer.parseInt(options.getOrDefault("verify", "0"));
            boolean ok = run(repository, output, revision, verify);
            System.exit(ok ? 0 : 2);
        } catch (IllegalArgumentException | IOException | UncheckedIOException e) {
            System.err.println("Linha do tempo não concluída: " + e.getMessage());
            System.exit(1);
        }
    }

    /** @return {@code true} se não houve problemas e todas as verificações bateram */
    static boolean run(Path repository, Path outputDir, String revision, int verifyCount) throws IOException {
        Files.createDirectories(outputDir);
        Set<String> checkpoints = verifyCount > 0 ? checkpoints(repository, revision, verifyCount) : Set.of();
        long start = System.nanoTime();
        int[] counts = new int[4]; // commits, eventos de arquivo, arestas criadas, arestas removidas
        int[] commitIndex = {0};
        List<TimelineVerifier.Result> verifications = new ArrayList<>();

        List<Problem> problems;
        try (BufferedWriter commits = Files.newBufferedWriter(outputDir.resolve("code-commits.csv"), StandardCharsets.UTF_8);
             BufferedWriter files = Files.newBufferedWriter(outputDir.resolve("code-files.csv"), StandardCharsets.UTF_8);
             BufferedWriter edges = Files.newBufferedWriter(outputDir.resolve("code-edges.csv"), StandardCharsets.UTF_8);
             BlobReader verifierBlobs = new BlobReader(repository)) {
            commits.write(Csv.line("commit_index", "integration_commit", "integration_time", "pr_number",
                    "integrator_name", "integrator_email"));
            commits.newLine();
            files.write(Csv.line("integration_commit", "integration_time", "pr_number", "integrator_name",
                    "integrator_email", "event", "file_id", "path", "previous_path"));
            files.newLine();
            edges.write(Csv.line("integration_commit", "integration_time", "pr_number", "integrator_name",
                    "integrator_email", "event", "source_id", "source_path", "target_id", "target_path",
                    "type_only", "origin_commit", "origin_time", "origin_author_name", "origin_author_email"));
            edges.newLine();
            TimelineVerifier verifier = new TimelineVerifier(repository, verifierBlobs);

            problems = new DependencyTimeline(repository).build(revision, (commit, fileEvents, edgeEvents, state) -> {
                counts[0]++;
                Object[] integration = integration(commit);
                try {
                    if (!fileEvents.isEmpty() || !edgeEvents.isEmpty()) {
                        commits.write(Csv.line(concat(new Object[] {commitIndex[0]++}, integration)));
                        commits.newLine();
                    }
                    for (FileEvent event : fileEvents) {
                        files.write(Csv.line(concat(integration, event.kind(), event.fileId(), event.path(),
                                event.previousPath())));
                        files.newLine();
                        counts[1]++;
                    }
                    for (EdgeEvent event : edgeEvents) {
                        edges.write(Csv.line(concat(integration, event.kind(), event.sourceId(), event.sourcePath(),
                                event.targetId(), event.targetPath(), event.typeOnly(), event.origin().commit(),
                                iso(event.origin().timestamp()), event.origin().authorName(),
                                event.origin().authorEmail())));
                        edges.newLine();
                        counts[event.kind() == DependencyTimeline.EdgeEventKind.ADDED ? 2 : 3]++;
                    }
                    if (checkpoints.contains(commit.sha())) {
                        TimelineVerifier.Result result = verifier.verify(commit.sha(), state);
                        verifications.add(result);
                        printVerification(commit, result);
                    }
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            });
        }

        System.out.printf("Commits da linha principal: %d | eventos de arquivo: %d | arestas criadas: %d | removidas: %d%n",
                counts[0], counts[1], counts[2], counts[3]);
        System.out.printf("Tempo: %.1f s%n", (System.nanoTime() - start) / 1e9);
        System.out.println("Problemas: " + problems.size());
        problems.stream().limit(10).forEach(p -> System.out.printf("  %s %s: %s%n", p.commit(), p.path(), p.message()));
        System.out.println("Saída: " + outputDir.toAbsolutePath());
        return problems.isEmpty() && verifications.stream().allMatch(TimelineVerifier.Result::matches);
    }

    /** Campos de integração: commit, data, PR, nome e e-mail de quem integrou. */
    static Object[] integration(CommitInfo commit) {
        String pr = "";
        Matcher title = PR_IN_TITLE.matcher(commit.subject());
        Matcher merge = PR_IN_MERGE.matcher(commit.subject());
        if (title.find()) {
            pr = title.group(1);
        } else if (merge.find()) {
            pr = merge.group(1);
        }
        String name;
        String email;
        if (commit.isMerge()) {
            name = commit.authorName(); // quem fez o merge
            email = commit.authorEmail();
        } else if (commit.committerName().equals("GitHub")) {
            name = ""; // integrado pelo site: completar pela API a partir do PR
            email = "";
        } else {
            name = commit.committerName();
            email = commit.committerEmail();
        }
        return new Object[] {commit.sha(), iso(commit.committerTimestamp()), pr, name, email};
    }

    private static Object[] concat(Object[] first, Object... rest) {
        Object[] all = new Object[first.length + rest.length];
        System.arraycopy(first, 0, all, 0, first.length);
        System.arraycopy(rest, 0, all, first.length, rest.length);
        return all;
    }

    private static String iso(long seconds) {
        return Instant.ofEpochSecond(seconds).toString();
    }

    /** Commits da linha principal em intervalos iguais, incluindo o último. */
    private static Set<String> checkpoints(Path repository, String revision, int count) throws IOException {
        Process process = new ProcessBuilder("git", "-C", repository.toString(), "rev-list", "--first-parent",
                "--reverse", revision).redirectErrorStream(true).start();
        process.getOutputStream().close();
        List<String> mainLine = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8)
                .lines().filter(line -> !line.isBlank()).toList();
        Set<String> chosen = new java.util.LinkedHashSet<>();
        for (int i = 1; i <= count && !mainLine.isEmpty(); i++) {
            chosen.add(mainLine.get(Math.max(0, (int) ((long) i * mainLine.size() / count) - 1)));
        }
        return chosen;
    }

    private static void printVerification(CommitInfo commit, TimelineVerifier.Result result) {
        System.out.printf("Verificação %s (%s): %d arquivos, %d arestas -> %s%n", commit.sha().substring(0, 10),
                iso(commit.committerTimestamp()).substring(0, 10), result.expectedFiles(), result.expectedEdges(),
                result.matches() ? "igual ao cálculo do zero" : "DIFERENTE");
        if (!result.matches()) {
            printSome("arquivos faltando", result.missingFiles());
            printSome("arquivos sobrando", result.extraFiles());
            printSome("arestas faltando", result.missingEdges());
            printSome("arestas sobrando", result.extraEdges());
            printSome("só de tipo diferente", result.typeMismatch());
        }
    }

    private static void printSome(String label, List<String> items) {
        if (!items.isEmpty()) {
            System.out.printf("    %s (%d): %s%n", label, items.size(), items.subList(0, Math.min(5, items.size())));
        }
    }

    private static Map<String, String> parse(String[] args) {
        Set<String> allowed = Set.of("repo", "output", "rev", "verify");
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

    private static void help() {
        System.out.println("Linha do tempo das dependências entre arquivos (Java 21).");
        System.out.println("--repo caminho/do/clone --output data/processed [--rev HEAD] [--verify 0]");
        System.out.println("--verify N confere N commits da linha principal contra um cálculo do zero.");
        System.out.println("Código de saída: 0 tudo certo, 2 problemas ou diferenças, 1 erro.");
    }
}