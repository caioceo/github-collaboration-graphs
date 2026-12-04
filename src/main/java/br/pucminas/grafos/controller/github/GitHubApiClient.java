package br.pucminas.grafos.controller.github;

import org.json.JSONArray;
import org.json.JSONObject;
import java.io.IOException;
import java.net.URI;
import java.net.http.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.regex.Pattern;

/** GETs sequenciais, paginação Link, cache reprodutível e retries limitados. */
public final class GitHubApiClient {
    public enum Mode { ONLINE, OFFLINE }
    @FunctionalInterface public interface Sleeper { void sleep(Duration duration) throws InterruptedException; }
    @FunctionalInterface public interface Transport { ApiResponse send(HttpRequest request) throws IOException, InterruptedException; }
    public record ApiResponse(int status, String body, Map<String, String> headers) {
        public ApiResponse {
            Map<String, String> normalized = new HashMap<>();
            headers.forEach((key, value) -> normalized.put(key.toLowerCase(Locale.ROOT), value));
            headers = Map.copyOf(normalized);
        }
        public Optional<String> header(String name) { return Optional.ofNullable(headers.get(name)); }
    }
    private static final Pattern NEXT = Pattern.compile("<([^>]+)>\\s*;\\s*rel=\"?next\"?", Pattern.CASE_INSENSITIVE);
    private static final Set<String> SAVED_HEADERS = Set.of("link", "etag", "x-ratelimit-limit",
            "x-ratelimit-remaining", "x-ratelimit-reset", "x-github-request-id");
    private final URI base;
    private final String token;
    private final RawResponseStore store;
    private final Mode mode;
    private final Transport transport;
    private final Duration maxWait;
    private final Sleeper sleeper;
    private int networkRequests;
    private int cacheHits;

    public GitHubApiClient(String token, RawResponseStore store, Mode mode) {
        this(URI.create("https://api.github.com/"), token, store, mode, Duration.ofSeconds(60),
                duration -> Thread.sleep(duration.toMillis()));
    }

    /** Base alternativa restrita ao loopback para testes HTTP locais. */
    public GitHubApiClient(URI base, String token, RawResponseStore store, Mode mode,
                           Duration maxWait, Sleeper sleeper) {
        this(base, token, store, mode, maxWait, sleeper, new NetworkTransport());
    }

    /** Transporte injetável: testes determinísticos sem rede, sockets ou espera real. */
    public GitHubApiClient(URI base, String token, RawResponseStore store, Mode mode,
                           Duration maxWait, Sleeper sleeper, Transport transport) {
        boolean github = "https".equals(base.getScheme()) && "api.github.com".equals(base.getHost())
                && (base.getPort() == -1 || base.getPort() == 443);
        boolean local = "http".equals(base.getScheme()) && Set.of("localhost", "127.0.0.1", "[::1]").contains(base.getHost());
        if ((!github && !local) || base.getUserInfo() != null || !"/".equals(base.getPath())
                || base.getQuery() != null || base.getFragment() != null)
            throw new IllegalArgumentException("Base da API inválida");
        if (maxWait.isNegative()) throw new IllegalArgumentException("Espera negativa");
        this.base = base;
        this.token = token == null ? "" : token.strip();
        if (this.token.contains("\r") || this.token.contains("\n")) throw new IllegalArgumentException("Token inválido");
        this.store = Objects.requireNonNull(store);
        this.mode = Objects.requireNonNull(mode);
        this.maxWait = maxWait;
        this.sleeper = Objects.requireNonNull(sleeper);
        this.transport = Objects.requireNonNull(transport);
    }

    public JSONObject getObject(String path) throws IOException, InterruptedException {
        try { return new JSONObject(getPage(resolve(path)).body()); }
        catch (org.json.JSONException e) { throw new IOException("Objeto JSON inválido na API/cache: " + path, e); }
    }

    public List<JSONObject> getAll(String path) throws IOException, InterruptedException {
        List<JSONObject> result = new ArrayList<>();
        Set<URI> visited = new HashSet<>();
        URI uri = resolve(path);
        while (uri != null) {
            if (!visited.add(uri)) throw new IOException("Paginação cíclica detectada");
            RawResponseStore.Page page = getPage(uri);
            try {
                JSONArray array = new JSONArray(page.body());
                for (int i = 0; i < array.length(); i++) result.add(array.getJSONObject(i));
            } catch (org.json.JSONException e) { throw new IOException("Lista JSON inválida na API/cache: " + uri.getPath(), e); }
            var matcher = NEXT.matcher(page.headers().getOrDefault("link", ""));
            uri = matcher.find() ? validate(uri.resolve(matcher.group(1))) : null;
        }
        return List.copyOf(result);
    }

    private RawResponseStore.Page getPage(URI uri) throws IOException, InterruptedException {
        Optional<RawResponseStore.Page> cached = store.read(uri);
        if (cached.isPresent()) { cacheHits++; return cached.get(); }
        if (mode == Mode.OFFLINE) throw new IOException("Página ausente no cache offline: " + uri.getPath() + "?" + uri.getRawQuery());
        Duration waited = Duration.ZERO;
        for (int attempt = 0; attempt < 4; attempt++) {
            HttpRequest.Builder builder = HttpRequest.newBuilder(uri).GET().timeout(Duration.ofSeconds(30))
                    .header("Accept", "application/vnd.github+json")
                    .header("X-GitHub-Api-Version", "2022-11-28")
                    .header("User-Agent", "pucminas-github-collaboration-graphs");
            if (!token.isBlank()) builder.header("Authorization", "Bearer " + token);
            ApiResponse response;
            try {
                networkRequests++;
                response = transport.send(builder.build());
            } catch (IOException e) {
                if (attempt == 3) throw new IOException("Falha de conexão após 4 tentativas: " + uri.getPath(), e);
                Duration delay = Duration.ofSeconds(1L << attempt);
                waited = pause(waited, delay, 0);
                continue;
            }
            int status = response.status();
            if (status == 200) {
                Map<String, String> headers = new HashMap<>();
                for (String name : SAVED_HEADERS) response.header(name).ifPresent(v -> headers.put(name, v));
                RawResponseStore.Page page = new RawResponseStore.Page(response.body(), Map.copyOf(headers));
                store.write(uri, page);
                return page;
            }
            boolean rateLimit = status == 429 || (status == 403 && (
                    response.header("x-ratelimit-remaining").orElse("").equals("0")
                    || response.header("retry-after").isPresent()
                    || response.body().toLowerCase(Locale.ROOT).contains("rate limit")));
            if (rateLimit || status >= 500 && status <= 599) {
                if (attempt == 3) throw failure(status, "Limite de tentativas atingido; execute novamente para retomar o cache.");
                Duration delay = rateLimit ? rateDelay(response) : Duration.ofSeconds(1L << attempt);
                waited = pause(waited, delay, status);
            } else {
                String reason = switch (status) {
                    case 401 -> "Token ausente, inválido ou expirado.";
                    case 403 -> "Acesso negado; confira permissões do token.";
                    case 404 -> "Repositório/recurso inexistente ou sem acesso.";
                    case 301, 302, 307, 308 -> "Recurso movido; configure o owner/repo canônico e uma nova pasta de coleta.";
                    case 410 -> "Recurso removido; a coleta foi interrompida para evitar dados incompletos.";
                    default -> "Resposta inesperada da API.";
                };
                throw failure(status, reason);
            }
        }
        throw new IOException("Falha inesperada na coleta");
    }

    private Duration pause(Duration waited, Duration delay, int status) throws IOException, InterruptedException {
        Duration total = waited.plus(delay);
        if (total.compareTo(maxWait) > 0)
            throw failure(status, "Espera necessária de " + delay.toSeconds() + "s excede o orçamento. Tente mais tarde; páginas já salvas serão reutilizadas.");
        sleeper.sleep(delay);
        return total;
    }

    private Duration rateDelay(ApiResponse response) {
        String retry = response.header("retry-after").orElse("");
        try { return Duration.ofSeconds(Math.max(1, Long.parseLong(retry))); }
        catch (NumberFormatException ignored) {
            try { return positive(Duration.between(Instant.now(), ZonedDateTime.parse(retry, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant())); }
            catch (RuntimeException ignoredDate) { /* tenta limite primário */ }
        }
        if (response.header("x-ratelimit-remaining").orElse("").equals("0")) {
            try {
                long reset = Long.parseLong(response.header("x-ratelimit-reset").orElse(""));
                return positive(Duration.between(Instant.now(), Instant.ofEpochSecond(reset).plusSeconds(1)));
            } catch (RuntimeException ignored) { /* limite sem reset válido */ }
        }
        return Duration.ofSeconds(60);
    }

    private static Duration positive(Duration value) { return value.compareTo(Duration.ofSeconds(1)) < 0 ? Duration.ofSeconds(1) : value; }
    private static GitHubApiException failure(int status, String reason) { return new GitHubApiException("GitHub HTTP " + status + ": " + reason, status); }
    private URI resolve(String path) throws IOException { return validate(base.resolve(path)); }
    private URI validate(URI uri) throws IOException {
        if (!base.getScheme().equalsIgnoreCase(uri.getScheme()) || !base.getHost().equalsIgnoreCase(uri.getHost())
                || base.getPort() != uri.getPort() || uri.getUserInfo() != null || uri.getFragment() != null)
            throw new IOException("URL de paginação fora da origem permitida");
        return uri;
    }
    public int networkRequests() { return networkRequests; }
    public int cacheHits() { return cacheHits; }

    private static final class NetworkTransport implements Transport {
        private HttpClient http;
        public ApiResponse send(HttpRequest request) throws IOException, InterruptedException {
            // Inicialização adiada: o modo offline não abre nem mesmo sockets internos do JDK.
            if (http == null) http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15))
                    .followRedirects(HttpClient.Redirect.NEVER).build();
            HttpResponse<String> response = http.send(request,
                    HttpResponse.BodyHandlers.ofString(java.nio.charset.StandardCharsets.UTF_8));
            Map<String, String> headers = new HashMap<>();
            response.headers().map().forEach((key, values) -> headers.put(key, String.join(", ", values)));
            return new ApiResponse(response.statusCode(), response.body(), headers);
        }
    }
}
