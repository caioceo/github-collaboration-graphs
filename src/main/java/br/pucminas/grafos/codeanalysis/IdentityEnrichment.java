package br.pucminas.grafos.codeanalysis;

import br.pucminas.grafos.codeanalysis.IdentityResolver.Identity;
import br.pucminas.grafos.codeanalysis.IdentityResolver.PullInfo;
import br.pucminas.grafos.codeanalysis.IdentityResolver.Role;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Consumer;

/**
 * Acrescenta logins do GitHub aos CSV da análise de código.
 *
 * <ol>
 *   <li>junta os e-mails que aparecem em {@code code-edges.csv}, {@code code-commits.csv},
 *       {@code cycle-events.csv} e {@code pagerank-owners.csv};
 *   <li>resolve cada um com o {@link IdentityResolver}, usando um commit daquele e-mail;
 *   <li>consulta os PRs citados em {@code code-commits.csv} (quem abriu e quem integrou);
 *   <li>grava {@code identities.csv} e {@code pr-integrators.csv};
 *   <li>só então acrescenta as colunas de login aos CSV. Se a API falhar no meio, nada é alterado;
 *       executar de novo reaproveita o cache e continua.
 * </ol>
 *
 * <p>Colunas acrescentadas: {@code integrator_login} e {@code pr_author_login} em
 * {@code code-commits.csv}; {@code origin_login} em {@code code-edges.csv};
 * {@code responsible_login} e {@code participants_logins} em {@code cycle-events.csv};
 * {@code owner_login} em {@code pagerank-owners.csv}. Login vazio significa pessoa sem conta
 * encontrada; em {@code participants_logins}, essas pessoas aparecem pelo e-mail.
 */
public final class IdentityEnrichment {

    /** Um commit em que o e-mail aparece, e em que papel. */
    public record CommitRef(String sha, Role role, Set<String> names) {
    }

    /** Resumo da execução. */
    public record Summary(int emails, Map<IdentityResolver.Source, Integer> bySource, int pulls,
                          int pullsWithMerger, Map<String, Long> enrichedRows) {
    }

    /** E-mail do GitHub como committer em merges pelo site: não é uma pessoa. */
    private static final String GITHUB_WEB_FLOW = "noreply@github.com";

    private IdentityEnrichment() {
    }

    /**
     * Um commit de cada e-mail no histórico (o mais recente), lido com {@code git log}. Um commit em
     * que o e-mail é autor tem preferência sobre um em que ele é só committer.
     */
    public static Map<String, CommitRef> sampleCommits(Path repository) throws IOException, InterruptedException {
        Process process = new ProcessBuilder("git", "-C", repository.toString(), "log",
                "--format=%H%x1f%an%x1f%ae%x1f%cn%x1f%ce", "HEAD").start();
        process.getOutputStream().close();
        GitHistoryReader.StreamDrainer errors = GitHistoryReader.StreamDrainer.start(process.getErrorStream());
        Map<String, CommitRef> commits = new TreeMap<>();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                String[] f = line.split("\u001f", -1);
                if (f.length < 5) {
                    continue;
                }
                register(commits, f[2], f[1], f[0], Role.AUTHOR);
                register(commits, f[4], f[3], f[0], Role.COMMITTER);
            }
        }
        if (process.waitFor() != 0) {
            throw new IOException("git log falhou: " + errors.await().strip());
        }
        return commits;
    }

    private static void register(Map<String, CommitRef> commits, String email, String name, String sha, Role role) {
        if (email.isBlank() || email.equalsIgnoreCase(GITHUB_WEB_FLOW)) {
            return;
        }
        CommitRef current = commits.get(email);
        if (current == null || (current.role() == Role.COMMITTER && role == Role.AUTHOR)) {
            Set<String> names = current == null ? new LinkedHashSet<>() : current.names();
            commits.put(email, new CommitRef(sha, role, names));
        }
        commits.get(email).names().add(name);
    }

    /**
     * Executa tudo.
     *
     * @param dir      pasta com os CSV ({@code data/processed})
     * @param resolver resolvedor ligado à API
     * @param commits  commit de referência de cada e-mail ({@link #sampleCommits})
     * @param progress recebe mensagens de andamento
     */
    public static Summary run(Path dir, IdentityResolver resolver, Map<String, CommitRef> commits,
                              Consumer<String> progress) throws IOException, InterruptedException {
        // 1. e-mails usados nos CSV
        Set<String> emails = new LinkedHashSet<>();
        Map<String, Set<String>> namesFromCsv = new TreeMap<>();
        readColumn(dir.resolve("code-edges.csv"), "origin_author_email", "origin_author_name", emails, namesFromCsv);
        readColumn(dir.resolve("code-commits.csv"), "integrator_email", "integrator_name", emails, namesFromCsv);
        readColumn(dir.resolve("cycle-events.csv"), "responsible_email", "responsible_name", emails, namesFromCsv);
        readColumn(dir.resolve("cycle-events.csv"), "participants", null, emails, namesFromCsv);
        if (Files.exists(dir.resolve("pagerank-owners.csv"))) {
            readColumn(dir.resolve("pagerank-owners.csv"), "owner_email", null, emails, namesFromCsv);
        }
        emails.remove(GITHUB_WEB_FLOW);

        // 2. identidades
        Map<String, Identity> identities = new TreeMap<>();
        Map<IdentityResolver.Source, Integer> bySource = new EnumMap<>(IdentityResolver.Source.class);
        int done = 0;
        for (String email : new java.util.TreeSet<>(emails)) {
            CommitRef ref = commits.get(email);
            Set<String> names = new LinkedHashSet<>(namesFromCsv.getOrDefault(email, Set.of()));
            if (ref != null) {
                names.addAll(ref.names());
            }
            Identity identity = resolver.resolve(email, String.join(";", names),
                    ref == null ? null : ref.sha(), ref == null ? Role.AUTHOR : ref.role());
            identities.put(email, identity);
            bySource.merge(identity.source(), 1, Integer::sum);
            if (++done % 100 == 0) {
                progress.accept("Identidades: " + done + " de " + emails.size());
            }
        }

        // 3. PRs
        Map<Integer, PullInfo> pulls = new TreeMap<>();
        for (Map<String, String> row : readRows(dir.resolve("code-commits.csv"))) {
            String number = row.getOrDefault("pr_number", "");
            if (!number.isBlank()) {
                pulls.putIfAbsent(Integer.parseInt(number), null);
            }
        }
        done = 0;
        int withMerger = 0;
        for (Integer number : new ArrayList<>(pulls.keySet())) {
            PullInfo info = resolver.pull(number);
            pulls.put(number, info);
            if (info.mergedBy() != null) {
                withMerger++;
            }
            if (++done % 100 == 0) {
                progress.accept("PRs: " + done + " de " + pulls.size());
            }
        }

        // 4. tabelas novas
        try (BufferedWriter out = Files.newBufferedWriter(dir.resolve("identities.csv"), StandardCharsets.UTF_8)) {
            out.write(Csv.line("email", "names", "login", "source", "sample_commit"));
            out.newLine();
            for (Identity identity : identities.values()) {
                out.write(Csv.line(identity.email(), identity.names(), identity.login(), identity.source(), identity.commit()));
                out.newLine();
            }
        }
        try (BufferedWriter out = Files.newBufferedWriter(dir.resolve("pr-integrators.csv"), StandardCharsets.UTF_8)) {
            out.write(Csv.line("pr_number", "merged_by_login", "author_login", "merged_at"));
            out.newLine();
            for (PullInfo info : pulls.values()) {
                out.write(Csv.line(info.number(), info.mergedBy(), info.author(), info.mergedAt()));
                out.newLine();
            }
        }

        // 5. colunas de login
        Map<String, Long> enriched = new TreeMap<>();
        enriched.put("code-commits.csv", CsvEnricher.enrich(dir.resolve("code-commits.csv"),
                List.of("integrator_login", "pr_author_login"), row -> {
                    PullInfo pull = pullOf(row, pulls);
                    String integrator = row.getOrDefault("integrator_email", "");
                    String integratorLogin = !integrator.isBlank() ? loginOf(integrator, identities)
                            : pull == null ? "" : orEmpty(pull.mergedBy());
                    return List.of(integratorLogin, pull == null ? "" : orEmpty(pull.author()));
                }));
        enriched.put("code-edges.csv", CsvEnricher.enrich(dir.resolve("code-edges.csv"), List.of("origin_login"),
                row -> List.of(loginOf(row.get("origin_author_email"), identities))));
        enriched.put("cycle-events.csv", CsvEnricher.enrich(dir.resolve("cycle-events.csv"),
                List.of("responsible_login", "participants_logins"), row -> {
                    List<String> participants = new ArrayList<>();
                    for (String email : row.getOrDefault("participants", "").split(";")) {
                        if (!email.isBlank()) {
                            String login = loginOf(email, identities);
                            participants.add(login.isEmpty() ? email : login);
                        }
                    }
                    return List.of(loginOf(row.get("responsible_email"), identities),
                            String.join(";", new LinkedHashSet<>(participants)));
                }));
        if (Files.exists(dir.resolve("pagerank-owners.csv"))) {
            enriched.put("pagerank-owners.csv", CsvEnricher.enrich(dir.resolve("pagerank-owners.csv"),
                    List.of("owner_login"), row -> List.of(loginOf(row.get("owner_email"), identities))));
        }
        return new Summary(identities.size(), bySource, pulls.size(), withMerger, enriched);
    }

    private static PullInfo pullOf(Map<String, String> row, Map<Integer, PullInfo> pulls) {
        String number = row.getOrDefault("pr_number", "");
        return number.isBlank() ? null : pulls.get(Integer.parseInt(number));
    }

    private static String loginOf(String email, Map<String, Identity> identities) {
        if (email == null || email.isBlank()) {
            return "";
        }
        Identity identity = identities.get(email);
        return identity == null || identity.login() == null ? "" : identity.login();
    }

    private static String orEmpty(String value) {
        return value == null ? "" : value;
    }

    /** Lê uma coluna (valores separados por {@code ;} viram vários) e, opcionalmente, o nome associado. */
    private static void readColumn(Path file, String column, String nameColumn, Set<String> emails,
                                   Map<String, Set<String>> names) throws IOException {
        for (Map<String, String> row : readRows(file)) {
            for (String email : row.getOrDefault(column, "").split(";")) {
                if (email.isBlank()) {
                    continue;
                }
                emails.add(email);
                if (nameColumn != null && !row.getOrDefault(nameColumn, "").isBlank()) {
                    names.computeIfAbsent(email, k -> new LinkedHashSet<>()).add(row.get(nameColumn));
                }
            }
        }
    }

    private static List<Map<String, String>> readRows(Path file) throws IOException {
        List<Map<String, String>> rows = new ArrayList<>();
        try (BufferedReader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            String headerLine = reader.readLine();
            if (headerLine == null) {
                return rows;
            }
            List<String> header = Csv.parse(headerLine);
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isEmpty()) {
                    continue;
                }
                List<String> fields = Csv.parse(line);
                Map<String, String> row = new java.util.HashMap<>();
                for (int i = 0; i < header.size(); i++) {
                    row.put(header.get(i), i < fields.size() ? fields.get(i) : "");
                }
                rows.add(row);
            }
        }
        return rows;
    }
}
