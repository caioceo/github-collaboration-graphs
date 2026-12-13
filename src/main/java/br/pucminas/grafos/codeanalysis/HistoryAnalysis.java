package br.pucminas.grafos.codeanalysis;

import br.pucminas.grafos.codeanalysis.TimelineCsvReader.CommitRow;
import br.pucminas.grafos.codeanalysis.TimelineCsvReader.EdgeRow;
import br.pucminas.grafos.codeanalysis.TimelineCsvReader.FileRow;
import br.pucminas.grafos.model.algorithms.PageRank;
import br.pucminas.grafos.model.algorithms.ShortestPath;
import br.pucminas.grafos.model.algorithms.TarjanScc;
import br.pucminas.grafos.model.graph.AbstractGraph;
import br.pucminas.grafos.model.graph.AdjacencyListGraph;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.StringJoiner;

/**
 * Aplica os algoritmos à linha do tempo das dependências ({@code code-*.csv}), commit a commit da
 * linha principal.
 *
 * <p>Mantém dois grafos da biblioteca ({@link AdjacencyListGraph}), atualizados com {@code addEdge} e
 * {@code removeEdge} a cada commit: o <b>completo</b> e o <b>só de execução</b> (sem as arestas que
 * existem só por {@code import type}). A cada commit:
 *
 * <ol>
 *   <li><b>Ciclos quebrados:</b> antes de remover uma aresta {@code u → v}, ela está em um ciclo se
 *       existe caminho de {@code v} até {@code u}. Depois de removê-la, o ciclo foi quebrado se
 *       {@code u} não alcança mais {@code v}.
 *   <li><b>Ciclos fechados:</b> uma aresta nova {@code u → v} fecha um ciclo se já existe caminho de
 *       {@code v} até {@code u}. O menor caminho (busca em largura) mais a aresta formam o menor ciclo
 *       que ela fechou.
 *   <li><b>PageRank</b> no grafo completo, sobre os arquivos que existem naquele commit.
 * </ol>
 *
 * <p>Os ciclos do grafo de execução são reais. Os que só existem no grafo completo (dependem de
 * alguma aresta {@code import type}) recebem a marcação {@code type_only = true}. Quando um
 * {@code import type} vira {@code import} comum e fecha um ciclo de execução, aparece um evento novo,
 * mostrando quem tornou o ciclo real.
 *
 * <p>No último commit, o algoritmo de Tarjan lista os componentes fortemente conexos.
 */
public final class HistoryAnalysis {

    /** Quantos arquivos do topo do PageRank têm os donos registrados. */
    public static final int TOP = 20;

    /** Arquivos do topo do PageRank em um commit, para registrar os donos depois. */
    public record Top(int commitIndex, int[] fileIds, String[] paths, double[] scores) {
    }

    /**
     * Resumo da execução.
     *
     * @param verificationFailures diferenças entre a busca em largura e o Tarjan nos pontos de controle
     */
    public record Summary(int commits, long pageRankRows, int closedReal, int closedTypeOnly, int brokenReal,
                          int brokenTypeOnly, int headCycles, int headRealCycles, int checkpoints,
                          List<String> verificationFailures, Map<String, Top> topByCommit) {
    }

    private HistoryAnalysis() {
    }

    /**
     * Lê {@code code-*.csv} de {@code dir} e grava {@code pagerank-history.csv},
     * {@code cycle-events.csv} e {@code cycles-head.csv} na mesma pasta.
     *
     * @param checkpoints em quantos commits conferir a detecção de ciclos contra o Tarjan (0 = nenhum)
     */
    public static Summary run(Path dir, int checkpoints) throws Exception {
        return new Run(dir, checkpoints).execute();
    }

    private static final class Run {
        private final Path dir;
        private final int checkpointCount;

        private AbstractGraph full;
        private AbstractGraph runtime;
        private ShortestPath fullSearch;
        private ShortestPath runtimeSearch;
        private boolean[] active;
        private String[] pathById;
        private double[] scores;
        /** Aresta atual → linha que a criou (origem). */
        private final Map<Long, EdgeRow> origins = new HashMap<>();
        private final Map<String, Top> topByCommit = new LinkedHashMap<>();
        private final List<String> failures = new ArrayList<>();
        private final int[] counts = new int[4]; // fechados reais, fechados tipo, quebrados reais, quebrados tipo
        private long pageRankRows;
        private int commits;
        private int checkpointsDone;
        private Set<Integer> checkpointIndexes = Set.of();
        private CommitRow last;

        private BufferedWriter pageRankOut;
        private BufferedWriter cycleOut;

        Run(Path dir, int checkpointCount) {
            this.dir = dir;
            this.checkpointCount = checkpointCount;
        }

        Summary execute() throws Exception {
            int size = TimelineCsvReader.maxFileId(dir) + 1;
            if (size <= 0) {
                throw new IllegalStateException("code-files.csv não tem arquivos.");
            }
            full = new AdjacencyListGraph(size);
            runtime = new AdjacencyListGraph(size);
            fullSearch = new ShortestPath(full);
            runtimeSearch = new ShortestPath(runtime);
            active = new boolean[size];
            pathById = new String[size];
            scores = new double[size];
            checkpointIndexes = chooseCheckpoints(countCommits(), checkpointCount);

            try (BufferedWriter pr = Files.newBufferedWriter(dir.resolve("pagerank-history.csv"), StandardCharsets.UTF_8);
                 BufferedWriter cycles = Files.newBufferedWriter(dir.resolve("cycle-events.csv"), StandardCharsets.UTF_8)) {
                pageRankOut = pr;
                cycleOut = cycles;
                pr.write(Csv.line("commit_index", "file_id", "rank", "score"));
                pr.newLine();
                cycles.write(Csv.line("commit_index", "integration_commit", "integration_time", "pr_number",
                        "integrator_name", "integrator_email", "event", "type_only", "cycle_length",
                        "edge_source_id", "edge_source_path", "edge_target_id", "edge_target_path",
                        "responsible_commit", "responsible_time", "responsible_name", "responsible_email",
                        "cycle_files", "participants"));
                cycles.newLine();
                TimelineCsvReader.read(dir, this::onCommit);
            }
            int[] head = writeHeadCycles();
            return new Summary(commits, pageRankRows, counts[0], counts[1], counts[2], counts[3], head[0], head[1],
                    checkpointsDone, failures, topByCommit);
        }

        private int countCommits() throws IOException {
            try (var lines = Files.lines(dir.resolve("code-commits.csv"), StandardCharsets.UTF_8)) {
                return (int) Math.max(0, lines.filter(line -> !line.isEmpty()).count() - 1);
            }
        }

        private static Set<Integer> chooseCheckpoints(int total, int count) {
            Set<Integer> chosen = new HashSet<>();
            for (int i = 1; i <= count && total > 0; i++) {
                chosen.add(Math.max(0, (int) ((long) i * total / count) - 1));
            }
            return chosen;
        }

        private void onCommit(CommitRow commit, List<FileRow> files, List<EdgeRow> edges) throws Exception {
            commits++;
            last = commit;
            for (FileRow file : files) {
                switch (file.event()) {
                    case "CREATED" -> {
                        active[file.fileId()] = true;
                        pathById[file.fileId()] = file.path();
                    }
                    case "RENAMED" -> pathById[file.fileId()] = file.path();
                    case "DELETED" -> active[file.fileId()] = false; // as arestas saem pelos eventos REMOVED
                    default -> throw new IllegalStateException("Evento de arquivo desconhecido: " + file.event());
                }
            }

            Map<Long, EdgeRow> added = new LinkedHashMap<>();
            Map<Long, EdgeRow> removed = new LinkedHashMap<>();
            for (EdgeRow edge : edges) {
                (edge.event().equals("ADDED") ? added : removed).put(edge.key(), edge);
                if (pathById[edge.sourceId()] == null) {
                    pathById[edge.sourceId()] = edge.sourcePath();
                }
                if (pathById[edge.targetId()] == null) {
                    pathById[edge.targetId()] = edge.targetPath();
                }
            }
            // Mudança entre "só de tipo" e execução aparece como REMOVED + ADDED da mesma aresta:
            // no grafo completo nada muda; no de execução a aresta entra ou sai.
            Set<Long> removedFull = minus(removed.keySet(), added.keySet());
            Set<Long> addedFull = minus(added.keySet(), removed.keySet());
            Set<Long> removedRuntime = minus(runtimeKeys(removed), runtimeKeys(added));
            Set<Long> addedRuntime = minus(runtimeKeys(added), runtimeKeys(removed));

            // 1. remoções: ciclos quebrados (as origens ainda são as de antes do commit)
            Set<Long> realBroken = new HashSet<>();
            for (long key : removedRuntime) {
                if (removeAndCheck(runtime, runtimeSearch, key, commit, removed.get(key), false)) {
                    realBroken.add(key);
                }
            }
            for (long key : removedFull) {
                removeAndCheck(full, fullSearch, key, commit, removed.get(key), realBroken.contains(key));
            }
            for (long key : removedFull) {
                origins.remove(key);
            }
            origins.putAll(added);

            // 2. inclusões: ciclos fechados
            Set<Long> realClosed = new HashSet<>();
            for (long key : addedRuntime) {
                if (addAndCheck(runtime, runtimeSearch, key, commit, added.get(key), false)) {
                    realClosed.add(key);
                }
            }
            for (long key : addedFull) {
                addAndCheck(full, fullSearch, key, commit, added.get(key), realClosed.contains(key));
            }

            // 3. PageRank no grafo completo
            PageRank.Result result = PageRank.compute(full, v -> active[v], PageRank.DEFAULT_DAMPING,
                    PageRank.DEFAULT_TOLERANCE, PageRank.DEFAULT_MAX_ITERATIONS, scores);
            scores = result.scores();
            writeRanking(commit);

            if (checkpointIndexes.contains(commit.index())) {
                verifyAgainstTarjan(commit);
            }
        }

        private static Set<Long> runtimeKeys(Map<Long, EdgeRow> rows) {
            Set<Long> keys = new LinkedHashSet<>();
            rows.forEach((key, row) -> {
                if (!row.typeOnly()) {
                    keys.add(key);
                }
            });
            return keys;
        }

        private static Set<Long> minus(Set<Long> a, Set<Long> b) {
            Set<Long> result = new LinkedHashSet<>(a);
            result.removeAll(b);
            return result;
        }

        /**
         * Remove a aresta e diz se isso quebrou um ciclo.
         *
         * @param silent não grava o evento (o mesmo ciclo já foi registrado no grafo de execução)
         */
        private boolean removeAndCheck(AbstractGraph graph, ShortestPath search, long key, CommitRow commit,
                                       EdgeRow row, boolean silent) throws Exception {
            int u = (int) (key >>> 32);
            int v = (int) key;
            if (!graph.hasEdge(u, v)) {
                return false;
            }
            List<Integer> back = search.find(v, u);
            graph.removeEdge(u, v);
            if (back.isEmpty() || !search.find(u, v).isEmpty()) {
                return false;
            }
            if (!silent) {
                boolean typeOnly = graph == full;
                counts[typeOnly ? 3 : 2]++;
                writeCycleEvent(commit, "BROKEN", typeOnly, u, v, back, row);
            }
            return true;
        }

        /**
         * Inclui a aresta e diz se ela fechou um ciclo.
         *
         * @param silent não grava o evento (o mesmo ciclo já foi registrado no grafo de execução)
         */
        private boolean addAndCheck(AbstractGraph graph, ShortestPath search, long key, CommitRow commit,
                                    EdgeRow row, boolean silent) throws Exception {
            int u = (int) (key >>> 32);
            int v = (int) key;
            List<Integer> back = search.find(v, u);
            graph.addEdge(u, v);
            if (back.isEmpty() || silent) {
                return !back.isEmpty();
            }
            boolean typeOnly = graph == full;
            counts[typeOnly ? 1 : 0]++;
            writeCycleEvent(commit, "CLOSED", typeOnly, u, v, back, row);
            return true;
        }

        /** Grava um ciclo: a aresta {@code u → v} mais o caminho {@code back} de {@code v} até {@code u}. */
        private void writeCycleEvent(CommitRow commit, String event, boolean typeOnly, int u, int v,
                                     List<Integer> back, EdgeRow responsible) throws IOException {
            StringJoiner cycle = new StringJoiner(" -> ");
            cycle.add(pathById[u]);
            for (int id : back) {
                cycle.add(pathById[id]);
            }
            // quem escreveu as arestas do ciclo
            Set<String> participants = new LinkedHashSet<>();
            participants.add(responsible.originEmail());
            for (int i = 0; i + 1 < back.size(); i++) {
                EdgeRow origin = origins.get(((long) back.get(i) << 32) | (back.get(i + 1) & 0xffffffffL));
                if (origin != null) {
                    participants.add(origin.originEmail());
                }
            }
            cycleOut.write(Csv.line(commit.index(), commit.commit(), commit.time(), commit.prNumber(),
                    commit.integratorName(), commit.integratorEmail(), event, typeOnly, back.size(),
                    u, pathById[u], v, pathById[v], responsible.originCommit(), responsible.originTime(),
                    responsible.originName(), responsible.originEmail(), cycle.toString(),
                    String.join(";", participants)));
            cycleOut.newLine();
        }

        private void writeRanking(CommitRow commit) throws IOException {
            Integer[] ids = activeIds();
            Arrays.sort(ids, (a, b) -> scores[a] != scores[b] ? Double.compare(scores[b], scores[a]) : Integer.compare(a, b));
            StringBuilder lines = new StringBuilder(ids.length * 32);
            for (int rank = 0; rank < ids.length; rank++) {
                lines.append(commit.index()).append(',').append(ids[rank]).append(',').append(rank + 1)
                        .append(',').append(scores[ids[rank]]).append('\n');
            }
            pageRankOut.write(lines.toString());
            pageRankRows += ids.length;

            int top = Math.min(TOP, ids.length);
            int[] topIds = new int[top];
            String[] topPaths = new String[top];
            double[] topScores = new double[top];
            for (int i = 0; i < top; i++) {
                topIds[i] = ids[i];
                topPaths[i] = pathById[ids[i]];
                topScores[i] = scores[ids[i]];
            }
            topByCommit.put(commit.commit(), new Top(commit.index(), topIds, topPaths, topScores));
        }

        private Integer[] activeIds() {
            List<Integer> ids = new ArrayList<>();
            for (int v = 0; v < active.length; v++) {
                if (active[v]) {
                    ids.add(v);
                }
            }
            return ids.toArray(Integer[]::new);
        }

        /**
         * Confere a busca em largura contra o Tarjan: uma aresta {@code u → v} está em um ciclo
         * (existe caminho de {@code v} até {@code u}) exatamente quando {@code u} e {@code v} estão no
         * mesmo componente fortemente conexo.
         */
        private void verifyAgainstTarjan(CommitRow commit) throws Exception {
            checkpointsDone++;
            for (AbstractGraph graph : List.of(full, runtime)) {
                ShortestPath search = graph == full ? fullSearch : runtimeSearch;
                TarjanScc.Result scc = TarjanScc.compute(graph, v -> active[v]);
                for (int u = 0; u < active.length; u++) {
                    if (!active[u]) {
                        continue;
                    }
                    for (int v : graph.getOutNeighbors(u)) {
                        boolean inCycle = !search.find(v, u).isEmpty();
                        boolean sameComponent = scc.componentOf()[u] == scc.componentOf()[v];
                        if (inCycle != sameComponent) {
                            failures.add("commit " + commit.index() + " (" + (graph == full ? "completo" : "execução")
                                    + "): " + pathById[u] + " -> " + pathById[v]);
                        }
                    }
                }
            }
        }

        /** Componentes com ciclo no último commit. @return {quantos, quantos reais} */
        private int[] writeHeadCycles() throws Exception {
            TarjanScc.Result fullScc = TarjanScc.compute(full, v -> active[v]);
            TarjanScc.Result runtimeScc = TarjanScc.compute(runtime, v -> active[v]);
            boolean[] inRealCycle = new boolean[active.length];
            for (List<Integer> component : runtimeScc.cyclic()) {
                for (int v : component) {
                    inRealCycle[v] = true;
                }
            }
            List<List<Integer>> cyclic = new ArrayList<>(fullScc.cyclic());
            cyclic.sort((a, b) -> b.size() - a.size());
            int real = 0;
            try (BufferedWriter out = Files.newBufferedWriter(dir.resolve("cycles-head.csv"), StandardCharsets.UTF_8)) {
                out.write(Csv.line("integration_commit", "component", "size", "type_only", "files_in_real_cycles",
                        "example_cycle", "files"));
                out.newLine();
                for (int c = 0; c < cyclic.size(); c++) {
                    List<Integer> component = cyclic.get(c);
                    int realFiles = 0;
                    for (int v : component) {
                        if (inRealCycle[v]) {
                            realFiles++;
                        }
                    }
                    if (realFiles > 0) {
                        real++;
                    }
                    StringJoiner files = new StringJoiner(";");
                    component.forEach(v -> files.add(pathById[v]));
                    out.write(Csv.line(last == null ? "" : last.commit(), c + 1, component.size(), realFiles == 0,
                            realFiles, exampleCycle(component), files.toString()));
                    out.newLine();
                }
            }
            return new int[] {cyclic.size(), real};
        }

        /** Menor ciclo que passa pelo arquivo de maior PageRank do componente. */
        private String exampleCycle(List<Integer> component) throws Exception {
            Set<Integer> members = new HashSet<>(component);
            int start = component.get(0);
            for (int v : component) {
                if (scores[v] > scores[start]) {
                    start = v;
                }
            }
            List<Integer> best = null;
            for (int next : full.getOutNeighbors(start)) {
                if (!members.contains(next)) {
                    continue;
                }
                List<Integer> back = fullSearch.find(next, start, members::contains);
                if (!back.isEmpty() && (best == null || back.size() < best.size())) {
                    best = back;
                }
            }
            StringJoiner cycle = new StringJoiner(" -> ");
            cycle.add(pathById[start]);
            if (best != null) {
                best.forEach(v -> cycle.add(pathById[v]));
            }
            return cycle.toString();
        }
    }
}
