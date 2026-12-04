package br.pucminas.grafos.controller.github;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

/** Lê .env sem executar shell nem alterar o ambiente do processo. */
public final class Environment {
    private Environment() { }

    public static String githubToken(Path envFile, Map<String, String> environment) throws IOException {
        String token = environment.get("GITHUB_TOKEN");
        if (token != null && !token.isBlank()) return token.trim();
        Map<String, String> values = new HashMap<>();
        if (Files.exists(envFile)) {
            int lineNumber = 0;
            for (String raw : Files.readAllLines(envFile, StandardCharsets.UTF_8)) {
                lineNumber++;
                String line = raw.strip().replaceFirst("^\\uFEFF", "");
                if (line.isBlank() || line.startsWith("#")) continue;
                if (line.startsWith("export ")) line = line.substring(7).strip();
                int separator = line.indexOf('=');
                if (separator <= 0) throw new IOException("Linha inválida no .env: " + lineNumber);
                String value = line.substring(separator + 1).strip();
                if (value.startsWith("\"") || value.startsWith("'")) {
                    char quote = value.charAt(0);
                    int end = value.indexOf(quote, 1);
                    if (end < 0 || !(value.substring(end + 1).strip().isEmpty()
                            || value.substring(end + 1).strip().startsWith("#"))) {
                        throw new IOException("Aspas inválidas no .env: " + lineNumber);
                    }
                    value = value.substring(1, end);
                } else {
                    value = value.replaceFirst("\\s+#.*$", "").strip();
                }
                values.put(line.substring(0, separator).strip(), value);
            }
        }
        return values.getOrDefault("GITHUB_TOKEN", "");
    }
}
