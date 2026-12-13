package br.pucminas.grafos.codeanalysis;

import br.pucminas.grafos.codeanalysis.TimelineCsvReader.CommitRow;
import br.pucminas.grafos.codeanalysis.TimelineCsvReader.EdgeRow;
import br.pucminas.grafos.codeanalysis.TimelineCsvReader.FileRow;
import br.pucminas.grafos.model.algorithms.PageRank;
import br.pucminas.grafos.model.algorithms.TarjanScc;
import br.pucminas.grafos.model.graph.AbstractGraph;
import br.pucminas.grafos.model.graph.AdjacencyListGraph;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Exporta o grafo de dependências entre arquivos para o Gephi, em GEXF 1.3, a partir dos CSV da
 * análise de código.
 *
 * <ul>
 *   <li><b>{@code code-graph-head.gexf}</b>: o grafo do último commit. Cada arquivo traz pacote,
 *       PageRank, posição no ranking, graus, componente fortemente conexo, se está em ciclo (real ou
 *       só por tipo) e o dono principal por linhas. Cada aresta traz se é só de tipo, se está em ciclo
 *       e quem a criou.
 *   <li><b>{@code code-graph-dynamic.gexf}</b>: todo o histórico. Cada arquivo e cada dependência
 *       tem os intervalos em que existiu ({@code spells}), e o Gephi mostra uma linha do tempo. Uma
 *       dependência que mudou entre "só de tipo" e execução tem o atributo {@code type_only} com o
 *       valor de cada período.
 * </ul>
 *
 * <p>A estrutura é mantida com a biblioteca da Etapa 1 ({@link AdjacencyListGraph}), atualizada
 * evento a evento, e os algoritmos são os do projeto ({@link PageRank} e {@link TarjanScc}). Os
 * números dos vértices são os {@code file_id} dos CSV.
 */
public final class GephiExport {

    /**
     * Dono principal de um arquivo no último commit.
     *
     * @param login      login do GitHub (ou o e-mail, se não houver conta)
     * @param share      parcela das linhas (0 a 1)
     * @param lines      linhas do arquivo
     * @param authorship {@code lines} ou {@code excluded} (arquivos gerados, sem autoria)
     */
    public record Owner(String login, double share, int lines, String authorship) {
    }

    /** Quantidades exportadas. */
    public record Result(String headCommit, int headNodes, int headEdges, int dynamicNodes, int dynamicEdges) {
    }

    private GephiExport() {
    }

    /**
     * @param dataDir   pasta com os CSV ({@code data/processed})
     * @param outputDir pasta dos arquivos {@code .gexf}
     * @param owners    dono principal por caminho no último commit (pode ser vazio)
     */
    public static Result run(Path dataDir, Path outputDir, Map<String, Owner> owners) throws Exception {
        Files.createDirectories(outputDir);
        int size = TimelineCsvReader.maxFileId(dataDir) + 1;
        Replay replay = new Replay(size);
        TimelineCsvReader.read(dataDir, replay::onCommit);
        replay.closeOpenSpellsAtEnd();

        int[] head = writeHead(replay, outputDir.resolve("code-graph-head.gexf"), owners);
        int[] dynamic = writeDynamic(replay, outputDir.resolve("code-graph-dynamic.gexf"));
        return new Result(replay.lastCommit == null ? "" : replay.lastCommit.commit(), head[0], head[1], dynamic[0], dynamic[1]);
    }

    // ------------------------------------------------------------------ reprodução dos eventos

    /** Período em que um arquivo ou uma dependência existiu; {@code end} nulo = até o fim. */
    record Spell(String start, String end, boolean typeOnly) {
    }

    private static final class EdgeHistory {
        final int source;
        final int target;
        final List<Spell> spells = new ArrayList<>();
        String openStart;
        boolean openTypeOnly;
        String firstOriginLogin = "";
        String firstOriginTime = "";
        String currentOriginLogin = "";
        String currentOriginTime = "";

        EdgeHistory(int source, int target) {
            this.source = source;
            this.target = target;
        }
    }

    private static final class Replay {
        final AbstractGraph full;
        final AbstractGraph runtime;
        final boolean[] active;
        final String[] path;
        final Map<Integer, List<Spell>> nodeSpells = new TreeMap<>();
        final Map<Integer, String> nodeOpen = new HashMap<>();
        final Map<Integer, String> createdAt = new HashMap<>();
        final Map<Long, EdgeHistory> edges = new TreeMap<>();
        CommitRow lastCommit;

        Replay(int size) throws Exception {
            full = new AdjacencyListGraph(size);
            runtime = new AdjacencyListGraph(size);
            active = new boolean[size];
            path = new String[size];
        }

        void onCommit(CommitRow commit, List<FileRow> files, List<EdgeRow> edgeRows) throws Exception {
            lastCommit = commit;
            String time = commit.time();
            for (FileRow file : files) {
                int id = file.fileId();
                switch (file.event()) {
                    case "CREATED" -> {
                        active[id] = true;
                        path[id] = file.path();
                        nodeOpen.put(id, time);
                        createdAt.putIfAbsent(id, time);
                    }
                    case "RENAMED" -> path[id] = file.path();
                    case "DELETED" -> {
                        active[id] = false;
                        String start = nodeOpen.remove(id);
                        if (start != null) {
                            nodeSpells.computeIfAbsent(id, k -> new ArrayList<>()).add(new Spell(start, time, false));
                        }
                    }
                    default -> throw new IllegalStateException("Evento de arquivo desconhecido: " + file.event());
                }
            }
            // remoções antes das inclusões: a troca entre "só de tipo" e execução vira REMOVED + ADDED
            for (EdgeRow row : edgeRows) {
                if (row.event().equals("REMOVED")) {
                    EdgeHistory history = edges.get(row.key());
                    if (history != null && history.openStart != null) {
                        history.spells.add(new Spell(history.openStart, time, history.openTypeOnly));
                        history.openStart = null;
                    }
                    if (full.hasEdge(row.sourceId(), row.targetId())) {
                        full.removeEdge(row.sourceId(), row.targetId());
                    }
                    if (runtime.hasEdge(row.sourceId(), row.targetId())) {
                        runtime.removeEdge(row.sourceId(), row.targetId());
                    }
                }
            }
            for (EdgeRow row : edgeRows) {
                if (!row.event().equals("ADDED")) {
                    continue;
                }
                EdgeHistory history = edges.computeIfAbsent(row.key(), k -> new EdgeHistory(row.sourceId(), row.targetId()));
                if (history.spells.isEmpty() && history.openStart == null) {
                    history.firstOriginLogin = loginOrEmail(row);
                    history.firstOriginTime = row.originTime();
                }
                history.currentOriginLogin = loginOrEmail(row);
                history.currentOriginTime = row.originTime();
                history.openStart = time;
                history.openTypeOnly = row.typeOnly();
                full.addEdge(row.sourceId(), row.targetId());
                if (!row.typeOnly()) {
                    runtime.addEdge(row.sourceId(), row.targetId());
                }
                for (int id : new int[] {row.sourceId(), row.targetId()}) {
                    if (path[id] == null) {
                        path[id] = id == row.sourceId() ? row.sourcePath() : row.targetPath();
                    }
                }
            }
        }

        void closeOpenSpellsAtEnd() {
            nodeOpen.forEach((id, start) -> nodeSpells.computeIfAbsent(id, k -> new ArrayList<>()).add(new Spell(start, null, false)));
            for (EdgeHistory history : edges.values()) {
                if (history.openStart != null) {
                    history.spells.add(new Spell(history.openStart, null, history.openTypeOnly));
                }
            }
        }

        boolean isTypeOnlyNow(int source, int target) {
            EdgeHistory history = edges.get(((long) source << 32) | (target & 0xffffffffL));
            return history != null && !history.spells.isEmpty() && history.spells.get(history.spells.size() - 1).typeOnly();
        }

        EdgeHistory edge(int source, int target) {
            return edges.get(((long) source << 32) | (target & 0xffffffffL));
        }
    }

    private static String loginOrEmail(EdgeRow row) {
        return row.originLogin() == null || row.originLogin().isBlank() ? row.originEmail() : row.originLogin();
    }

    // ------------------------------------------------------------------ grafo do último commit

    /** @return {nós, arestas} */
    private static int[] writeHead(Replay replay, Path file, Map<String, Owner> owners) throws Exception {
        AbstractGraph graph = replay.full;
        boolean[] active = replay.active;
        PageRank.Result pageRank = PageRank.compute(graph, v -> active[v], PageRank.DEFAULT_DAMPING,
                PageRank.DEFAULT_TOLERANCE, PageRank.DEFAULT_MAX_ITERATIONS, null);
        double[] scores = pageRank.scores();
        TarjanScc.Result fullScc = TarjanScc.compute(graph, v -> active[v]);
        TarjanScc.Result runtimeScc = TarjanScc.compute(replay.runtime, v -> active[v]);

        Integer[] ids = activeIds(active);
        Integer[] byRank = ids.clone();
        Arrays.sort(byRank, (a, b) -> scores[a] != scores[b] ? Double.compare(scores[b], scores[a]) : Integer.compare(a, b));
        int[] rank = new int[active.length];
        for (int i = 0; i < byRank.length; i++) {
            rank[byRank[i]] = i + 1;
        }
        // número dos componentes com ciclo: 1, 2, ... por tamanho decrescente; 0 = fora de ciclo
        int[] componentNumber = new int[fullScc.components().size()];
        List<List<Integer>> cyclic = new ArrayList<>(fullScc.cyclic());
        cyclic.sort((a, b) -> b.size() - a.size());
        for (int i = 0; i < cyclic.size(); i++) {
            componentNumber[fullScc.componentOf()[cyclic.get(i).get(0)]] = i + 1;
        }

        int edgeCount = 0;
        try (BufferedWriter out = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
            out.write("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
            out.write("<gexf xmlns=\"http://gexf.net/1.3\" version=\"1.3\">\n");
            out.write("  <meta><creator>github-collaboration-graphs</creator><description>Dependências entre arquivos no commit "
                    + escape(replay.lastCommit == null ? "" : replay.lastCommit.commit()) + "</description></meta>\n");
            out.write("  <graph mode=\"static\" defaultedgetype=\"directed\">\n");
            out.write("    <attributes class=\"node\">\n");
            attribute(out, 0, "path", "string");
            attribute(out, 1, "package", "string");
            attribute(out, 2, "pagerank", "double");
            attribute(out, 3, "rank", "integer");
            attribute(out, 4, "in_degree", "integer");
            attribute(out, 5, "out_degree", "integer");
            attribute(out, 6, "component", "integer");
            attribute(out, 7, "in_cycle", "boolean");
            attribute(out, 8, "in_real_cycle", "boolean");
            attribute(out, 9, "owner_login", "string");
            attribute(out, 10, "owner_share", "double");
            attribute(out, 11, "lines", "integer");
            attribute(out, 12, "authorship", "string");
            attribute(out, 13, "created_at", "string");
            out.write("    </attributes>\n");
            out.write("    <attributes class=\"edge\">\n");
            attribute(out, 0, "type_only", "boolean");
            attribute(out, 1, "in_cycle", "boolean");
            attribute(out, 2, "in_real_cycle", "boolean");
            attribute(out, 3, "origin_login", "string");
            attribute(out, 4, "origin_time", "string");
            out.write("    </attributes>\n");

            out.write("    <nodes>\n");
            for (int v : ids) {
                String path = replay.path[v];
                Owner owner = owners.get(path);
                int component = fullScc.componentOf()[v];
                boolean inCycle = componentNumber[component] > 0;
                boolean inRealCycle = runtimeScc.componentOf()[v] >= 0
                        && runtimeScc.components().get(runtimeScc.componentOf()[v]).size() > 1;
                out.write("      <node id=\"" + v + "\" label=\"" + escape(fileName(path)) + "\">\n");
                out.write("        <attvalues>\n");
                value(out, 0, path);
                value(out, 1, packageOf(path));
                value(out, 2, Double.toString(scores[v]));
                value(out, 3, Integer.toString(rank[v]));
                value(out, 4, Integer.toString(graph.getVertexInDegree(v)));
                value(out, 5, Integer.toString(graph.getVertexOutDegree(v)));
                value(out, 6, Integer.toString(componentNumber[component]));
                value(out, 7, Boolean.toString(inCycle));
                value(out, 8, Boolean.toString(inRealCycle));
                if (owner != null) {
                    value(out, 9, owner.login());
                    value(out, 10, String.format(Locale.ROOT, "%.4f", owner.share()));
                    value(out, 11, Integer.toString(owner.lines()));
                    value(out, 12, owner.authorship());
                }
                value(out, 13, replay.createdAt.getOrDefault(v, ""));
                out.write("        </attvalues>\n");
                out.write("      </node>\n");
            }
            out.write("    </nodes>\n");

            out.write("    <edges>\n");
            for (int u : ids) {
                List<Integer> targets = new ArrayList<>(graph.getOutNeighbors(u));
                targets.sort(null);
                for (int v : targets) {
                    EdgeHistory history = replay.edge(u, v);
                    boolean typeOnly = replay.isTypeOnlyNow(u, v);
                    boolean inCycle = fullScc.componentOf()[u] == fullScc.componentOf()[v];
                    boolean inRealCycle = !typeOnly && runtimeScc.componentOf()[u] == runtimeScc.componentOf()[v];
                    out.write("      <edge id=\"" + edgeCount++ + "\" source=\"" + u + "\" target=\"" + v + "\">\n");
                    out.write("        <attvalues>\n");
                    value(out, 0, Boolean.toString(typeOnly));
                    value(out, 1, Boolean.toString(inCycle));
                    value(out, 2, Boolean.toString(inRealCycle));
                    value(out, 3, history == null ? "" : history.currentOriginLogin);
                    value(out, 4, history == null ? "" : history.currentOriginTime);
                    out.write("        </attvalues>\n");
                    out.write("      </edge>\n");
                }
            }
            out.write("    </edges>\n");
            out.write("  </graph>\n");
            out.write("</gexf>\n");
        }
        return new int[] {ids.length, edgeCount};
    }

    // ------------------------------------------------------------------ grafo dinâmico

    /** @return {nós, arestas} */
    private static int[] writeDynamic(Replay replay, Path file) throws IOException {
        int edgeCount = 0;
        try (BufferedWriter out = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
            out.write("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
            out.write("<gexf xmlns=\"http://gexf.net/1.3\" version=\"1.3\">\n");
            out.write("  <meta><creator>github-collaboration-graphs</creator><description>Histórico das dependências entre arquivos</description></meta>\n");
            out.write("  <graph mode=\"dynamic\" defaultedgetype=\"directed\" timeformat=\"datetime\" timerepresentation=\"interval\">\n");
            out.write("    <attributes class=\"node\" mode=\"static\">\n");
            attribute(out, 0, "path", "string");
            attribute(out, 1, "package", "string");
            attribute(out, 2, "created_at", "string");
            out.write("    </attributes>\n");
            out.write("    <attributes class=\"edge\" mode=\"static\">\n");
            attribute(out, 1, "origin_login", "string");
            attribute(out, 2, "origin_time", "string");
            out.write("    </attributes>\n");
            out.write("    <attributes class=\"edge\" mode=\"dynamic\">\n");
            attribute(out, 0, "type_only", "boolean");
            out.write("    </attributes>\n");

            out.write("    <nodes>\n");
            for (Map.Entry<Integer, List<Spell>> entry : replay.nodeSpells.entrySet()) {
                int v = entry.getKey();
                String path = replay.path[v];
                out.write("      <node id=\"" + v + "\" label=\"" + escape(fileName(path)) + "\">\n");
                out.write("        <attvalues>\n");
                value(out, 0, path);
                value(out, 1, packageOf(path));
                value(out, 2, replay.createdAt.getOrDefault(v, ""));
                out.write("        </attvalues>\n");
                writeSpells(out, entry.getValue());
                out.write("      </node>\n");
            }
            out.write("    </nodes>\n");

            out.write("    <edges>\n");
            for (EdgeHistory history : replay.edges.values()) {
                if (history.spells.isEmpty()) {
                    continue;
                }
                out.write("      <edge id=\"" + edgeCount++ + "\" source=\"" + history.source + "\" target=\""
                        + history.target + "\">\n");
                out.write("        <attvalues>\n");
                for (Spell spell : valueIntervals(history.spells)) {
                    out.write("          <attvalue for=\"0\" value=\"" + spell.typeOnly() + "\" start=\""
                            + escape(spell.start()) + "\"" + (spell.end() == null ? "" : " end=\"" + escape(spell.end()) + "\"")
                            + "/>\n");
                }
                value(out, 1, history.firstOriginLogin);
                value(out, 2, history.firstOriginTime);
                out.write("        </attvalues>\n");
                writeSpells(out, history.spells);
                out.write("      </edge>\n");
            }
            out.write("    </edges>\n");
            out.write("  </graph>\n");
            out.write("</gexf>\n");
        }
        return new int[] {replay.nodeSpells.size(), edgeCount};
    }

    /**
     * O Gephi trata intervalos como fechados: [a, b] e [b, c] se sobrepõem no instante b e geram erro na
     * importação. Isso acontece quando um arquivo ou dependência some e volta no mesmo segundo (renomeação,
     * commits com o mesmo horário). Para a presença, intervalos que se tocam viram um só.
     */
    static List<Spell> presenceIntervals(List<Spell> spells) {
        List<Spell> sorted = new ArrayList<>(spells);
        sorted.sort(java.util.Comparator.comparing(Spell::start));
        List<Spell> result = new ArrayList<>();
        for (Spell spell : sorted) {
            if (!result.isEmpty()) {
                Spell last = result.get(result.size() - 1);
                if (last.end() == null || spell.start().compareTo(last.end()) <= 0) {
                    String end = last.end() == null || spell.end() == null ? null
                            : (spell.end().compareTo(last.end()) > 0 ? spell.end() : last.end());
                    result.set(result.size() - 1, new Spell(last.start(), end, last.typeOnly()));
                    continue;
                }
            }
            result.add(spell);
        }
        return result;
    }

    /**
     * Intervalos do atributo type_only sem sobreposição: valores iguais que se tocam viram um só; quando o
     * valor muda no instante b, o intervalo anterior termina 1 s antes. Um valor que durou menos de 1 s some.
     */
    static List<Spell> valueIntervals(List<Spell> spells) {
        List<Spell> sorted = new ArrayList<>(spells);
        sorted.sort(java.util.Comparator.comparing(Spell::start));
        List<Spell> merged = new ArrayList<>();
        for (Spell spell : sorted) {
            if (!merged.isEmpty()) {
                Spell last = merged.get(merged.size() - 1);
                boolean touches = last.end() == null || spell.start().compareTo(last.end()) <= 0;
                if (touches && last.typeOnly() == spell.typeOnly()) {
                    String end = last.end() == null || spell.end() == null ? null
                            : (spell.end().compareTo(last.end()) > 0 ? spell.end() : last.end());
                    merged.set(merged.size() - 1, new Spell(last.start(), end, last.typeOnly()));
                    continue;
                }
            }
            merged.add(spell);
        }
        List<Spell> result = new ArrayList<>();
        for (int i = 0; i < merged.size(); i++) {
            Spell spell = merged.get(i);
            if (i + 1 < merged.size()) {
                String next = merged.get(i + 1).start();
                if (spell.end() == null || next.compareTo(spell.end()) <= 0) {
                    String end = java.time.Instant.parse(next).minusSeconds(1).toString();
                    if (end.compareTo(spell.start()) < 0) {
                        continue;
                    }
                    spell = new Spell(spell.start(), end, spell.typeOnly());
                }
            }
            result.add(spell);
        }
        return result;
    }

    private static void writeSpells(BufferedWriter out, List<Spell> spells) throws IOException {
        out.write("        <spells>\n");
        for (Spell spell : presenceIntervals(spells)) {
            out.write("          <spell start=\"" + escape(spell.start()) + "\""
                    + (spell.end() == null ? "" : " end=\"" + escape(spell.end()) + "\"") + "/>\n");
        }
        out.write("        </spells>\n");
    }

    // ------------------------------------------------------------------ donos no último commit

    /**
     * Dono principal (mais linhas) de cada arquivo no último commit, pelo replay de autoria com a
     * regra combinada (automação não transfere posse). O e-mail é trocado pelo login quando o
     * {@code identities.csv} existe.
     */
    public static Map<String, Owner> headOwners(Path repository, Path dataDir) throws IOException {
        Map<String, String> loginByEmail = loginsByEmail(dataDir);
        GitHistoryReader reader = new GitHistoryReader(repository, List.of("*.ts", "*.tsx"));
        List<CommitInfo> commits = reader.readCommits("HEAD");
        String last = commits.isEmpty() ? null : commits.get(commits.size() - 1).sha();
        Map<String, Owner> owners = new HashMap<>();
        OwnershipReplayer replayer = new OwnershipReplayer(
                OwnershipReplayer.automationDoesNotTransfer(OwnershipReplayer.DEFAULT_AUTOMATION_AUTHORS),
                CommitInfo::authorEmail);
        replayer.replay(reader, commits, (commit, state) -> {
            if (!commit.sha().equals(last)) {
                return;
            }
            for (String path : state.paths()) {
                if (!PathFilter.entersDependencyGraph(path)) {
                    continue;
                }
                int lines = state.lineCount(path);
                if (!PathFilter.countsForAuthorship(path)) {
                    owners.put(path, new Owner("", 0, lines, "excluded"));
                    continue;
                }
                Map<String, Integer> byOwner = state.lineCountByOwner(path);
                if (byOwner.isEmpty()) {
                    owners.put(path, new Owner("", 0, lines, "lines"));
                    continue;
                }
                // e-mails diferentes da mesma pessoa (mesmo login) somam as linhas
                Map<String, Integer> byLogin = new HashMap<>();
                byOwner.forEach((email, count) -> byLogin.merge(loginByEmail.getOrDefault(email, email), count, Integer::sum));
                Map.Entry<String, Integer> top = byLogin.entrySet().stream()
                        .min(Map.Entry.<String, Integer>comparingByValue(java.util.Comparator.reverseOrder())
                                .thenComparing(Map.Entry.comparingByKey()))
                        .orElseThrow();
                owners.put(path, new Owner(top.getKey(), lines == 0 ? 0 : (double) top.getValue() / lines, lines, "lines"));
            }
        });
        return owners;
    }

    // ------------------------------------------------------------------ auxiliares

    /** Login do GitHub de cada e-mail de autor, lido de {@code identities.csv} (vazio se não existir). */
    static Map<String, String> loginsByEmail(Path dataDir) throws IOException {
        Map<String, String> loginByEmail = new HashMap<>();
        Path identities = dataDir.resolve("identities.csv");
        if (Files.exists(identities)) {
            try (BufferedReader reader = Files.newBufferedReader(identities, StandardCharsets.UTF_8)) {
                List<String> header = Csv.parse(reader.readLine());
                int email = header.indexOf("email");
                int login = header.indexOf("login");
                String line;
                while ((line = reader.readLine()) != null) {
                    List<String> fields = Csv.parse(line);
                    if (login < fields.size() && !fields.get(login).isBlank()) {
                        loginByEmail.put(fields.get(email), fields.get(login));
                    }
                }
            }
        }
        return loginByEmail;
    }

    private static Integer[] activeIds(boolean[] active) {
        List<Integer> ids = new ArrayList<>();
        for (int v = 0; v < active.length; v++) {
            if (active[v]) {
                ids.add(v);
            }
        }
        return ids.toArray(Integer[]::new);
    }

    /** {@code packages/core/src/x.ts} → {@code packages/core}; {@code script/a.ts} → {@code script}. */
    static String packageOf(String path) {
        if (path == null) {
            return "";
        }
        String[] parts = path.split("/");
        if (parts.length >= 3 && (parts[0].equals("packages") || parts[0].equals("services"))) {
            return parts[0] + "/" + parts[1];
        }
        return parts.length > 1 ? parts[0] : "(raiz)";
    }

    private static String fileName(String path) {
        return path == null ? "" : path.substring(path.lastIndexOf('/') + 1);
    }

    private static void attribute(BufferedWriter out, int id, String title, String type) throws IOException {
        out.write("      <attribute id=\"" + id + "\" title=\"" + title + "\" type=\"" + type + "\"/>\n");
    }

    private static void value(BufferedWriter out, int id, String value) throws IOException {
        out.write("          <attvalue for=\"" + id + "\" value=\"" + escape(value == null ? "" : value) + "\"/>\n");
    }

    static String escape(String text) {
        StringBuilder sb = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '&' -> sb.append("&amp;");
                case '<' -> sb.append("&lt;");
                case '>' -> sb.append("&gt;");
                case '"' -> sb.append("&quot;");
                case '\'' -> sb.append("&apos;");
                default -> {
                    if (c >= 0x20 || c == '\t' || c == '\n' || c == '\r') {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.toString();
    }
}