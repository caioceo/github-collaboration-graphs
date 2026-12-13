package br.pucminas.grafos.codeanalysis;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;

/**
 * Lê o conteúdo de arquivos guardados no git a partir do identificador ({@code blob}), usando um
 * único processo {@code git cat-file --batch} para todas as leituras.
 *
 * <p>Deve ser fechado depois do uso ({@code try-with-resources}).
 */
public final class BlobReader implements AutoCloseable {

    private final Process process;
    private final OutputStream requests;
    private final InputStream responses;
    private final GitHistoryReader.StreamDrainer errors;

    public BlobReader(Path repository) throws IOException {
        Objects.requireNonNull(repository, "repository");
        ProcessBuilder builder = new ProcessBuilder(List.of("git", "-C", repository.toString(), "cat-file", "--batch"));
        builder.environment().put("GIT_TERMINAL_PROMPT", "0");
        process = builder.start();
        requests = new BufferedOutputStream(process.getOutputStream());
        responses = new BufferedInputStream(process.getInputStream(), 1 << 16);
        errors = GitHistoryReader.StreamDrainer.start(process.getErrorStream());
    }

    /**
     * Conteúdo do blob como texto UTF-8.
     *
     * @throws IOException se o blob não existir ou o git falhar
     */
    public String read(String blob) throws IOException {
        requests.write((blob + "\n").getBytes(StandardCharsets.US_ASCII));
        requests.flush();
        String header = readLine();
        if (header == null) {
            throw new IOException("O git cat-file terminou antes de responder sobre " + blob);
        }
        String[] parts = header.split(" ");
        if (parts.length < 3 || parts[1].equals("missing")) {
            throw new IOException("Conteúdo não encontrado no repositório: " + blob);
        }
        int size = Integer.parseInt(parts[2]);
        byte[] content = responses.readNBytes(size);
        if (content.length != size || responses.read() != '\n') {
            throw new IOException("Resposta incompleta do git cat-file para " + blob);
        }
        return new String(content, StandardCharsets.UTF_8);
    }

    private String readLine() throws IOException {
        ByteArrayOutputStream line = new ByteArrayOutputStream();
        int b;
        while ((b = responses.read()) != -1 && b != '\n') {
            line.write(b);
        }
        return b == -1 && line.size() == 0 ? null : line.toString(StandardCharsets.UTF_8);
    }

    @Override
    public void close() throws IOException {
        requests.close();
        try {
            process.waitFor();
            errors.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            process.destroyForcibly();
        }
    }
}
