package br.pucminas.grafos.codeanalysis;

import br.pucminas.grafos.codeanalysis.ImportExtractor.ImportReference;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Linha do tempo das dependências entre arquivos TypeScript ao longo de todo o histórico.
 *
 * <p>O histórico é percorrido com branches e merges, como em {@link OwnershipReplayer}: cada
 * commit parte do estado do primeiro pai, e cada branch tem seu próprio estado. A cada commit:
 *
 * <ol>
 *   <li>os arquivos criados, apagados e renomeados atualizam a lista de arquivos. Cada arquivo tem
 *       um número fixo, que a renomeação mantém;
 *   <li>o conteúdo dos arquivos alterados é lido e o {@link ImportExtractor} relê seus imports;
 *       mudanças em {@code package.json}/{@code tsconfig*.json} refazem a {@link ProjectConfig};
 *   <li>os imports viram arestas pelo {@link ImportResolver}. Quando a lista de arquivos ou a
 *       configuração muda, todos os arquivos são resolvidos de novo, porque o destino de um import
 *       pode mudar sem que o arquivo que importa mude.
 * </ol>
 *
 * <p><b>Origem de uma aresta:</b> o commit (com autor e data) que escreveu o import. Em um merge, uma
 * aresta que veio da branch mantém a origem que tinha lá; só as que surgem na própria resolução do
 * merge têm o merge como origem. O mesmo vale para a remoção de arestas.
 *
 * <p><b>Linha do tempo:</b> os eventos (arquivos e arestas que surgem ou somem) são entregues só
 * para os commits da linha principal (primeiro pai, a partir de {@code revision}). Os commits das
 * branches entram no cálculo, mas aparecem só como origem.
 */
public final class DependencyTimeline {

    /** Arquivos que a linha do tempo acompanha. */
    public static final List<String> PATHSPECS = List.of("*.ts", "*.tsx", "*package.json", "*tsconfig*.json");

    /** Commit que escreveu (ou removeu) um import. */
    public record Origin(String commit, String authorName, String authorEmail, long timestamp) {

        static Origin of(CommitInfo commit) {
            return new Origin(commit.sha(), commit.authorName(), commit.authorEmail(), commit.timestamp());
        }
    }

    /** Tipo de evento de aresta. */
    public enum EdgeEventKind {
        ADDED, REMOVED
    }

    /**
     * Aresta que surgiu ou sumiu na linha principal.
     *
     * @param origin quem escreveu (ou removeu) o import, mesmo que tenha sido em uma branch
     */
    public record EdgeEvent(EdgeEventKind kind, int sourceId, String sourcePath, int targetId, String targetPath,
                            boolean typeOnly, Origin origin) {
    }

    /** Tipo de evento de arquivo. */
    public enum FileEventKind {
        CREATED, RENAMED, DELETED
    }

    /**
     * Arquivo do grafo que surgiu, mudou de caminho ou sumiu na linha principal.
     *
     * @param previousPath caminho anterior, só em {@link FileEventKind#RENAMED}
     */
    public record FileEvent(FileEventKind kind, int fileId, String path, String previousPath) {
    }

    /** Problema que impediu processar parte de um commit. Uma execução correta não tem nenhum. */
    public record Problem(String commit, String path, String message) {
    }

    /** Estado das dependências depois de um commit. */
    public interface View {
        /** Arquivos do grafo. */
        Set<String> graphFiles();

        /** Origem → destino → só de tipo. */
        Map<String, Map<String, Boolean>> edgesByPath();
    }

    /** Recebe cada commit da linha principal, em ordem, com os eventos dele. */
    @FunctionalInterface
    public interface Listener {
        void onMainLineCommit(CommitInfo commit, List<FileEvent> files, List<EdgeEvent> edges, View state);
    }

    private final Path repository;

    public DependencyTimeline(Path repository) {
        this.repository = Objects.requireNonNull(repository, "repository");
    }

    /**
     * Percorre o histórico até {@code revision} e entrega os eventos da linha principal.
     *
     * @return problemas encontrados, vazio se tudo foi processado
     * @throws IOException se o git falhar
     */
    public List<Problem> build(String revision, Listener listener) throws IOException {
        GitHistoryReader reader = new GitHistoryReader(repository, PATHSPECS);
        List<CommitInfo> commits = reader.readCommits(revision);
        try (BlobReader blobs = new BlobReader(repository)) {
            Run run = new Run(commits, blobs, listener);
            try {
                reader.replay(commits, run::onCommit);
            } catch (UncheckedIOException e) {
                throw e.getCause();
            }
            return Collections.unmodifiableList(run.problems);
        }
    }

    // ------------------------------------------------------------------ estado de uma branch

    private record Edge(boolean typeOnly, Origin origin) {
    }

    /** Estado das dependências em um ponto do histórico. */
    private static final class State implements View {
        /** Todos os .ts/.tsx (inclusive testes e .d.ts, que contam para a resolução). */
        final Map<String, Integer> idByPath = new HashMap<>();
        final Map<Integer, String> pathById = new HashMap<>();
        final Map<String, String> blobByPath = new HashMap<>();
        /** Imports dos arquivos do grafo. */
        final Map<Integer, List<ImportReference>> importsById = new HashMap<>();
        final Map<String, String> configs = new HashMap<>();
        ProjectConfig config;
        /** Origem → destino → aresta. */
        final Map<Integer, Map<Integer, Edge>> edges = new HashMap<>();
        /** Arestas removidas e quem as removeu, para atribuir a remoção quando a branch for integrada. */
        final Map<Long, Origin> removed = new HashMap<>();

        State copy() {
            State copy = new State();
            copy.idByPath.putAll(idByPath);
            copy.pathById.putAll(pathById);
            copy.blobByPath.putAll(blobByPath);
            copy.importsById.putAll(importsById);
            copy.configs.putAll(configs);
            copy.config = config;
            edges.forEach((source, targets) -> copy.edges.put(source, new HashMap<>(targets)));
            copy.removed.putAll(removed);
            return copy;
        }

        ProjectConfig config() {
            if (config == null) {
                config = ProjectConfig.from(configs);
            }
            return config;
        }

        Edge edge(int source, int target) {
            Map<Integer, Edge> targets = edges.get(source);
            return targets == null ? null : targets.get(target);
        }

        @Override
        public Set<String> graphFiles() {
            Set<String> files = new TreeSet<>();
            importsById.keySet().forEach(id -> files.add(pathById.get(id)));
            return files;
        }

        @Override
        public Map<String, Map<String, Boolean>> edgesByPath() {
            Map<String, Map<String, Boolean>> result = new TreeMap<>();
            edges.forEach((source, targets) -> {
                if (targets.isEmpty()) {
                    return;
                }
                Map<String, Boolean> byPath = new TreeMap<>();
                targets.forEach((target, edge) -> byPath.put(pathById.get(target), edge.typeOnly()));
                result.put(pathById.get(source), byPath);
            });
            return result;
        }
    }

    private static long key(int source, int target) {
        return ((long) source << 32) | (target & 0xffffffffL);
    }

    private static boolean isTypeScript(String path) {
        return path.endsWith(".ts") || path.endsWith(".tsx");
    }

    // ------------------------------------------------------------------ execução

    private static final class Run {
        private final BlobReader blobs;
        private final Listener listener;
        private final Set<String> mainLine = new HashSet<>();
        private final Map<String, Integer> remainingChildren = new HashMap<>();
        private final Map<String, State> states = new HashMap<>();
        private final List<Problem> problems = new ArrayList<>();
        private int nextFileId;

        Run(List<CommitInfo> commits, BlobReader blobs, Listener listener) {
            this.blobs = blobs;
            this.listener = listener;
            Map<String, CommitInfo> bySha = new HashMap<>();
            for (CommitInfo commit : commits) {
                bySha.put(commit.sha(), commit);
                for (String parent : commit.parents()) {
                    remainingChildren.merge(parent, 1, Integer::sum);
                }
            }
            CommitInfo current = commits.isEmpty() ? null : commits.get(commits.size() - 1);
            while (current != null) {
                mainLine.add(current.sha());
                current = current.parents().isEmpty() ? null : bySha.get(current.parents().get(0));
            }
        }

        void onCommit(CommitInfo commit, List<List<FileChange>> changesPerParent) {
            if (commit.parents().size() > 2) {
                throw new IllegalStateException("Merge com mais de dois pais não é suportado: " + commit.sha());
            }
            State state = commit.parents().isEmpty() ? new State() : take(commit.parents().get(0));
            State second = commit.isMerge() ? states.get(commit.parents().get(1)) : null;
            if (commit.isMerge() && second == null) {
                throw new IllegalStateException("Estado do pai " + commit.parents().get(1) + " indisponível.");
            }

            Step step = new Step(commit, state, second);
            step.apply(changesPerParent.get(0));

            if (commit.isMerge()) {
                release(commit.parents().get(1));
            }
            if (listener != null && mainLine.contains(commit.sha())) {
                listener.onMainLineCommit(commit, step.fileEvents, step.edgeEvents, state);
            }
            if (remainingChildren.getOrDefault(commit.sha(), 0) > 0) {
                states.put(commit.sha(), state);
            }
        }

        private State take(String parent) {
            State state = states.get(parent);
            if (state == null) {
                throw new IllegalStateException("Estado do pai " + parent + " indisponível.");
            }
            int remaining = remainingChildren.merge(parent, -1, Integer::sum);
            if (remaining == 0) {
                states.remove(parent);
                remainingChildren.remove(parent);
                return state;
            }
            return state.copy();
        }

        private void release(String parent) {
            if (remainingChildren.merge(parent, -1, Integer::sum) == 0) {
                states.remove(parent);
                remainingChildren.remove(parent);
            }
        }

        /** Processamento de um commit sobre o estado do primeiro pai. */
        private final class Step {
            final CommitInfo commit;
            final Origin here;
            final State state;
            /** Estado do segundo pai, em merges; {@code null} nos demais commits. */
            final State second;
            final List<FileEvent> fileEvents = new ArrayList<>();
            final List<EdgeEvent> edgeEvents = new ArrayList<>();
            /** Caminhos de arquivos apagados ou renomeados neste commit, para nomear eventos de remoção. */
            final Map<Integer, String> previousPaths = new HashMap<>();
            final Set<Integer> dirty = new HashSet<>();
            boolean structural;
            boolean configChanged;

            Step(CommitInfo commit, State state, State second) {
                this.commit = commit;
                this.here = Origin.of(commit);
                this.state = state;
                this.second = second;
            }

            void apply(List<FileChange> changes) {
                for (FileChange change : changes) {
                    if (change.isDeleted()) {
                        delete(change.oldPath());
                    }
                }
                renameAll(changes);
                for (FileChange change : changes) {
                    if (change.isAdded()) {
                        add(change.newPath(), change.newBlob());
                    } else if (!change.isDeleted() && !change.isRenamed()) {
                        modify(change.newPath(), change.newBlob());
                    }
                }
                readImports();
                if (configChanged) {
                    state.config = null;
                }
                updateEdges();
            }

            private void delete(String path) {
                if (ProjectConfig.isConfigFile(path)) {
                    configChanged |= state.configs.remove(path) != null;
                    return;
                }
                if (!isTypeScript(path)) {
                    return;
                }
                Integer id = state.idByPath.remove(path);
                if (id == null) {
                    problems.add(new Problem(commit.sha(), path, "Arquivo apagado era desconhecido."));
                    return;
                }
                structural = true;
                state.pathById.remove(id);
                state.blobByPath.remove(path);
                previousPaths.put(id, path);
                if (state.importsById.remove(id) != null) {
                    fileEvents.add(new FileEvent(FileEventKind.DELETED, id, path, null));
                }
            }

            /** Renomeações em duas fases, para trocas como a→b e b→a no mesmo commit. */
            private void renameAll(List<FileChange> changes) {
                Map<FileChange, Integer> moving = new LinkedHashMap<>();
                Map<FileChange, String> movingBlobs = new HashMap<>();
                for (FileChange change : changes) {
                    if (!change.isRenamed()) {
                        continue;
                    }
                    String from = change.oldPath();
                    if (ProjectConfig.isConfigFile(from) || ProjectConfig.isConfigFile(change.newPath())) {
                        String content = state.configs.remove(from);
                        if (change.newBlob() != null && ProjectConfig.isConfigFile(change.newPath())) {
                            content = read(change.newBlob(), change.newPath());
                        }
                        if (content != null && ProjectConfig.isConfigFile(change.newPath())) {
                            state.configs.put(change.newPath(), content);
                        }
                        configChanged = true;
                        continue;
                    }
                    if (!isTypeScript(from)) {
                        continue;
                    }
                    Integer id = state.idByPath.remove(from);
                    if (id == null) {
                        problems.add(new Problem(commit.sha(), from, "Origem da renomeação desconhecida."));
                        continue;
                    }
                    structural = true;
                    state.pathById.remove(id);
                    previousPaths.put(id, from);
                    movingBlobs.put(change, state.blobByPath.remove(from));
                    moving.put(change, id);
                }
                for (Map.Entry<FileChange, Integer> entry : moving.entrySet()) {
                    FileChange change = entry.getKey();
                    int id = entry.getValue();
                    String to = change.newPath();
                    if (!isTypeScript(to)) {
                        if (state.importsById.remove(id) != null) {
                            fileEvents.add(new FileEvent(FileEventKind.DELETED, id, change.oldPath(), null));
                        }
                        continue;
                    }
                    state.idByPath.put(to, id);
                    state.pathById.put(id, to);
                    String blob = change.newBlob() != null ? change.newBlob() : movingBlobs.get(change);
                    if (blob != null) {
                        state.blobByPath.put(to, blob);
                    }
                    boolean wasInGraph = state.importsById.containsKey(id);
                    boolean isInGraph = PathFilter.entersDependencyGraph(to);
                    if (wasInGraph && isInGraph) {
                        fileEvents.add(new FileEvent(FileEventKind.RENAMED, id, to, change.oldPath()));
                        if (change.newBlob() != null) {
                            dirty.add(id);
                        }
                    } else if (wasInGraph) {
                        state.importsById.remove(id);
                        fileEvents.add(new FileEvent(FileEventKind.DELETED, id, change.oldPath(), null));
                    } else if (isInGraph) {
                        fileEvents.add(new FileEvent(FileEventKind.CREATED, id, to, null));
                        dirty.add(id);
                    }
                }
            }

            private void add(String path, String blob) {
                if (ProjectConfig.isConfigFile(path)) {
                    state.configs.put(path, blob == null ? "" : read(blob, path));
                    configChanged = true;
                    return;
                }
                if (!isTypeScript(path)) {
                    return;
                }
                structural = true;
                Integer existing = state.idByPath.get(path);
                if (existing != null) {
                    // criado de novo por cima: o anterior deixa de existir
                    delete(path);
                }
                // Em um merge, o arquivo que veio da branch mantém o número que recebeu lá.
                Integer secondId = second == null ? null : second.idByPath.get(path);
                int id = secondId != null && !state.pathById.containsKey(secondId) ? secondId : nextFileId++;
                state.idByPath.put(path, id);
                state.pathById.put(id, path);
                if (blob != null) {
                    state.blobByPath.put(path, blob);
                }
                if (PathFilter.entersDependencyGraph(path)) {
                    fileEvents.add(new FileEvent(FileEventKind.CREATED, id, path, null));
                    dirty.add(id);
                }
            }

            private void modify(String path, String blob) {
                if (blob == null) {
                    return; // só mudou a permissão
                }
                if (ProjectConfig.isConfigFile(path)) {
                    state.configs.put(path, read(blob, path));
                    configChanged = true;
                    return;
                }
                if (!isTypeScript(path)) {
                    return;
                }
                Integer id = state.idByPath.get(path);
                if (id == null) {
                    problems.add(new Problem(commit.sha(), path, "Arquivo alterado era desconhecido."));
                    add(path, blob);
                    return;
                }
                state.blobByPath.put(path, blob);
                if (PathFilter.entersDependencyGraph(path)) {
                    dirty.add(id);
                }
            }

            private void readImports() {
                for (int id : dirty) {
                    String path = state.pathById.get(id);
                    String blob = path == null ? null : state.blobByPath.get(path);
                    if (blob == null) {
                        problems.add(new Problem(commit.sha(), path, "Conteúdo do arquivo indisponível."));
                        state.importsById.put(id, List.of());
                        continue;
                    }
                    state.importsById.put(id, ImportExtractor.extractDistinct(read(blob, path)));
                }
            }

            private String read(String blob, String path) {
                try {
                    return blobs.read(blob);
                } catch (IOException e) {
                    throw new UncheckedIOException("Falha ao ler " + path + " em " + commit.sha(), e);
                }
            }

            /** Recalcula as arestas afetadas e registra os eventos. */
            private void updateEdges() {
                Set<Integer> sources = new HashSet<>();
                if (structural || configChanged) {
                    sources.addAll(state.importsById.keySet());
                } else {
                    sources.addAll(dirty);
                }
                // arquivos que saíram do grafo perdem todas as arestas de saída
                for (Integer source : new ArrayList<>(state.edges.keySet())) {
                    if (!state.importsById.containsKey(source)) {
                        Map<Integer, Edge> old = state.edges.remove(source);
                        old.forEach((target, edge) -> removed(source, target, edge));
                    }
                }
                if (sources.isEmpty()) {
                    return;
                }
                DependencyEdges calculator = new DependencyEdges(
                        new ImportResolver(state.config(), state.idByPath::containsKey));
                for (int source : sources) {
                    String path = state.pathById.get(source);
                    Map<Integer, Edge> old = state.edges.getOrDefault(source, Map.of());
                    Map<Integer, Edge> updated = new HashMap<>();
                    for (Map.Entry<String, Boolean> target : calculator.outgoing(path, state.importsById.get(source)).entrySet()) {
                        Integer targetId = state.idByPath.get(target.getKey());
                        if (targetId == null) {
                            continue;
                        }
                        boolean typeOnly = target.getValue();
                        Edge previous = old.get(targetId);
                        if (previous != null && previous.typeOnly() == typeOnly) {
                            updated.put(targetId, previous);
                            continue;
                        }
                        if (previous != null) {
                            removed(source, targetId, previous); // mudou entre "só de tipo" e execução
                        }
                        Edge edge = new Edge(typeOnly, additionOrigin(source, targetId, typeOnly));
                        updated.put(targetId, edge);
                        state.removed.remove(key(source, targetId));
                        edgeEvents.add(new EdgeEvent(EdgeEventKind.ADDED, source, path, targetId,
                                state.pathById.get(targetId), typeOnly, edge.origin()));
                    }
                    for (Map.Entry<Integer, Edge> entry : old.entrySet()) {
                        if (!updated.containsKey(entry.getKey())) {
                            removed(source, entry.getKey(), entry.getValue());
                        }
                    }
                    if (updated.isEmpty()) {
                        state.edges.remove(source);
                    } else {
                        state.edges.put(source, updated);
                    }
                }
            }

            private void removed(int source, int target, Edge edge) {
                Origin origin = removalOrigin(source, target);
                state.removed.put(key(source, target), origin);
                edgeEvents.add(new EdgeEvent(EdgeEventKind.REMOVED, source, pathOf(source), target, pathOf(target),
                        edge.typeOnly(), origin));
            }

            private String pathOf(int id) {
                String path = state.pathById.get(id);
                return path != null ? path : previousPaths.get(id);
            }

            /** Em merges, a aresta que já existia na branch mantém a origem de lá. */
            private Origin additionOrigin(int source, int target, boolean typeOnly) {
                if (second != null) {
                    Edge fromBranch = second.edge(source, target);
                    if (fromBranch != null && fromBranch.typeOnly() == typeOnly) {
                        return fromBranch.origin();
                    }
                }
                return here;
            }

            /** Em merges, a remoção feita na branch mantém a origem de lá. */
            private Origin removalOrigin(int source, int target) {
                if (second != null && second.edge(source, target) == null) {
                    Origin fromBranch = second.removed.get(key(source, target));
                    if (fromBranch != null) {
                        return fromBranch;
                    }
                }
                return here;
            }
        }
    }
}
