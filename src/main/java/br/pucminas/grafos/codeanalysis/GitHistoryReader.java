package br.pucminas.grafos.codeanalysis;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Lê o histórico de um repositório git chamando o executável {@code git}.
 *
 * <p>São dois passos:
 *
 * <ol>
 *   <li>{@link #readCommits(String)}: {@code git log --topo-order --reverse} devolve todos os
 *       commits em uma ordem em que cada commit vem depois de todos os seus pais;
 *   <li>{@link #replay(List, Listener)}: para cada commit, o {@code git diff-tree} calcula as
 *       mudanças em relação a <b>cada pai</b> separadamente (um merge tem duas listas). Cada pai é
 *       pedido em uma linha própria ({@code commit pai}), o que evita a ambiguidade do {@code -m}
 *       quando o merge não muda nada em relação a um dos pais.
 * </ol>
 *
 * <p>As mudanças são restritas aos arquivos que casam com os {@code pathspecs} (por exemplo
 * {@code *.ts} e {@code *.tsx}). Renomeações são detectadas com {@code -M}.
 *
 * <p>É necessário ter o {@code git} instalado e no {@code PATH}.
 */
public final class GitHistoryReader {

    /** Recebe cada commit, na ordem, com as mudanças em relação a cada pai. */
    @FunctionalInterface
    public interface Listener {
        /**
         * @param commit           o commit
         * @param changesPerParent uma lista de mudanças por pai, na ordem de {@link CommitInfo#parents()};
         *                         na raiz, uma única lista com tudo o que o commit criou
         */
        void onCommit(CommitInfo commit, List<List<FileChange>> changesPerParent);
    }

    private static final String FIELD_SEPARATOR = "\u001f";

    private final Path repository;
    private final List<String> pathspecs;

    /**
     * @param repository pasta do repositório (de trabalho ou {@code .git}/bare)
     * @param pathspecs  filtros de caminho do git; vazio significa todos os arquivos
     */
    public GitHistoryReader(Path repository, List<String> pathspecs) {
        this.repository = Objects.requireNonNull(repository, "repository");
        this.pathspecs = List.copyOf(Objects.requireNonNull(pathspecs, "pathspecs"));
    }

    /**
     * Lista os commits alcançáveis a partir de {@code revision}, cada um depois dos seus pais. O
     * último da lista é o próprio {@code revision}.
     *
     * @param revision por exemplo {@code HEAD} ou o nome de uma branch
     * @throws IOException se o git falhar
     */
    public List<CommitInfo> readCommits(String revision) throws IOException {
        List<String> command = gitCommand();
        command.addAll(List.of("log", "--topo-order", "--reverse",
                "--format=%H%x1f%P%x1f%an%x1f%ae%x1f%at%x1f%cn%x1f%ce%x1f%ct%x1f%s", revision, "--"));
        Process process = start(command);
        StreamDrainer errors = StreamDrainer.start(process.getErrorStream());
        process.getOutputStream().close();

        List<CommitInfo> commits = new ArrayList<>();
        try (BufferedReader output = reader(process.getInputStream())) {
            String line;
            while ((line = output.readLine()) != null) {
                if (!line.isEmpty()) {
                    commits.add(parseCommitLine(line));
                }
            }
        }
        waitFor(process, errors, "git log");
        return commits;
    }

    /** Lê uma linha no formato {@code sha␟pais␟autor␟email␟data␟committer␟email␟data␟assunto}. */
    static CommitInfo parseCommitLine(String line) {
        String[] fields = line.split(FIELD_SEPARATOR, 9);
        if (fields.length < 9) {
            throw new IllegalStateException("Linha de commit inválida: " + line);
        }
        List<String> parents = fields[1].isBlank() ? List.of() : List.of(fields[1].trim().split(" "));
        return new CommitInfo(fields[0], parents, fields[2], fields[3], Long.parseLong(fields[4]), fields[8],
                fields[5], fields[6], Long.parseLong(fields[7]));
    }

    /**
     * Calcula as mudanças de cada commit, na ordem da lista, e entrega ao {@code listener}.
     *
     * @param commits commits na ordem de {@link #readCommits(String)}
     * @param listener recebe cada commit com as mudanças
     * @throws IOException           se o git falhar
     * @throws IllegalStateException se o git devolver uma quantidade de blocos diferente da pedida
     */
    public void replay(List<CommitInfo> commits, Listener listener) throws IOException {
        Objects.requireNonNull(commits, "commits");
        Objects.requireNonNull(listener, "listener");

        List<String> command = gitCommand();
        command.addAll(List.of("diff-tree", "--stdin", "--always", "--root", "-r", "-M", "-p", "-U0",
                "--full-index", "--no-color", "--no-ext-diff", "--no-textconv",
                "--pretty=tformat:" + DiffParser.BLOCK_MARKER, "--"));
        command.addAll(pathspecs);
        Process process = start(command);
        StreamDrainer errors = StreamDrainer.start(process.getErrorStream());

        Thread feeder = new Thread(() -> feedRequests(process, commits), "git-diff-tree-feeder");
        feeder.setDaemon(true);
        feeder.start();

        BlockCollector collector = new BlockCollector(commits, listener);
        try (BufferedReader output = reader(process.getInputStream())) {
            DiffParser.parse(output, collector::accept);
        } catch (IOException | RuntimeException e) {
            process.destroyForcibly();
            throw e;
        }
        waitFor(process, errors, "git diff-tree");
        try {
            feeder.join();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrompido enquanto enviava os pedidos ao git.", e);
        }
        collector.checkComplete();
    }

    /**
     * Um pedido por pai, no formato {@code commit pai}: no {@code --stdin} do {@code diff-tree}, uma
     * linha com vários commits significa "o primeiro, comparado com os pais que vêm depois". Assim cada
     * pedido mostra o que mudou do pai para o commit. A raiz pede só o próprio commit.
     */
    private static void feedRequests(Process process, List<CommitInfo> commits) {
        try (Writer writer = new BufferedWriter(
                new OutputStreamWriter(process.getOutputStream(), StandardCharsets.UTF_8))) {
            for (CommitInfo commit : commits) {
                if (commit.parents().isEmpty()) {
                    writer.write(commit.sha());
                    writer.write('\n');
                }
                for (String parent : commit.parents()) {
                    writer.write(commit.sha());
                    writer.write(' ');
                    writer.write(parent);
                    writer.write('\n');
                }
            }
        } catch (IOException e) {
            // O git terminou antes de receber tudo; o erro aparece na contagem de blocos.
        }
    }

    /** Junta os blocos de cada commit (um por pai) e chama o listener quando o commit está completo. */
    private static final class BlockCollector {
        private final List<CommitInfo> commits;
        private final Listener listener;
        private int commitIndex;
        private List<List<FileChange>> pending = new ArrayList<>();

        BlockCollector(List<CommitInfo> commits, Listener listener) {
            this.commits = commits;
            this.listener = listener;
        }

        void accept(List<FileChange> block) {
            if (commitIndex >= commits.size()) {
                throw new IllegalStateException("O git devolveu mais blocos do que os pedidos.");
            }
            pending.add(block);
            CommitInfo commit = commits.get(commitIndex);
            int expected = Math.max(1, commit.parents().size());
            if (pending.size() == expected) {
                listener.onCommit(commit, List.copyOf(pending));
                pending = new ArrayList<>();
                commitIndex++;
            }
        }

        void checkComplete() {
            if (commitIndex != commits.size() || !pending.isEmpty()) {
                throw new IllegalStateException("O git devolveu blocos para " + commitIndex + " de "
                        + commits.size() + " commits.");
            }
        }
    }

    private List<String> gitCommand() {
        List<String> command = new ArrayList<>();
        command.add("git");
        command.add("-c");
        command.add("core.quotePath=false");
        command.add("-C");
        command.add(repository.toString());
        command.add("--no-pager");
        return command;
    }

    private static Process start(List<String> command) throws IOException {
        ProcessBuilder builder = new ProcessBuilder(command);
        builder.environment().put("GIT_TERMINAL_PROMPT", "0");
        return builder.start();
    }

    private static BufferedReader reader(InputStream stream) {
        return new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8), 1 << 16);
    }

    private static void waitFor(Process process, StreamDrainer errors, String name) throws IOException {
        try {
            int exit = process.waitFor();
            String stderr = errors.await();
            if (exit != 0) {
                throw new IOException(name + " terminou com código " + exit + ": " + stderr.strip());
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrompido esperando o " + name + ".", e);
        }
    }

    /** Lê a saída de erro em paralelo, para o git não travar com o buffer cheio. */
    static final class StreamDrainer {
        private static final int LIMIT = 64 * 1024;
        private final StringBuilder text = new StringBuilder();
        private final Thread thread;

        private StreamDrainer(InputStream stream) {
            thread = new Thread(() -> {
                try (BufferedReader reader = reader(stream)) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        synchronized (text) {
                            if (text.length() < LIMIT) {
                                text.append(line).append('\n');
                            }
                        }
                    }
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }, "git-stderr");
            thread.setDaemon(true);
        }

        static StreamDrainer start(InputStream stream) {
            StreamDrainer drainer = new StreamDrainer(stream);
            drainer.thread.start();
            return drainer;
        }

        String await() throws InterruptedException {
            thread.join();
            synchronized (text) {
                return text.toString();
            }
        }
    }
}