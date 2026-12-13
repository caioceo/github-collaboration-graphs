package br.pucminas.grafos.codeanalysis;

import br.pucminas.grafos.codeanalysis.GephiExport.Spell;
import br.pucminas.grafos.codeanalysis.OwnershipReplayer.ReplayError;
import br.pucminas.grafos.codeanalysis.TimelineCsvReader.FileRow;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Grafo de autoria ao longo do histórico, para o Gephi ({@code authorship-dynamic.gexf}).
 *
 * <ul>
 *   <li>Vértices: os arquivos do grafo de código (mesmos ids, então uma renomeação mantém o nó) e os
 *       usuários (login do GitHub, ou o e-mail quando não há login).
 *   <li>Aresta arquivo → usuário enquanto o usuário for dono de pelo menos uma linha do arquivo. O
 *       peso ({@code weight}) é dinâmico: quantas linhas ele possui em cada momento.
 *   <li>Atributo dinâmico {@code lines} do arquivo: total de linhas. A parcela de um dono é
 *       {@code weight / lines}.
 * </ul>
 *
 * <p>Os momentos são os commits da linha principal (primeiro pai a partir do HEAD), na hora em que
 * entraram nela, a mesma régua do grafo de código. Todos os donos e todas as mudanças são mantidos.
 *
 * <p>Regras da autoria: commits de automação não transferem linhas; arquivos que não contam para a
 * autoria (gerados, {@code models-snapshot.ts}) aparecem sem arestas. Dois e-mails com o mesmo login
 * viram um único usuário.
 */
public final class AuthorshipExport {

    /**
     * @param files          arquivos (nós) no histórico
     * @param users          usuários que foram donos de alguma linha
     * @param edges          pares arquivo → usuário que existiram em algum momento
     * @param changes        mudanças de peso registradas
     * @param mainCommits    commits da linha principal reproduzidos
     * @param unmatchedPaths caminhos com autoria sem arquivo correspondente no grafo de código (deve ser 0)
     * @param errors         erros do replay de autoria (deve ser vazio)
     */
    public record Result(int files, int users, int edges, long changes, int mainCommits, int unmatchedPaths,
                         List<ReplayError> errors) {
    }

    /** Valor de uma aresta a partir de um momento. */
    record Change(String time, int lines) {
    }

    private AuthorshipExport() {
    }

    public static Result run(Path repository, Path dataDir, Path output) throws Exception {
        Map<String, String> loginByEmail = GephiExport.loginsByEmail(dataDir);

        // eventos de arquivos do grafo de código, por commit da linha principal
        Map<String, List<FileRow>> fileEvents = new HashMap<>();
        TimelineCsvReader.read(dataDir, (commit, files, edges) -> {
            if (!files.isEmpty()) {
                fileEvents.put(commit.commit(), files);
            }
        });

        GitHistoryReader reader = new GitHistoryReader(repository, List.of("*.ts", "*.tsx"));
        List<CommitInfo> commits = reader.readCommits("HEAD");
        Set<String> mainLine = mainLine(commits);

        State state = new State(loginByEmail);
        OwnershipReplayer replayer = new OwnershipReplayer(
                OwnershipReplayer.automationDoesNotTransfer(OwnershipReplayer.DEFAULT_AUTOMATION_AUTHORS),
                CommitInfo::authorEmail);
        List<ReplayError> errors = replayer.replay(reader, commits, new OwnershipReplayer.Listener() {
            @Override
            public void afterCommit(CommitInfo commit, LineOwnershipTracker tracker) {
                throw new IllegalStateException("as mudanças do commit são necessárias");
            }

            @Override
            public void afterCommit(CommitInfo commit, LineOwnershipTracker tracker, List<FileChange> changes) {
                if (mainLine.contains(commit.sha())) {
                    state.onMainCommit(commit, tracker, changes, fileEvents.getOrDefault(commit.sha(), List.of()));
                }
            }
        });

        Files.createDirectories(output);
        int[] counts = write(state, output.resolve("authorship-dynamic.gexf"));
        return new Result(counts[0], counts[1], counts[2], state.changes, state.mainCommits,
                state.unmatched.size(), errors);
    }

    /** Commits da linha principal: o HEAD e, recursivamente, o primeiro pai. */
    static Set<String> mainLine(List<CommitInfo> commits) {
        Map<String, CommitInfo> bySha = new HashMap<>();
        for (CommitInfo commit : commits) {
            bySha.put(commit.sha(), commit);
        }
        Set<String> main = new HashSet<>();
        CommitInfo current = commits.isEmpty() ? null : commits.get(commits.size() - 1);
        while (current != null && main.add(current.sha())) {
            current = current.parents().isEmpty() ? null : bySha.get(current.parents().get(0));
        }
        return main;
    }

    // ------------------------------------------------------------------ reprodução

    static final class State {
        final Map<String, String> loginByEmail;
        final Map<String, Integer> idByPath = new HashMap<>();
        final Map<Integer, String> pathById = new TreeMap<>();
        final Map<Integer, List<Spell>> fileSpells = new TreeMap<>();
        final Map<Integer, String> fileOpen = new HashMap<>();
        final Map<Integer, List<Change>> fileLines = new HashMap<>();
        /** Donos atuais de cada arquivo: usuário → linhas. */
        final Map<Integer, Map<String, Integer>> current = new HashMap<>();
        /** Histórico de cada aresta (arquivo, usuário). */
        final Map<Integer, Map<String, List<Change>>> history = new TreeMap<>();
        final Set<String> unmatched = new LinkedHashSet<>();
        String lastTime = "";
        long changes;
        int mainCommits;

        State(Map<String, String> loginByEmail) {
            this.loginByEmail = loginByEmail;
        }

        void onMainCommit(CommitInfo commit, LineOwnershipTracker tracker, List<FileChange> changesFromParent,
                          List<FileRow> files) {
            mainCommits++;
            // a hora de entrada na linha principal; nunca volta no tempo
            String time = Instant.ofEpochSecond(commit.committerTimestamp()).toString();
            if (time.compareTo(lastTime) < 0) {
                time = lastTime;
            }
            lastTime = time;

            Set<Integer> touched = new HashSet<>();
            for (FileRow file : files) {
                int id = file.fileId();
                switch (file.event()) {
                    case "CREATED" -> {
                        idByPath.put(file.path(), id);
                        pathById.put(id, file.path());
                        fileOpen.put(id, time);
                        touched.add(id);
                    }
                    case "RENAMED" -> {
                        if (file.previousPath() != null && idByPath.get(file.previousPath()) == id) {
                            idByPath.remove(file.previousPath());
                        }
                        idByPath.put(file.path(), id);
                        pathById.put(id, file.path());
                        touched.add(id);
                    }
                    case "DELETED" -> {
                        idByPath.remove(file.path(), id);
                        String start = fileOpen.remove(id);
                        if (start != null) {
                            fileSpells.computeIfAbsent(id, k -> new ArrayList<>()).add(new Spell(start, time, false));
                        }
                        update(id, Map.of(), 0, time);
                    }
                    default -> throw new IllegalStateException("Evento de arquivo desconhecido: " + file.event());
                }
            }

            Set<String> paths = new LinkedHashSet<>();
            for (FileChange change : changesFromParent) {
                if (change.newPath() != null) {
                    paths.add(change.newPath());
                }
            }
            for (String path : paths) {
                if (!PathFilter.entersDependencyGraph(path)) {
                    continue;
                }
                Integer id = idByPath.get(path);
                if (id == null) {
                    unmatched.add(path);
                    continue;
                }
                touched.add(id);
            }
            for (int id : touched) {
                String path = pathById.get(id);
                if (path == null || !fileOpen.containsKey(id) || !tracker.contains(path)) {
                    continue;
                }
                Map<String, Integer> owners = new HashMap<>();
                if (PathFilter.countsForAuthorship(path)) {
                    tracker.lineCountByOwner(path).forEach((email, lines) ->
                            owners.merge(loginByEmail.getOrDefault(email, email), lines, Integer::sum));
                }
                update(id, owners, tracker.lineCount(path), time);
            }
        }

        /** Registra os donos de um arquivo a partir de {@code time}, só o que mudou. */
        void update(int id, Map<String, Integer> owners, int totalLines, String time) {
            List<Change> lines = fileLines.computeIfAbsent(id, k -> new ArrayList<>());
            if (lines.isEmpty() || lines.get(lines.size() - 1).lines() != totalLines) {
                put(lines, new Change(time, totalLines));
            }
            Map<String, Integer> before = current.computeIfAbsent(id, k -> new HashMap<>());
            Map<String, List<Change>> edges = history.computeIfAbsent(id, k -> new TreeMap<>());
            Set<String> users = new HashSet<>(before.keySet());
            users.addAll(owners.keySet());
            for (String user : users) {
                int old = before.getOrDefault(user, 0);
                int now = owners.getOrDefault(user, 0);
                if (old == now) {
                    continue;
                }
                put(edges.computeIfAbsent(user, k -> new ArrayList<>()), new Change(time, now));
                changes++;
                if (now == 0) {
                    before.remove(user);
                } else {
                    before.put(user, now);
                }
            }
        }

        /** Acrescenta um valor; dois valores no mesmo instante ficam só com o último. */
        private static void put(List<Change> list, Change change) {
            if (!list.isEmpty() && list.get(list.size() - 1).time().equals(change.time())) {
                list.set(list.size() - 1, change);
            } else {
                list.add(change);
            }
        }
    }

    // ------------------------------------------------------------------ escrita

    /** Intervalos em que a aresta existiu (peso maior que 0) e o peso em cada um. */
    static List<Spell> presence(List<Change> changes) {
        List<Spell> result = new ArrayList<>();
        String open = null;
        for (Change change : changes) {
            if (change.lines() > 0 && open == null) {
                open = change.time();
            } else if (change.lines() == 0 && open != null) {
                result.add(new Spell(open, change.time(), false));
                open = null;
            }
        }
        if (open != null) {
            result.add(new Spell(open, null, false));
        }
        return GephiExport.presenceIntervals(result);
    }

    /** Valores com intervalos sem sobreposição (o anterior termina 1 s antes do seguinte). */
    static List<String[]> values(List<Change> changes) {
        List<String[]> result = new ArrayList<>();
        for (int i = 0; i < changes.size(); i++) {
            Change change = changes.get(i);
            if (change.lines() == 0) {
                continue;
            }
            String end = null;
            if (i + 1 < changes.size()) {
                end = Instant.parse(changes.get(i + 1).time()).minusSeconds(1).toString();
                if (end.compareTo(change.time()) < 0) {
                    continue; // durou menos de 1 s
                }
            }
            result.add(new String[] {String.valueOf(change.lines()), change.time(), end});
        }
        return result;
    }

    private static int[] write(State state, Path file) throws IOException {
        // fecha os arquivos que existem no fim
        state.fileOpen.forEach((id, start) ->
                state.fileSpells.computeIfAbsent(id, k -> new ArrayList<>()).add(new Spell(start, null, false)));

        Map<String, List<Spell>> userSpells = new TreeMap<>();
        int edgeCount = 0;
        for (Map<String, List<Change>> edges : state.history.values()) {
            for (Map.Entry<String, List<Change>> entry : edges.entrySet()) {
                List<Spell> spells = presence(entry.getValue());
                if (!spells.isEmpty()) {
                    userSpells.computeIfAbsent(entry.getKey(), k -> new ArrayList<>()).addAll(spells);
                }
            }
        }

        try (BufferedWriter out = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
            out.write("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
            out.write("<gexf xmlns=\"http://gexf.net/1.3\" version=\"1.3\">\n");
            out.write("  <meta><creator>github-collaboration-graphs</creator><description>Autoria das linhas dos arquivos ao longo do histórico</description></meta>\n");
            out.write("  <graph mode=\"dynamic\" defaultedgetype=\"directed\" timeformat=\"datetime\" timerepresentation=\"interval\">\n");
            out.write("    <attributes class=\"node\" mode=\"static\">\n");
            out.write("      <attribute id=\"0\" title=\"kind\" type=\"string\"/>\n");
            out.write("      <attribute id=\"1\" title=\"path\" type=\"string\"/>\n");
            out.write("      <attribute id=\"2\" title=\"package\" type=\"string\"/>\n");
            out.write("      <attribute id=\"3\" title=\"authorship\" type=\"string\"/>\n");
            out.write("    </attributes>\n");
            out.write("    <attributes class=\"node\" mode=\"dynamic\">\n");
            out.write("      <attribute id=\"4\" title=\"lines\" type=\"integer\"/>\n");
            out.write("    </attributes>\n");
            out.write("    <attributes class=\"edge\" mode=\"dynamic\">\n");
            out.write("      <attribute id=\"weight\" title=\"Weight\" type=\"float\"/>\n");
            out.write("    </attributes>\n");

            out.write("    <nodes>\n");
            for (Map.Entry<Integer, List<Spell>> entry : state.fileSpells.entrySet()) {
                int id = entry.getKey();
                String path = state.pathById.get(id);
                out.write("      <node id=\"f" + id + "\" label=\"" + GephiExport.escape(path.substring(path.lastIndexOf('/') + 1)) + "\">\n");
                out.write("        <attvalues>\n");
                attvalue(out, "0", "file", null, null);
                attvalue(out, "1", path, null, null);
                attvalue(out, "2", GephiExport.packageOf(path), null, null);
                attvalue(out, "3", PathFilter.countsForAuthorship(path) ? "lines" : "excluded", null, null);
                for (String[] value : values(state.fileLines.getOrDefault(id, List.of()))) {
                    attvalue(out, "4", value[0], value[1], value[2]);
                }
                out.write("        </attvalues>\n");
                spells(out, GephiExport.presenceIntervals(entry.getValue()));
                out.write("      </node>\n");
            }
            for (Map.Entry<String, List<Spell>> entry : userSpells.entrySet()) {
                out.write("      <node id=\"u:" + GephiExport.escape(entry.getKey()) + "\" label=\""
                        + GephiExport.escape(entry.getKey()) + "\">\n");
                out.write("        <attvalues>\n");
                attvalue(out, "0", "user", null, null);
                out.write("        </attvalues>\n");
                spells(out, GephiExport.presenceIntervals(entry.getValue()));
                out.write("      </node>\n");
            }
            out.write("    </nodes>\n");

            out.write("    <edges>\n");
            for (Map.Entry<Integer, Map<String, List<Change>>> owned : state.history.entrySet()) {
                for (Map.Entry<String, List<Change>> entry : owned.getValue().entrySet()) {
                    List<Spell> spells = presence(entry.getValue());
                    if (spells.isEmpty()) {
                        continue;
                    }
                    out.write("      <edge id=\"" + edgeCount++ + "\" source=\"f" + owned.getKey() + "\" target=\"u:"
                            + GephiExport.escape(entry.getKey()) + "\">\n");
                    out.write("        <attvalues>\n");
                    for (String[] value : values(entry.getValue())) {
                        attvalue(out, "weight", value[0], value[1], value[2]);
                    }
                    out.write("        </attvalues>\n");
                    spells(out, spells);
                    out.write("      </edge>\n");
                }
            }
            out.write("    </edges>\n");
            out.write("  </graph>\n");
            out.write("</gexf>\n");
        } catch (UncheckedIOException e) {
            throw e.getCause();
        }
        return new int[] {state.fileSpells.size(), userSpells.size(), edgeCount};
    }

    private static void attvalue(BufferedWriter out, String id, String value, String start, String end) throws IOException {
        out.write("          <attvalue for=\"" + id + "\" value=\"" + GephiExport.escape(value) + "\""
                + (start == null ? "" : " start=\"" + start + "\"")
                + (end == null ? "" : " end=\"" + end + "\"") + "/>\n");
    }

    private static void spells(BufferedWriter out, List<Spell> spells) throws IOException {
        out.write("        <spells>\n");
        for (Spell spell : spells) {
            out.write("          <spell start=\"" + spell.start() + "\"" + (spell.end() == null ? "" : " end=\"" + spell.end() + "\"") + "/>\n");
        }
        out.write("        </spells>\n");
    }
}
