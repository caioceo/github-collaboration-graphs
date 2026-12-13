package br.pucminas.grafos.codeanalysis;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;

/**
 * Confere o estado de autoria contra o {@code git blame} do próprio git.
 *
 * <p>Para cada arquivo, compara linha a linha o dono calculado com o e-mail do autor que o
 * {@code git blame --line-porcelain} atribui àquela linha no mesmo commit. A comparação só faz
 * sentido quando o estado foi calculado com o e-mail como dono e com transferência de posse em
 * todos os commits, que é a regra do próprio {@code git blame}.
 */
public final class OwnershipVerifier {

    /**
     * Resultado de um arquivo.
     *
     * @param path        caminho do arquivo
     * @param blameLines  linhas segundo o {@code git blame}
     * @param trackedLines linhas segundo o estado calculado
     * @param matching    linhas com o mesmo dono nos dois
     */
    public record FileResult(String path, int blameLines, int trackedLines, int matching) {

        public boolean sameLength() {
            return blameLines == trackedLines;
        }

        public boolean perfect() {
            return sameLength() && matching == blameLines;
        }
    }

    /** Resultado de uma verificação em um commit. */
    public record Result(String sha, List<FileResult> files) {

        public Result {
            files = List.copyOf(files);
        }

        public int comparedLines() {
            return files.stream().mapToInt(FileResult::blameLines).sum();
        }

        public int matchingLines() {
            return files.stream().mapToInt(FileResult::matching).sum();
        }

        public long perfectFiles() {
            return files.stream().filter(FileResult::perfect).count();
        }

        public long lengthMismatches() {
            return files.stream().filter(file -> !file.sameLength()).count();
        }

        /** Todos os arquivos com o mesmo tamanho e os mesmos donos. */
        public boolean allMatch() {
            return perfectFiles() == files.size();
        }
    }

    private final Path repository;

    public OwnershipVerifier(Path repository) {
        this.repository = Objects.requireNonNull(repository, "repository");
    }

    /**
     * Compara os arquivos indicados no commit {@code sha}.
     *
     * @param sha   commit em que o estado foi tirado
     * @param state estado de autoria depois desse commit
     * @param paths arquivos a comparar (devem existir no commit)
     * @throws IOException se o git falhar
     */
    public Result verify(String sha, LineOwnershipTracker state, Collection<String> paths) throws IOException {
        List<FileResult> results = new ArrayList<>(paths.size());
        for (String path : paths) {
            List<String> blame = blameEmails(sha, path);
            List<String> tracked = state.owners(path);
            int matching = 0;
            for (int i = 0; i < Math.min(blame.size(), tracked.size()); i++) {
                if (blame.get(i).equals(tracked.get(i))) {
                    matching++;
                }
            }
            results.add(new FileResult(path, blame.size(), tracked.size(), matching));
        }
        return new Result(sha, results);
    }

    /** E-mail do autor de cada linha, segundo o {@code git blame}. */
    List<String> blameEmails(String sha, String path) throws IOException {
        ProcessBuilder builder = new ProcessBuilder("git", "-c", "core.quotePath=false",
                "-C", repository.toString(), "--no-pager", "blame", "--line-porcelain", sha, "--", path);
        builder.environment().put("GIT_TERMINAL_PROMPT", "0");
        Process process = builder.start();
        GitHistoryReader.StreamDrainer errors = GitHistoryReader.StreamDrainer.start(process.getErrorStream());
        process.getOutputStream().close();

        List<String> emails = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.startsWith("author-mail ")) {
                    String mail = line.substring("author-mail ".length());
                    if (mail.startsWith("<") && mail.endsWith(">")) {
                        mail = mail.substring(1, mail.length() - 1);
                    }
                    emails.add(mail);
                }
            }
        }
        try {
            int exit = process.waitFor();
            String stderr = errors.await();
            if (exit != 0) {
                throw new IOException("git blame falhou para " + path + ": " + stderr.strip());
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrompido esperando o git blame.", e);
        }
        return emails;
    }
}
