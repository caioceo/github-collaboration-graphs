package br.pucminas.grafos.cli;

import br.pucminas.grafos.controller.GitHubCollectorController;
import br.pucminas.grafos.controller.github.*;
import br.pucminas.grafos.model.github.*;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.*;

/** Entrada independente para não substituir a demonstração/CLI dos demais integrantes. */
public final class GitHubCollectMain {
    private GitHubCollectMain() { }
    public static void main(String[] args) {
        try {
            if (args.length == 0 || Arrays.asList(args).contains("--help")) { help(); return; }
            Map<String, String> options = parse(args);
            CollectionRequest request = new CollectionRequest(required(options, "repo"),
                    Instant.parse(required(options, "since")), Instant.parse(required(options, "until")));
            Path raw = Path.of(required(options, "raw"));
            Path output = Path.of(required(options, "output"));
            if (output.toAbsolutePath().normalize().startsWith(raw.toAbsolutePath().normalize()))
                throw new IllegalArgumentException("A saída deve ficar fora da pasta raw");
            boolean offline = options.containsKey("offline");
            String token = offline ? "" : Environment.githubToken(Path.of(options.getOrDefault("env", ".env")), System.getenv());
            if (!offline && token.isBlank()) System.err.println("Sem GITHUB_TOKEN: coleta pública sujeita ao limite por IP.");
            GitHubApiClient api = new GitHubApiClient(token, new RawResponseStore(raw),
                    offline ? GitHubApiClient.Mode.OFFLINE : GitHubApiClient.Mode.ONLINE);
            CollectedData data = new GitHubCollectorController(api).collect(request);
            RawResponseStore.writeAtomically(output, data.toJson().toString(2));
            System.out.printf("Coleta concluída: %s [%s, %s)%n", request.repository(), request.since(), request.until());
            System.out.printf("Usuários: %d | Aberturas: %d | Interações: %d%n", data.users().size(), data.openings().size(), data.interactions().size());
            System.out.printf("Requisições HTTP: %d | Páginas reutilizadas: %d%n", api.networkRequests(), api.cacheHits());
            System.out.println("Saída: " + output.toAbsolutePath());
            if (!data.exclusions().isEmpty()) System.out.println("Exclusões/diagnósticos: " + data.exclusions());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            System.err.println("Coleta interrompida. Páginas já salvas permitem retomar.");
            System.exit(130);
        } catch (IllegalArgumentException | IOException | org.json.JSONException | java.time.DateTimeException e) {
            System.err.println("Coleta não concluída: " + e.getMessage());
            System.exit(1);
        }
    }

    static Map<String, String> parse(String[] args) {
        Set<String> allowed = Set.of("repo", "since", "until", "raw", "output", "env");
        Map<String, String> options = new HashMap<>();
        for (int i = 0; i < args.length; i++) {
            if (!args[i].startsWith("--")) throw new IllegalArgumentException("Use opções --nome valor");
            String key = args[i].substring(2);
            if (options.containsKey(key)) throw new IllegalArgumentException("Opção repetida: --" + key);
            if (key.equals("offline")) options.put(key, "true");
            else {
                if (!allowed.contains(key) || i + 1 == args.length || args[i + 1].startsWith("--"))
                    throw new IllegalArgumentException("Opção inválida/sem valor: --" + key);
                options.put(key, args[++i]);
            }
        }
        return options;
    }
    private static String required(Map<String, String> options, String key) {
        String value = options.get(key);
        if (value == null || value.isBlank()) throw new IllegalArgumentException("Informe --" + key);
        return value;
    }
    private static void help() {
        System.out.println("Coleta GitHub (Java 21). Parâmetros obrigatórios:");
        System.out.println("--repo OWNER/REPO --since 2026-11-01T00:00:00Z --until 2026-12-01T00:00:00Z");
        System.out.println("--raw data/raw/identificador-da-coleta --output data/processed/coleta.json");
        System.out.println("Opcionais: --offline (somente cache), --env caminho/.env");
        System.out.println("Período: início inclusivo, fim exclusivo. Use outra pasta raw para atualizar os dados.");
    }
}
