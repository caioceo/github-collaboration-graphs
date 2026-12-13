package br.pucminas.grafos.codeanalysis;

import br.pucminas.grafos.codeanalysis.OwnershipReplayer.ReplayError;
import br.pucminas.grafos.codeanalysis.OwnershipVerifier.Result;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Cria um repositório git de verdade, com branches, merges, conflito, renomeação e remoção, e
 * confere a autoria reproduzida contra o {@code git blame} depois de cada commit.
 *
 * <p>Precisa do {@code git} instalado; sem ele, o teste é ignorado.
 */
public class OwnershipReplayerIntegrationTest {

    private static final List<String> TS = List.of("*.ts", "*.tsx");

    @TempDir
    Path repo;

    private long clock = 1_700_000_000L;

    @Test
    @DisplayName("Autoria reproduzida bate com o git blame em todos os commits")
    public void testMatchesGitBlameAfterEveryCommit() throws Exception {
        Assumptions.assumeTrue(gitAvailable(), "git não está instalado");
        buildHistory();

        GitHistoryReader reader = new GitHistoryReader(repo, TS);
        List<CommitInfo> commits = reader.readCommits("HEAD");
        assertTrue(commits.stream().anyMatch(CommitInfo::isMerge), "o histórico deveria ter merges");

        OwnershipVerifier verifier = new OwnershipVerifier(repo);
        List<String> failures = new ArrayList<>();
        int[] verifiedFiles = {0};
        OwnershipReplayer replayer = new OwnershipReplayer(commit -> true, CommitInfo::authorEmail);
        List<ReplayError> errors = replayer.replay(reader, commits, (commit, state) -> {
            try {
                Result result = verifier.verify(commit.sha(), state, state.paths());
                verifiedFiles[0] += result.files().size();
                result.files().stream().filter(file -> !file.perfect()).forEach(file ->
                        failures.add(commit.subject() + " -> " + file));
            } catch (IOException e) {
                failures.add(commit.subject() + " -> " + e.getMessage());
            }
        });

        assertEquals(List.of(), errors);
        assertEquals(List.of(), failures);
        assertTrue(verifiedFiles[0] > 20, "poucos arquivos verificados: " + verifiedFiles[0]);
    }

    @Test
    @DisplayName("Resultado final: dono de cada linha depois de branches, merge e renomeação")
    public void testFinalOwnership() throws Exception {
        Assumptions.assumeTrue(gitAvailable(), "git não está instalado");
        buildHistory();

        GitHistoryReader reader = new GitHistoryReader(repo, TS);
        List<CommitInfo> commits = reader.readCommits("HEAD");
        LineOwnershipTracker[] last = new LineOwnershipTracker[1];
        OwnershipReplayer replayer = new OwnershipReplayer(commit -> true, CommitInfo::authorName);
        List<ReplayError> errors = replayer.replay(reader, commits, (commit, state) -> last[0] = state);
        assertEquals(List.of(), errors);

        LineOwnershipTracker state = last[0];
        assertFalse(state.contains("src/a.ts"), "a.ts foi renomeado");
        assertFalse(state.contains("src/d.ts"), "d.ts foi apagado");
        assertFalse(state.contains("README.md"), "só .ts/.tsx são acompanhados");
        // core/a.ts: 3 linhas da carol no topo, a1..a3 da alice, a4 do bob (branch),
        // a5 da alice, linha nova do bob, e a linha renomeada pelo frank
        assertEquals(List.of("carol", "carol", "carol", "alice", "alice", "alice", "bob", "alice", "bob", "frank"),
                state.owners("src/core/a.ts"));
        // b.ts: conflito resolvido pelo erin na linha 2
        assertEquals(List.of("alice", "erin", "alice"), state.owners("src/b.ts"));
        assertEquals(Map.of("dave", 2), state.lineCountByOwner("src/e.tsx"));
        // f.ts ficou idêntico à versão da branch side: herda os donos de lá (regra do git blame),
        // inclusive a linha "comum", que a hana também tinha escrito na main
        assertEquals(List.of("alice", "gil", "gil"), state.owners("src/f.ts"));
    }

    @Test
    @DisplayName("Commit de automação não transfere a posse das linhas")
    public void testAutomationDoesNotTransfer() throws Exception {
        Assumptions.assumeTrue(gitAvailable(), "git não está instalado");
        git("init", "-q", "-b", "main");
        write("src/x.ts", "a", "b", "c");
        commit("alice", "inicial");
        write("src/x.ts", "a;", "b;", "c;", "d;");
        commit("GitHub Action", "chore: format code");

        GitHistoryReader reader = new GitHistoryReader(repo, TS);
        List<CommitInfo> commits = reader.readCommits("HEAD");
        LineOwnershipTracker[] last = new LineOwnershipTracker[1];
        OwnershipReplayer replayer = new OwnershipReplayer(
                OwnershipReplayer.automationDoesNotTransfer(OwnershipReplayer.DEFAULT_AUTOMATION_AUTHORS),
                CommitInfo::authorName);
        assertEquals(List.of(), replayer.replay(reader, commits, (commit, state) -> last[0] = state));
        assertEquals(List.of("alice", "alice", "alice", "alice"), last[0].owners("src/x.ts"));
    }

    /**
     * Histórico:
     * <pre>
     * main:    alice cria a.ts, b.ts, README.md
     *          ├── feature (bob): muda a linha 4 de a.ts, adiciona linha no fim, cria d.ts
     *          │                  (dave): cria e.tsx
     * main:    carol insere 3 linhas no topo de a.ts
     *          erin faz merge da feature (sem conflito)
     *          ├── fix (bob): muda a linha 2 de b.ts
     * main:    carol muda a linha 2 de b.ts
     *          erin faz merge do fix com conflito e escreve a linha 2 de novo
     *          frank renomeia a.ts para core/a.ts e muda a última linha; apaga d.ts
     *          alice cria f.ts
     *          ├── side (gil): adiciona "comum" e "s1" em f.ts
     * main:    hana adiciona "comum" em f.ts
     *          erin faz merge da side; f.ts fica igual à versão da side
     * </pre>
     */
    private void buildHistory() throws Exception {
        git("init", "-q", "-b", "main");
        write("src/a.ts", "a1", "a2", "a3", "a4", "a5");
        write("src/b.ts", "b1", "b2", "b3");
        Files.writeString(repo.resolve("README.md"), "leia\n");
        commit("alice", "inicial");

        git("checkout", "-q", "-b", "feature");
        write("src/a.ts", "a1", "a2", "a3", "a4 do bob", "a5", "a6 do bob");
        write("src/d.ts", "d1", "d2");
        commit("bob", "feature: a.ts e d.ts");
        write("src/e.tsx", "e1", "e2");
        commit("dave", "feature: e.tsx");

        git("checkout", "-q", "main");
        write("src/a.ts", "topo1", "topo2", "topo3", "a1", "a2", "a3", "a4", "a5");
        commit("carol", "main: topo de a.ts");
        merge("erin", "feature", false);

        git("checkout", "-q", "-b", "fix");
        write("src/b.ts", "b1", "b2 do bob", "b3");
        commit("bob", "fix: b.ts");
        git("checkout", "-q", "main");
        write("src/b.ts", "b1", "b2 da carol", "b3");
        commit("carol", "main: b.ts");
        merge("erin", "fix", true);

        Files.createDirectories(repo.resolve("src/core"));
        git("mv", "src/a.ts", "src/core/a.ts");
        write("src/core/a.ts", "topo1", "topo2", "topo3", "a1", "a2", "a3", "a4 do bob", "a5", "a6 do bob",
                "linha nova do frank");
        git("rm", "-q", "src/d.ts");
        commit("frank", "renomeia a.ts e apaga d.ts");

        write("src/f.ts", "x");
        commit("alice", "base de f.ts");
        git("checkout", "-q", "-b", "side");
        write("src/f.ts", "x", "comum", "s1");
        commit("gil", "side: f.ts");
        git("checkout", "-q", "main");
        write("src/f.ts", "x", "comum");
        commit("hana", "main: f.ts");
        mergeWithContent("erin", "side", "src/f.ts", "x", "comum", "s1");
    }

    /** Faz o merge sem commit automático, grava o conteúdo final do arquivo e faz o commit. */
    private void mergeWithContent(String author, String branch, String path, String... lines) throws Exception {
        run(authorEnv(author), "merge", "--no-ff", "--no-commit", "-q", branch);
        write(path, lines);
        git("add", "-A");
        ProcessResult result = run(authorEnv(author), "commit", "-q", "--no-edit");
        assertEquals(0, result.exit(), result.output());
    }

    private void merge(String author, String branch, boolean resolveConflictInB) throws Exception {
        List<String> args = new ArrayList<>(List.of("merge", "--no-ff", "--no-edit", "-q", branch));
        ProcessResult result = run(authorEnv(author), args.toArray(String[]::new));
        if (resolveConflictInB) {
            assertNotEquals(0, result.exit(), "o merge deveria ter conflito");
            write("src/b.ts", "b1", "b2 resolvida pela erin", "b3");
            git("add", "-A");
            run(authorEnv(author), "commit", "-q", "--no-edit");
        } else {
            assertEquals(0, result.exit(), result.output());
        }
    }

    private void write(String path, String... lines) throws IOException {
        Path file = repo.resolve(path);
        Files.createDirectories(file.getParent());
        Files.writeString(file, String.join("\n", lines) + "\n", StandardCharsets.UTF_8);
    }

    private void commit(String author, String message) throws Exception {
        git("add", "-A");
        ProcessResult result = run(authorEnv(author), "commit", "-q", "-m", message);
        assertEquals(0, result.exit(), result.output());
    }

    private String[] authorEnv(String author) {
        clock += 60;
        String email = author.toLowerCase().replace(' ', '.') + "@exemplo.com";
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
                "-c", "init.defaultBranch=main", "-c", "merge.conflictStyle=merge"));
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
