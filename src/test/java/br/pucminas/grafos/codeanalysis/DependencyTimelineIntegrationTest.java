package br.pucminas.grafos.codeanalysis;

import br.pucminas.grafos.codeanalysis.DependencyTimeline.EdgeEvent;
import br.pucminas.grafos.codeanalysis.DependencyTimeline.FileEvent;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Cria um repositório git de verdade e confere os eventos da linha do tempo e, em todos os commits
 * da linha principal, o estado contra o cálculo feito do zero.
 *
 * <p>Precisa do {@code git} instalado; sem ele, o teste é ignorado.
 */
public class DependencyTimelineIntegrationTest {

    private static final String MAIN = "packages/app/src/main.ts";
    private static final String VIEW = "packages/app/src/view.ts";
    private static final String INDEX = "packages/core/src/index.ts";
    private static final String UTIL = "packages/core/src/util.ts";
    private static final String HELPERS = "packages/core/src/helpers.ts";

    @TempDir
    Path repo;

    private long clock = 1_700_000_000L;

    /** Eventos de cada commit da linha principal, pelo título do commit. */
    private final Map<String, List<String>> fileEvents = new LinkedHashMap<>();
    private final Map<String, List<String>> edgeEvents = new LinkedHashMap<>();
    private final Map<String, CommitInfo> commitsBySubject = new LinkedHashMap<>();

    @Test
    @DisplayName("Eventos, origens e estado da linha do tempo em um histórico com branch e merge")
    public void testTimeline() throws Exception {
        Assumptions.assumeTrue(gitAvailable(), "git não está instalado");
        buildHistory();

        List<String> verificationFailures = new ArrayList<>();
        List<DependencyTimeline.Problem> problems;
        try (BlobReader blobs = new BlobReader(repo)) {
            TimelineVerifier verifier = new TimelineVerifier(repo, blobs);
            problems = new DependencyTimeline(repo).build("HEAD", (commit, files, edges, state) -> {
                commitsBySubject.put(commit.subject(), commit);
                fileEvents.put(commit.subject(), files.stream().map(this::describe).toList());
                edgeEvents.put(commit.subject(), edges.stream().map(this::describe).toList());
                try {
                    TimelineVerifier.Result result = verifier.verify(commit.sha(), state);
                    if (!result.matches()) {
                        verificationFailures.add(commit.subject() + ": " + result);
                    }
                } catch (IOException e) {
                    verificationFailures.add(commit.subject() + ": " + e.getMessage());
                }
            });
        }
        assertEquals(List.of(), problems);
        assertEquals(List.of(), verificationFailures);

        // só os commits da linha principal aparecem (o commit do bob na branch, não)
        assertEquals(List.of("base", "renomeia util", "Merge branch 'feature'", "import type",
                "apaga view", "muda exports"), List.copyOf(commitsBySubject.keySet()));

        assertSameEvents(List.of("CREATED " + MAIN, "CREATED " + INDEX, "CREATED " + UTIL), fileEvents.get("base"));
        assertSameEvents(List.of("ADDED " + INDEX + " -> " + UTIL + " por alice",
                "ADDED " + MAIN + " -> " + INDEX + " por alice"), edgeEvents.get("base"));

        // renomear mantém o número do arquivo: a aresta continua a mesma, sem eventos
        assertEquals(List.of("RENAMED " + UTIL + " -> " + HELPERS), fileEvents.get("renomeia util"));
        assertEquals(List.of(), edgeEvents.get("renomeia util"));

        // o merge integra o ciclo criado pelo bob na branch: a origem continua sendo o bob
        String merge = "Merge branch 'feature'";
        assertEquals(List.of("CREATED " + VIEW), fileEvents.get(merge));
        assertSameEvents(List.of("ADDED " + MAIN + " -> " + VIEW + " por bob",
                "ADDED " + VIEW + " -> " + MAIN + " por bob"), edgeEvents.get(merge));
        assertEquals("erin", commitsBySubject.get(merge).authorName());

        // trocar para "import type" remove a aresta de execução e cria a de tipo
        assertSameEvents(List.of("ADDED " + VIEW + " -> " + MAIN + " (tipo) por dave",
                "REMOVED " + VIEW + " -> " + MAIN + " por dave"), edgeEvents.get("import type"));

        // apagar o arquivo remove o arquivo e as arestas que passam por ele
        assertEquals(List.of("DELETED " + VIEW), fileEvents.get("apaga view"));
        assertSameEvents(List.of("REMOVED " + MAIN + " -> " + VIEW + " por frank",
                "REMOVED " + VIEW + " -> " + MAIN + " (tipo) por frank"), edgeEvents.get("apaga view"));

        // mudar o package.json muda o destino do import sem mudar o arquivo que importa
        assertSameEvents(List.of("ADDED " + MAIN + " -> " + HELPERS + " por gil",
                "REMOVED " + MAIN + " -> " + INDEX + " por gil"), edgeEvents.get("muda exports"));
    }

    private String describe(FileEvent event) {
        return event.kind() + (event.previousPath() != null ? " " + event.previousPath() + " ->" : "") + " " + event.path();
    }

    private String describe(EdgeEvent event) {
        return event.kind() + " " + event.sourcePath() + " -> " + event.targetPath()
                + (event.typeOnly() ? " (tipo)" : "") + " por " + event.origin().authorName();
    }

    /** Compara os eventos de um commit sem considerar a ordem. */
    private static void assertSameEvents(List<String> expected, List<String> actual) {
        assertEquals(expected.stream().sorted().toList(), actual.stream().sorted().toList());
    }

    private void buildHistory() throws Exception {
        git("init", "-q", "-b", "main");
        write("package.json", "{ \"name\": \"raiz\", \"workspaces\": [\"packages/*\"] }");
        write("packages/core/package.json", "{ \"name\": \"@x/core\", \"exports\": { \".\": \"./src/index.ts\" } }");
        write(INDEX, "export * from \"./util\"");
        write(UTIL, "export const u = 1");
        write(MAIN, "import { u } from \"@x/core\"", "import { v } from \"./view\"", "export const m = u + v");
        commit("alice", "base");

        git("checkout", "-q", "-b", "feature");
        write(VIEW, "import { m } from \"./main\"", "export const v = 1", "export const w = m");
        commit("bob", "cria view com ciclo");

        git("checkout", "-q", "main");
        git("mv", UTIL, HELPERS);
        write(INDEX, "export * from \"./helpers\"");
        commit("carol", "renomeia util");

        ProcessResult merge = run(authorEnv("erin"), "merge", "--no-ff", "--no-edit", "-q", "feature");
        assertEquals(0, merge.exit(), merge.output());

        write(VIEW, "import type { m } from \"./main\"", "export const v = 1");
        commit("dave", "import type");

        git("rm", "-q", VIEW);
        commit("frank", "apaga view");

        write("packages/core/package.json", "{ \"name\": \"@x/core\", \"exports\": { \".\": \"./src/helpers.ts\" } }");
        commit("gil", "muda exports");
    }

    // ------------------------------------------------------------------ git

    private void write(String path, String... lines) throws IOException {
        Path file = repo.resolve(path);
        Files.createDirectories(file.getParent() == null ? repo : file.getParent());
        Files.writeString(file, String.join("\n", lines) + "\n", StandardCharsets.UTF_8);
    }

    private void commit(String author, String message) throws Exception {
        git("add", "-A");
        ProcessResult result = run(authorEnv(author), "commit", "-q", "-m", message);
        assertEquals(0, result.exit(), result.output());
    }

    private String[] authorEnv(String author) {
        clock += 60;
        String email = author + "@exemplo.com";
        String date = clock + " +0000";
        return new String[] {
            "GIT_AUTHOR_NAME=" + author, "GIT_AUTHOR_EMAIL=" + email, "GIT_AUTHOR_DATE=" + date,
            "GIT_COMMITTER_NAME=" + author, "GIT_COMMITTER_EMAIL=" + email, "GIT_COMMITTER_DATE=" + date
        };
    }

    private void git(String... args) throws Exception {
        ProcessResult result = run(new String[0], args);
        assertEquals(0, result.exit(), "git " + String.join(" ", args) + ": " + result.output());
    }

    private record ProcessResult(int exit, String output) {
    }

    private ProcessResult run(String[] env, String... args) throws Exception {
        List<String> command = new ArrayList<>(List.of("git",
                "-c", "core.autocrlf=false", "-c", "commit.gpgsign=false",
                "-c", "user.name=teste", "-c", "user.email=teste@exemplo.com",
                "-c", "init.defaultBranch=main"));
        command.addAll(List.of(args));
        ProcessBuilder builder = new ProcessBuilder(command).directory(repo.toFile()).redirectErrorStream(true);
        builder.environment().put("GIT_CONFIG_NOSYSTEM", "1");
        builder.environment().put("GIT_CONFIG_GLOBAL", repo.resolve(".sem-config-global").toString());
        for (String entry : env) {
            int equals = entry.indexOf('=');
            builder.environment().put(entry.substring(0, equals), entry.substring(equals + 1));
        }
        Process process = builder.start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        return new ProcessResult(process.waitFor(), output);
    }

    private static boolean gitAvailable() {
        try {
            Process process = new ProcessBuilder("git", "--version").redirectErrorStream(true).start();
            process.getInputStream().readAllBytes();
            return process.waitFor() == 0;
        } catch (IOException e) {
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
