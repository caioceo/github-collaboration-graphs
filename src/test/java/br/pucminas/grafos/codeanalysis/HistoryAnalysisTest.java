package br.pucminas.grafos.codeanalysis;

import java.io.BufferedReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Monta os CSV da linha do tempo à mão e confere a análise:
 *
 * <pre>
 * c0  alice cria a, b, c com a → b → c
 * c1  bob   cria c → a como "import type"    : fecha um ciclo só por tipo
 * c2  carol troca c → a para import comum    : o ciclo vira real
 * c3  dave  cria a → c                       : fecha outro ciclo real (a ↔ c)
 * c4  erin  apaga b (somem a → b e b → c)    : quebra o ciclo a → b → c → a
 * </pre>
 */
public class HistoryAnalysisTest {

    @TempDir
    Path dir;

    private final List<String> commits = new ArrayList<>();
    private final List<String> files = new ArrayList<>();
    private final List<String> edges = new ArrayList<>();
    private int commitIndex;

    private static final String A = "src/a.ts";
    private static final String B = "src/b.ts";
    private static final String C = "src/c.ts";

    private String commit(String sha) {
        commits.add(Csv.line(commitIndex++, sha, "2026-01-0" + commitIndex + "T00:00:00Z", "", "integrador", "i@x.com"));
        return sha;
    }

    private void file(String sha, String event, int id, String path) {
        files.add(Csv.line(sha, "", "", "", "", event, id, path, ""));
    }

    private void edge(String sha, String event, int source, String sourcePath, int target, String targetPath,
                      boolean typeOnly, String author) {
        edges.add(Csv.line(sha, "", "", "", "", event, source, sourcePath, target, targetPath, typeOnly,
                sha, "2026-01-01T00:00:00Z", author, author + "@x.com"));
    }

    private void writeCsv() throws Exception {
        List<String> c = new ArrayList<>(List.of(Csv.line("commit_index", "integration_commit", "integration_time",
                "pr_number", "integrator_name", "integrator_email")));
        c.addAll(commits);
        Files.write(dir.resolve("code-commits.csv"), c, StandardCharsets.UTF_8);
        List<String> f = new ArrayList<>(List.of(Csv.line("integration_commit", "integration_time", "pr_number",
                "integrator_name", "integrator_email", "event", "file_id", "path", "previous_path")));
        f.addAll(files);
        Files.write(dir.resolve("code-files.csv"), f, StandardCharsets.UTF_8);
        List<String> e = new ArrayList<>(List.of(Csv.line("integration_commit", "integration_time", "pr_number",
                "integrator_name", "integrator_email", "event", "source_id", "source_path", "target_id",
                "target_path", "type_only", "origin_commit", "origin_time", "origin_author_name",
                "origin_author_email")));
        e.addAll(edges);
        Files.write(dir.resolve("code-edges.csv"), e, StandardCharsets.UTF_8);
    }

    private List<Map<String, String>> readCsv(String name) throws Exception {
        List<Map<String, String>> rows = new ArrayList<>();
        try (BufferedReader reader = Files.newBufferedReader(dir.resolve(name), StandardCharsets.UTF_8)) {
            List<String> header = Csv.parse(reader.readLine());
            String line;
            while ((line = reader.readLine()) != null) {
                List<String> values = Csv.parse(line);
                Map<String, String> row = new HashMap<>();
                for (int i = 0; i < header.size(); i++) {
                    row.put(header.get(i), i < values.size() ? values.get(i) : "");
                }
                rows.add(row);
            }
        }
        return rows;
    }

    @Test
    @DisplayName("Ciclos fechados e quebrados, com marcação de tipo, responsáveis e participantes")
    public void testCycleEventsAndPageRank() throws Exception {
        String c0 = commit("c0");
        file(c0, "CREATED", 0, A);
        file(c0, "CREATED", 1, B);
        file(c0, "CREATED", 2, C);
        edge(c0, "ADDED", 0, A, 1, B, false, "alice");
        edge(c0, "ADDED", 1, B, 2, C, false, "alice");
        String c1 = commit("c1");
        edge(c1, "ADDED", 2, C, 0, A, true, "bob");
        String c2 = commit("c2");
        edge(c2, "REMOVED", 2, C, 0, A, true, "carol");
        edge(c2, "ADDED", 2, C, 0, A, false, "carol");
        String c3 = commit("c3");
        edge(c3, "ADDED", 0, A, 2, C, false, "dave");
        String c4 = commit("c4");
        file(c4, "DELETED", 1, B);
        edge(c4, "REMOVED", 0, A, 1, B, false, "erin");
        edge(c4, "REMOVED", 1, B, 2, C, false, "erin");
        writeCsv();

        HistoryAnalysis.Summary summary = HistoryAnalysis.run(dir, 5);
        assertEquals(5, summary.commits());
        assertEquals(List.of(), summary.verificationFailures());
        assertEquals(5, summary.checkpoints());
        assertEquals(2, summary.closedReal());
        assertEquals(1, summary.closedTypeOnly());
        assertEquals(1, summary.brokenReal());
        assertEquals(0, summary.brokenTypeOnly());
        assertEquals(14, summary.pageRankRows()); // 3 arquivos em 4 commits + 2 no último

        List<Map<String, String>> events = readCsv("cycle-events.csv");
        assertEquals(4, events.size());
        assertEvent(events.get(0), "c1", "CLOSED", "true", "bob", C + " -> " + A + " -> " + B + " -> " + C);
        assertEvent(events.get(1), "c2", "CLOSED", "false", "carol", C + " -> " + A + " -> " + B + " -> " + C);
        assertEquals("carol@x.com;alice@x.com", events.get(1).get("participants"));
        assertEvent(events.get(2), "c3", "CLOSED", "false", "dave", A + " -> " + C + " -> " + A);
        assertEvent(events.get(3), "c4", "BROKEN", "false", "erin", A + " -> " + B + " -> " + C + " -> " + A);

        List<Map<String, String>> head = readCsv("cycles-head.csv");
        assertEquals(1, head.size());
        assertEquals("2", head.get(0).get("size"));
        assertEquals("false", head.get(0).get("type_only"));
        assertEquals(A + ";" + C, head.get(0).get("files"));

        // o ranking do último commit tem só os dois arquivos que existem, com soma 1
        List<Map<String, String>> ranking = readCsv("pagerank-history.csv");
        double sum = 0;
        int lastCommitRows = 0;
        for (Map<String, String> row : ranking) {
            if (row.get("commit_index").equals("4")) {
                lastCommitRows++;
                sum += Double.parseDouble(row.get("score"));
            }
        }
        assertEquals(2, lastCommitRows);
        assertEquals(1.0, sum, 1e-9);
        assertEquals(5, summary.topByCommit().size());
        assertArrayEquals(new double[] {0.5, 0.5}, summary.topByCommit().get("c4").scores(), 1e-9);
    }

    private static void assertEvent(Map<String, String> event, String commit, String kind, String typeOnly,
                                    String responsible, String cycle) {
        assertEquals(commit, event.get("integration_commit"));
        assertEquals(kind, event.get("event"));
        assertEquals(typeOnly, event.get("type_only"));
        assertEquals(responsible, event.get("responsible_name"));
        assertEquals(cycle, event.get("cycle_files"));
    }
}
