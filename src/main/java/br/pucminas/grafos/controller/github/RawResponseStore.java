package br.pucminas.grafos.controller.github;

import org.json.JSONObject;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;

/** Um arquivo por URL/página. Nunca persiste cabeçalhos de autenticação. */
public final class RawResponseStore {
    public record Page(String body, Map<String, String> headers) { }
    private final Path root;

    public RawResponseStore(Path root) throws IOException {
        this.root = root.toAbsolutePath().normalize();
        Files.createDirectories(this.root);
    }

    public Optional<Page> read(URI uri) throws IOException {
        Path file = fileFor(uri);
        if (!Files.exists(file)) return Optional.empty();
        try {
            JSONObject envelope = new JSONObject(Files.readString(file, StandardCharsets.UTF_8));
            if (!uri.toString().equals(envelope.getString("url")) || envelope.getInt("status") != 200)
                throw new IllegalArgumentException("URL/status divergente");
            JSONObject headers = envelope.getJSONObject("headers");
            Map<String, String> map = new java.util.HashMap<>();
            for (String key : headers.keySet()) map.put(key, headers.getString(key));
            return Optional.of(new Page(envelope.getString("body"), Map.copyOf(map)));
        } catch (RuntimeException e) {
            throw new IOException("Cache inválido: " + file.getFileName() + ". Use outra pasta para uma nova coleta.", e);
        }
    }

    public void write(URI uri, Page page) throws IOException {
        JSONObject envelope = new JSONObject().put("schemaVersion", 1).put("url", uri.toString())
                .put("status", 200).put("fetchedAt", Instant.now().toString())
                .put("headers", page.headers()).put("body", page.body());
        writeAtomically(fileFor(uri), envelope.toString(2));
    }

    public static void writeAtomically(Path destination, String content) throws IOException {
        Path target = destination.toAbsolutePath().normalize();
        Files.createDirectories(target.getParent());
        Path temporary = Files.createTempFile(target.getParent(), ".write-", ".tmp");
        try {
            Files.writeString(temporary, content + "\n", StandardCharsets.UTF_8);
            try {
                Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally { Files.deleteIfExists(temporary); }
    }

    private Path fileFor(URI uri) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(uri.toString().getBytes(StandardCharsets.UTF_8));
            return root.resolve(HexFormat.of().formatHex(digest) + ".json");
        } catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
}
