package br.pucminas.grafos.codeanalysis;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Lê os CSV da linha do tempo ({@code code-commits.csv}, {@code code-files.csv} e
 * {@code code-edges.csv}) commit a commit, na ordem da linha principal.
 *
 * <p>Os três arquivos são escritos na mesma ordem pelo {@code CodeTimelineMain}, então a leitura é
 * feita em paralelo, sem carregar os arquivos inteiros na memória.
 */
public final class TimelineCsvReader {

    /** Commit da linha principal que mudou o grafo. */
    public record CommitRow(int index, String commit, String time, String prNumber, String integratorName,
                            String integratorEmail) {
    }

    /** Arquivo criado ({@code CREATED}), renomeado ({@code RENAMED}) ou apagado ({@code DELETED}). */
    public record FileRow(String event, int fileId, String path, String previousPath) {
    }

    /**
     * Aresta criada ({@code ADDED}) ou removida ({@code REMOVED}), com a origem.
     *
     * @param originLogin login do GitHub de quem escreveu o import (coluna acrescentada pelo
     *                    {@code IdentityMain}); vazio se a coluna não existir ou se não houver conta
     */
    public record EdgeRow(String event, int sourceId, String sourcePath, int targetId, String targetPath,
                          boolean typeOnly, String originCommit, String originTime, String originName,
                          String originEmail, String originLogin) {

        public long key() {
            return ((long) sourceId << 32) | (targetId & 0xffffffffL);
        }
    }

    /** Recebe cada commit com seus eventos. */
    @FunctionalInterface
    public interface Listener {
        void onCommit(CommitRow commit, List<FileRow> files, List<EdgeRow> edges) throws Exception;
    }

    private TimelineCsvReader() {
    }

    /** Maior {@code file_id} do {@code code-files.csv} (para dimensionar os grafos). */
    public static int maxFileId(Path dir) throws IOException {
        int max = -1;
        try (Table files = new Table(dir.resolve("code-files.csv"))) {
            List<String> row;
            while ((row = files.next()) != null) {
                max = Math.max(max, Integer.parseInt(files.get(row, "file_id")));
            }
        }
        return max;
    }

    /** Percorre os commits em ordem. */
    public static void read(Path dir, Listener listener) throws Exception {
        try (Table commits = new Table(dir.resolve("code-commits.csv"));
             Table files = new Table(dir.resolve("code-files.csv"));
             Table edges = new Table(dir.resolve("code-edges.csv"))) {
            List<String> fileRow = files.next();
            List<String> edgeRow = edges.next();
            List<String> row;
            while ((row = commits.next()) != null) {
                CommitRow commit = new CommitRow(Integer.parseInt(commits.get(row, "commit_index")),
                        commits.get(row, "integration_commit"), commits.get(row, "integration_time"),
                        commits.get(row, "pr_number"), commits.get(row, "integrator_name"),
                        commits.get(row, "integrator_email"));
                List<FileRow> fileRows = new ArrayList<>();
                while (fileRow != null && files.get(fileRow, "integration_commit").equals(commit.commit())) {
                    fileRows.add(new FileRow(files.get(fileRow, "event"), Integer.parseInt(files.get(fileRow, "file_id")),
                            files.get(fileRow, "path"), files.get(fileRow, "previous_path")));
                    fileRow = files.next();
                }
                List<EdgeRow> edgeRows = new ArrayList<>();
                while (edgeRow != null && edges.get(edgeRow, "integration_commit").equals(commit.commit())) {
                    edgeRows.add(new EdgeRow(edges.get(edgeRow, "event"),
                            Integer.parseInt(edges.get(edgeRow, "source_id")), edges.get(edgeRow, "source_path"),
                            Integer.parseInt(edges.get(edgeRow, "target_id")), edges.get(edgeRow, "target_path"),
                            Boolean.parseBoolean(edges.get(edgeRow, "type_only")),
                            edges.get(edgeRow, "origin_commit"), edges.get(edgeRow, "origin_time"),
                            edges.get(edgeRow, "origin_author_name"), edges.get(edgeRow, "origin_author_email"),
                            edges.getOptional(edgeRow, "origin_login")));
                    edgeRow = edges.next();
                }
                listener.onCommit(commit, fileRows, edgeRows);
            }
            if (fileRow != null || edgeRow != null) {
                throw new IllegalStateException("Há eventos de commits que não estão no code-commits.csv.");
            }
        }
    }

    /** Um CSV com cabeçalho, lido linha a linha. */
    private static final class Table implements AutoCloseable {
        private final BufferedReader reader;
        private final Map<String, Integer> columns = new HashMap<>();
        private final Path path;

        Table(Path path) throws IOException {
            this.path = path;
            this.reader = Files.newBufferedReader(path, StandardCharsets.UTF_8);
            String header = reader.readLine();
            if (header == null) {
                throw new IOException("Arquivo vazio: " + path);
            }
            List<String> names = Csv.parse(header);
            for (int i = 0; i < names.size(); i++) {
                columns.put(names.get(i), i);
            }
        }

        List<String> next() throws IOException {
            String line = reader.readLine();
            while (line != null && line.isEmpty()) {
                line = reader.readLine();
            }
            return line == null ? null : Csv.parse(line);
        }

        String get(List<String> row, String column) {
            Integer index = columns.get(column);
            if (index == null) {
                throw new IllegalStateException("Coluna " + column + " não existe em " + path);
            }
            return index < row.size() ? row.get(index) : "";
        }

        /** Como {@link #get}, mas devolve vazio se a coluna não existir. */
        String getOptional(List<String> row, String column) {
            Integer index = columns.get(column);
            return index == null || index >= row.size() ? "" : row.get(index);
        }

        @Override
        public void close() throws IOException {
            reader.close();
        }
    }
}