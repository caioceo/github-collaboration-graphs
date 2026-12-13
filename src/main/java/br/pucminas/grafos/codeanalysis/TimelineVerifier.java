package br.pucminas.grafos.codeanalysis;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Confere o estado da {@link DependencyTimeline} em um commit contra um cálculo feito do zero.
 *
 * <p>O cálculo do zero lê todos os arquivos daquele commit ({@code git ls-tree} e
 * {@code git cat-file}), monta a {@link ProjectConfig}, extrai e resolve os imports de todos os
 * arquivos do grafo. Ele não depende de nada do histórico, então qualquer erro na atualização
 * incremental (renomeações, merges, quando resolver de novo) aparece como diferença.
 */
public final class TimelineVerifier {

    /**
     * Diferenças encontradas em um commit.
     *
     * @param missingFiles arquivos que deveriam estar no grafo e não estão
     * @param extraFiles   arquivos no grafo que não deveriam estar
     * @param missingEdges arestas ({@code origem -> destino}) que faltam
     * @param extraEdges   arestas que sobram
     * @param typeMismatch arestas com "só de tipo" diferente
     */
    public record Result(String commit, int expectedFiles, int expectedEdges, List<String> missingFiles,
                         List<String> extraFiles, List<String> missingEdges, List<String> extraEdges,
                         List<String> typeMismatch) {

        public boolean matches() {
            return missingFiles.isEmpty() && extraFiles.isEmpty() && missingEdges.isEmpty()
                    && extraEdges.isEmpty() && typeMismatch.isEmpty();
        }
    }

    private final Path repository;
    private final BlobReader blobs;

    /** @param blobs leitor de conteúdo do mesmo repositório (não é fechado por esta classe) */
    public TimelineVerifier(Path repository, BlobReader blobs) {
        this.repository = Objects.requireNonNull(repository, "repository");
        this.blobs = Objects.requireNonNull(blobs, "blobs");
    }

    /** Compara o estado da linha do tempo depois de {@code commit} com o cálculo do zero. */
    public Result verify(String commit, DependencyTimeline.View state) throws IOException {
        Map<String, Map<String, Boolean>> expected = computeFromScratch(commit);
        Map<String, Map<String, Boolean>> actual = state.edgesByPath();
        Set<String> expectedFiles = expected.keySet();
        Set<String> actualFiles = state.graphFiles();

        List<String> missingFiles = difference(expectedFiles, actualFiles);
        List<String> extraFiles = difference(actualFiles, expectedFiles);
        List<String> missingEdges = new ArrayList<>();
        List<String> extraEdges = new ArrayList<>();
        List<String> typeMismatch = new ArrayList<>();
        int expectedEdges = 0;
        Set<String> sources = new TreeSet<>(expected.keySet());
        sources.addAll(actual.keySet());
        for (String source : sources) {
            Map<String, Boolean> want = expected.getOrDefault(source, Map.of());
            Map<String, Boolean> have = actual.getOrDefault(source, Map.of());
            expectedEdges += want.size();
            for (Map.Entry<String, Boolean> edge : want.entrySet()) {
                Boolean typeOnly = have.get(edge.getKey());
                if (typeOnly == null) {
                    missingEdges.add(source + " -> " + edge.getKey());
                } else if (!typeOnly.equals(edge.getValue())) {
                    typeMismatch.add(source + " -> " + edge.getKey());
                }
            }
            for (String target : have.keySet()) {
                if (!want.containsKey(target)) {
                    extraEdges.add(source + " -> " + target);
                }
            }
        }
        return new Result(commit, expectedFiles.size(), expectedEdges, missingFiles, extraFiles,
                missingEdges, extraEdges, typeMismatch);
    }

    /** Arquivo do grafo → (destino → só de tipo), calculado só com os arquivos do commit. */
    Map<String, Map<String, Boolean>> computeFromScratch(String commit) throws IOException {
        Map<String, String> typeScriptBlobs = new TreeMap<>();
        Map<String, String> configs = new HashMap<>();
        for (String[] entry : listTree(commit)) {
            String blob = entry[0];
            String path = entry[1];
            if (path.endsWith(".ts") || path.endsWith(".tsx")) {
                typeScriptBlobs.put(path, blob);
            } else if (ProjectConfig.isConfigFile(path)) {
                configs.put(path, blobs.read(blob));
            }
        }
        Set<String> existing = new HashSet<>(typeScriptBlobs.keySet());
        DependencyEdges calculator = new DependencyEdges(
                new ImportResolver(ProjectConfig.from(configs), existing::contains));
        Map<String, Map<String, Boolean>> edges = new TreeMap<>();
        for (Map.Entry<String, String> file : typeScriptBlobs.entrySet()) {
            String path = file.getKey();
            if (!PathFilter.entersDependencyGraph(path)) {
                continue;
            }
            String source = blobs.read(file.getValue());
            edges.put(path, new TreeMap<>(calculator.outgoing(path, ImportExtractor.extractDistinct(source))));
        }
        return edges;
    }

    /** {@code git ls-tree -r -z}: pares (blob, caminho) dos arquivos do commit. */
    private List<String[]> listTree(String commit) throws IOException {
        ProcessBuilder builder = new ProcessBuilder("git", "-C", repository.toString(), "ls-tree", "-r", "-z", commit);
        builder.environment().put("GIT_TERMINAL_PROMPT", "0");
        Process process = builder.start();
        GitHistoryReader.StreamDrainer errors = GitHistoryReader.StreamDrainer.start(process.getErrorStream());
        process.getOutputStream().close();
        byte[] output;
        try (InputStream input = process.getInputStream()) {
            output = input.readAllBytes();
        }
        try {
            if (process.waitFor() != 0) {
                throw new IOException("git ls-tree falhou: " + errors.await().strip());
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrompido esperando o git ls-tree.", e);
        }
        List<String[]> entries = new ArrayList<>();
        ByteArrayOutputStream current = new ByteArrayOutputStream();
        for (byte b : output) {
            if (b != 0) {
                current.write(b);
                continue;
            }
            String entry = current.toString(StandardCharsets.UTF_8);
            current.reset();
            int tab = entry.indexOf('\t');
            String[] meta = entry.substring(0, tab).split(" ");
            if (meta.length == 3 && meta[1].equals("blob")) {
                entries.add(new String[] {meta[2], entry.substring(tab + 1)});
            }
        }
        return entries;
    }

    private static List<String> difference(Set<String> a, Set<String> b) {
        List<String> result = new ArrayList<>();
        for (String item : new TreeSet<>(a)) {
            if (!b.contains(item)) {
                result.add(item);
            }
        }
        return result;
    }
}
