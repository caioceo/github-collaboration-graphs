package br.pucminas.grafos.controller;

import br.pucminas.grafos.controller.github.*;
import br.pucminas.grafos.model.github.*;
import org.json.*;
import java.io.*;
import java.net.*;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

/** Mesmos cenários chamados pelo JUnit e por main, permitindo diagnóstico sem Maven. */
public final class GitHubApiChecks {
    @FunctionalInterface interface Check { void run() throws Exception; }
    private GitHubApiChecks() { }
    public static void main(String[] args) throws Exception {
        Map<String, Check> checks = new LinkedHashMap<>();
        checks.put("paginação e cache offline", GitHubApiChecks::paginationAndOffline);
        checks.put("limite de origem e token", GitHubApiChecks::rejectsExternalPagination);
        checks.put("paginação cíclica", GitHubApiChecks::rejectsPaginationCycles);
        checks.put("retry 500 e 429", GitHubApiChecks::retriesTransientErrors);
        checks.put("falhas de conexão", GitHubApiChecks::connectionFailures);
        checks.put("limites primário e secundário", GitHubApiChecks::rateLimits);
        checks.put("orçamento de espera", GitHubApiChecks::waitBudget);
        checks.put("erros permanentes", GitHubApiChecks::permanentErrors);
        checks.put("limite de tentativas", GitHubApiChecks::retryLimit);
        checks.put("cache ausente e corrompido", GitHubApiChecks::missingAndCorruptCache);
        checks.put("JSON inválido", GitHubApiChecks::invalidJson);
        checks.put("token no ambiente e .env", GitHubApiChecks::environment);
        checks.put("contrato da coleta e reprodução", GitHubApiChecks::collectionAndReplay);
        checks.put("interrupção preservada", GitHubApiChecks::interruption);
        checks.put("validação de parâmetros", GitHubApiChecks::validation);
        for (var check : checks.entrySet()) {
            check.getValue().run();
            System.out.println("PASS: " + check.getKey());
        }
        System.out.println("API checks: " + checks.size() + " passed, 0 failed");
    }

    static void paginationAndOffline() throws Exception {
        Path raw = temporary();
        URI base;
        try (Server server = new Server(exchange -> {
            equal("Bearer fake-test-secret", exchange.getRequestHeaders().getFirst("Authorization"), "token enviado");
            equal("2022-11-28", exchange.getRequestHeaders().getFirst("X-GitHub-Api-Version"), "versão da API");
            if ("page=2".equals(exchange.getRequestURI().getQuery())) return reply(200, "[{\"id\":2}]");
            String link = "<" + exchange.getRequestURI().resolve("/items?page=2") + ">; rel=\"next\"";
            return new Reply(200, "[{\"id\":1}]", Map.of("Link", link));
        })) {
            base = server.base();
            var api = client(base, raw, GitHubApiClient.Mode.ONLINE, new ArrayList<>());
            equal(2, api.getAll("/items").size(), "duas páginas");
            equal(2, api.networkRequests(), "requisições das duas páginas");
        }
        var offline = client(base, raw, GitHubApiClient.Mode.OFFLINE, new ArrayList<>());
        equal(2, offline.getAll("/items").size(), "reprodução com servidor desligado");
        equal(0, offline.networkRequests(), "offline sem rede");
        try (var files = Files.list(raw)) {
            for (Path file : files.toList()) {
                String content = Files.readString(file);
                check(!content.contains("fake-test-secret") && !content.contains("Authorization"), "token ausente do cache");
                check(new JSONObject(content).has("fetchedAt"), "proveniência registrada");
            }
        }
    }

    static void rejectsExternalPagination() throws Exception {
        try (Server server = new Server(e -> new Reply(200, "[]", Map.of("Link", "<https://evil.example/steal>; rel=\"next\"")))) {
            var api = client(server.base(), temporary(), GitHubApiClient.Mode.ONLINE, new ArrayList<>());
            expect(IOException.class, () -> api.getAll("/items"));
            equal(1, api.networkRequests(), "nenhum envio para origem externa");
        }
    }

    static void rejectsPaginationCycles() throws Exception {
        try (Server server = new Server(e -> new Reply(200, "[]", Map.of("Link", "/")))) {
            // Prepara uma página em cache com Link apontando para ela mesma.
            Path raw = temporary();
            RawResponseStore store = new RawResponseStore(raw);
            store.write(server.base().resolve("/items"), new RawResponseStore.Page("[]",
                    Map.of("link", "<" + server.base().resolve("/items") + ">; rel=\"next\"")));
            var api = client(server.base(), raw, GitHubApiClient.Mode.OFFLINE, new ArrayList<>());
            expect(IOException.class, () -> api.getAll("/items"));
        }
    }

    static void retriesTransientErrors() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        List<Duration> delays = new ArrayList<>();
        try (Server server = new Server(e -> switch (calls.incrementAndGet()) {
            case 1 -> reply(500, "{}");
            case 2 -> new Reply(429, "{}", Map.of("Retry-After", "1"));
            default -> reply(200, "[]");
        })) {
            var api = client(server.base(), temporary(), GitHubApiClient.Mode.ONLINE, delays);
            equal(0, api.getAll("/items").size(), "retry recupera resposta");
            equal(List.of(Duration.ofSeconds(1), Duration.ofSeconds(1)), delays, "backoff e Retry-After");
            equal(3, api.networkRequests(), "três tentativas");
        }
    }

    static void rateLimits() throws Exception {
        for (boolean primary : List.of(true, false)) {
            AtomicInteger calls = new AtomicInteger();
            List<Duration> waits = new ArrayList<>();
            try (Server server = new Server(e -> calls.incrementAndGet() == 1
                    ? primary ? new Reply(403, "{}", Map.of("X-RateLimit-Remaining", "0", "X-RateLimit-Reset", "1"))
                    : reply(403, "{\"message\":\"secondary rate limit\"}") : reply(200, "[]"))) {
                var api = client(server.base(), temporary(), GitHubApiClient.Mode.ONLINE, waits);
                api.getAll("/items");
                equal(primary ? Duration.ofSeconds(1) : Duration.ofSeconds(60), waits.getFirst(), "espera do limite");
                equal(2, calls.get(), "limite recuperado");
            }
        }
    }

    static void connectionFailures() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        List<Duration> waits = new ArrayList<>();
        var api = new GitHubApiClient(URI.create("https://api.github.com/"), "",
                new RawResponseStore(temporary()), GitHubApiClient.Mode.ONLINE, Duration.ofSeconds(60), waits::add,
                request -> {
                    if (calls.incrementAndGet() < 3) throw new IOException("simulated connection failure");
                    return new GitHubApiClient.ApiResponse(200, "{\"ok\":true}", Map.of());
                });
        check(api.getObject("/repository").getBoolean("ok"), "retoma após falhas de conexão");
        equal(3, calls.get(), "retry da conexão");
        equal(List.of(Duration.ofSeconds(1), Duration.ofSeconds(2)), waits, "backoff da conexão");
    }

    static void waitBudget() throws Exception {
        try (Server server = new Server(e -> new Reply(429, "{}", Map.of("Retry-After", "3600")))) {
            List<Duration> waits = new ArrayList<>();
            var api = client(server.base(), temporary(), GitHubApiClient.Mode.ONLINE, waits);
            expect(GitHubApiException.class, () -> api.getAll("/items"));
            equal(0, waits.size(), "não aguardar uma hora");
            equal(1, api.networkRequests(), "não insistir antes do reset");
        }
    }

    static void permanentErrors() throws Exception {
        for (int status : List.of(301, 401, 403, 404, 410, 422)) {
            try (Server server = new Server(e -> reply(status, "{\"message\":\"hidden details\"}"))) {
                var api = client(server.base(), temporary(), GitHubApiClient.Mode.ONLINE, new ArrayList<>());
                GitHubApiException error = expect(GitHubApiException.class, () -> api.getAll("/items"));
                equal(status, error.getStatusCode(), "status preservado");
                equal(1, api.networkRequests(), "erro permanente sem retry");
                check(!error.getMessage().contains("hidden details"), "mensagem sem corpo arbitrário");
            }
        }
    }

    static void retryLimit() throws Exception {
        try (Server server = new Server(e -> reply(503, "{}"))) {
            List<Duration> waits = new ArrayList<>();
            var api = client(server.base(), temporary(), GitHubApiClient.Mode.ONLINE, waits);
            expect(GitHubApiException.class, () -> api.getAll("/items"));
            equal(4, api.networkRequests(), "limite de quatro tentativas");
            equal(List.of(Duration.ofSeconds(1), Duration.ofSeconds(2), Duration.ofSeconds(4)), waits, "backoff exponencial");
        }
    }

    static void missingAndCorruptCache() throws Exception {
        Path raw = temporary();
        var api = client(URI.create("http://127.0.0.1:1/"), raw, GitHubApiClient.Mode.OFFLINE, new ArrayList<>());
        expect(IOException.class, () -> api.getAll("/missing"));
        equal(0, api.networkRequests(), "cache incompleto nunca acessa rede offline");
        RawResponseStore store = new RawResponseStore(raw);
        store.write(URI.create("http://127.0.0.1:1/items"), new RawResponseStore.Page("[]", Map.of()));
        try (var files = Files.list(raw)) { Files.writeString(files.findFirst().orElseThrow(), "corrupt"); }
        expect(IOException.class, () -> api.getAll("/items"));
    }

    static void invalidJson() throws Exception {
        for (String body : List.of("invalid", "{}", "[null]")) {
            try (Server server = new Server(e -> reply(200, body))) {
                var api = client(server.base(), temporary(), GitHubApiClient.Mode.ONLINE, new ArrayList<>());
                expect(IOException.class, () -> api.getAll("/items"));
            }
        }
    }

    static void environment() throws Exception {
        Path file = temporary().resolve(".env");
        Files.writeString(file, "\uFEFF# exemplo\nexport GITHUB_TOKEN = 'file-token' # comentário\nOTHER=value\n");
        equal("file-token", Environment.githubToken(file, Map.of()), ".env com aspas, BOM e comentário");
        equal("env-token", Environment.githubToken(file, Map.of("GITHUB_TOKEN", " env-token ")), "precedência do ambiente");
        Files.writeString(file, "GITHUB_TOKEN=value # comentário\n");
        equal("value", Environment.githubToken(file, Map.of()), "valor sem aspas");
        Files.writeString(file, "GITHUB_TOKEN='broken\n");
        expect(IOException.class, () -> Environment.githubToken(file, Map.of()));
        equal("", Environment.githubToken(file.resolveSibling("missing"), Map.of()), "token opcional");
    }

    static void collectionAndReplay() throws Exception {
        JSONObject fixture;
        try (InputStream input = GitHubApiChecks.class.getResourceAsStream("/github/scenario.json")) {
            if (input == null) throw new AssertionError("Fixture ausente");
            fixture = new JSONObject(new String(input.readAllBytes(), StandardCharsets.UTF_8));
        }
        Path raw = temporary();
        CollectedData data;
        URI base;
        CollectionRequest request = new CollectionRequest("acme/demo", Instant.parse("2026-11-01T00:00:00Z"), Instant.parse("2026-12-01T00:00:00Z"));
        try (Server server = new Server(e -> {
            String route = e.getRequestURI().getPath();
            check(fixture.has(route), "endpoint esperado: " + route);
            if (route.equals("/repos/acme/demo/issues")) {
                check(e.getRequestURI().getQuery().contains("state=all"), "inclui issues fechadas");
                check(e.getRequestURI().getQuery().contains("since=2026-11-01T00:00:00Z"), "filtro por atualização");
            }
            return reply(200, fixture.get(route).toString());
        })) {
            base = server.base();
            var api = client(base, raw, GitHubApiClient.Mode.ONLINE, new ArrayList<>());
            data = new GitHubCollectorController(api).collect(request);
            equal(14, api.networkRequests(), "todos os endpoints necessários, sem item após o fim");
        }
        equal(3, data.users().size(), "usuários humanos, incluindo abertura isolada");
        equal(2, data.openings().size(), "abertura de issue e PR no período");
        equal(9, data.interactions().size(), "sem duplicatas, bots, auto-interações ou dados ausentes");
        equal(29, data.interactions().stream().mapToInt(i -> i.type().weight()).sum(), "pesos do enunciado");
        equal(2L, data.interactions().stream().filter(i -> i.type() == InteractionType.ISSUE_CLOSED).count(), "dois fechamentos reais");
        equal(1L, data.interactions().stream().filter(i -> i.type() == InteractionType.PULL_REQUEST_APPROVAL).count(), "aprovação contada uma vez");
        Interaction comment = data.interactions().stream().filter(i -> i.eventId().endsWith("issue_comment:100")).findFirst().orElseThrow();
        equal(2L, comment.sourceUserId(), "comentador é a origem");
        equal(1L, comment.targetUserId(), "autor da issue antiga é o destino");
        equal(2, data.exclusions().get("duplicate_event"), "deduplicação por id do evento");
        equal(2, data.exclusions().get("outside_window"), "início inclusivo e fim exclusivo");
        equal(1, data.exclusions().get("invalid_timestamp"), "timestamp inválido diagnosticado");
        var offline = client(base, raw, GitHubApiClient.Mode.OFFLINE, new ArrayList<>());
        CollectedData replay = new GitHubCollectorController(offline).collect(request);
        check(data.toJson().similar(replay.toJson()), "reprodução do mesmo resultado normalizado");
        equal(0, offline.networkRequests(), "coleta inteira reproduzida sem rede");
        equal(14, offline.cacheHits(), "todas as páginas reutilizadas");

        // Exercita a CLI real em modo offline com URLs de produção e saída no disco.
        Path cliRoot = temporary();
        Path cliRaw = cliRoot.resolve("raw");
        RawResponseStore destination = new RawResponseStore(cliRaw);
        RawResponseStore source = new RawResponseStore(raw);
        try (var files = Files.list(raw)) {
            for (Path file : files.toList()) {
                URI original = URI.create(new JSONObject(Files.readString(file)).getString("url"));
                URI official = URI.create("https://api.github.com/" + base.relativize(original));
                destination.write(official, source.read(original).orElseThrow());
            }
        }
        Path output = cliRoot.resolve("dataset.json");
        br.pucminas.grafos.cli.GitHubCollectMain.main(new String[]{"--repo", "acme/demo", "--since", request.since().toString(),
                "--until", request.until().toString(), "--raw", cliRaw.toString(), "--output", output.toString(), "--offline"});
        check(new JSONObject(Files.readString(output)).similar(data.toJson()), "CLI exporta o mesmo resultado sem inicializar rede");
    }

    static void interruption() throws Exception {
        try (Server server = new Server(e -> reply(500, "{}"))) {
            GitHubApiClient api = new GitHubApiClient(server.base(), "", new RawResponseStore(temporary()),
                    GitHubApiClient.Mode.ONLINE, Duration.ofSeconds(60), d -> { throw new InterruptedException("test"); }, Server.transport(server.base()));
            expect(InterruptedException.class, () -> api.getAll("/items"));
            equal(1, api.networkRequests(), "nenhuma tentativa após interrupção");
        }
    }

    static void validation() throws Exception {
        Instant date = Instant.parse("2026-11-01T00:00:00Z");
        expect(IllegalArgumentException.class, () -> new CollectionRequest("https://github.com/acme/demo", date, date.plusSeconds(1)));
        expect(IllegalArgumentException.class, () -> new CollectionRequest("acme/demo", date, date));
        expect(IllegalArgumentException.class, () -> new Interaction("id", 1, 1, InteractionType.ISSUE_CLOSED, date, 1, ""));
        expect(IllegalArgumentException.class, () -> client(URI.create("https://evil.example/"), temporary(), GitHubApiClient.Mode.ONLINE, new ArrayList<>()));
    }

    private static GitHubApiClient client(URI base, Path raw, GitHubApiClient.Mode mode, List<Duration> waits) throws IOException {
        return new GitHubApiClient(base, "fake-test-secret", new RawResponseStore(raw), mode,
                Duration.ofSeconds(60), waits::add, Server.transport(base));
    }
    private static Path temporary() throws IOException {
        Path parent = Path.of("target", "api-checks");
        Files.createDirectories(parent);
        return Files.createTempDirectory(parent, "check-");
    }
    private static Reply reply(int code, String body) { return new Reply(code, body, Map.of()); }
    private record Reply(int status, String body, Map<String, String> headers) { }
    private static void equal(Object expected, Object actual, String message) {
        if (!Objects.equals(expected, actual)) throw new AssertionError(message + ": expected=" + expected + ", actual=" + actual);
    }
    private static void check(boolean condition, String message) { if (!condition) throw new AssertionError(message); }
    private static <T extends Throwable> T expect(Class<T> type, Check check) throws Exception {
        try { check.run(); }
        catch (Throwable error) {
            if (type.isInstance(error)) return type.cast(error);
            throw new AssertionError("Esperado " + type.getSimpleName() + ", recebido " + error, error);
        }
        throw new AssertionError("Exceção não lançada: " + type.getSimpleName());
    }
    private record Headers(HttpRequest request) {
        String getFirst(String name) { return request.headers().firstValue(name).orElse(null); }
    }
    private record Exchange(HttpRequest request) {
        URI getRequestURI() { return request.uri(); }
        Headers getRequestHeaders() { return new Headers(request); }
    }
    /** Servidor simulado em memória, sem bind/connect e sem qualquer fallback para a rede. */
    private static final class Server implements AutoCloseable {
        private static final AtomicInteger NEXT_PORT = new AtomicInteger(10000);
        private static final Map<URI, Server> ACTIVE = new java.util.concurrent.ConcurrentHashMap<>();
        private final URI base;
        private final Function<Exchange, Reply> handler;
        Server(Function<Exchange, Reply> handler) {
            this.handler = handler;
            this.base = URI.create("http://127.0.0.1:" + NEXT_PORT.incrementAndGet() + "/");
            ACTIVE.put(base, this);
        }
        static GitHubApiClient.Transport transport(URI base) {
            Server server = ACTIVE.get(base);
            return request -> {
                if (server == null) throw new AssertionError("Transporte chamado sem servidor simulado ativo");
                Reply reply = server.handler.apply(new Exchange(request));
                return new GitHubApiClient.ApiResponse(reply.status(), reply.body(), reply.headers());
            };
        }
        URI base() { return base; }
        public void close() { ACTIVE.remove(base); }
    }
}
