package br.pucminas.grafos.codeanalysis;

import br.pucminas.grafos.codeanalysis.IdentityResolver.Identity;
import br.pucminas.grafos.codeanalysis.IdentityResolver.PullInfo;
import br.pucminas.grafos.codeanalysis.IdentityResolver.Role;
import br.pucminas.grafos.codeanalysis.IdentityResolver.Source;
import br.pucminas.grafos.controller.github.GitHubApiClient;
import br.pucminas.grafos.controller.github.GitHubApiException;
import br.pucminas.grafos.controller.github.RawResponseStore;
import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

/** A API do GitHub é simulada por um transporte que responde a partir de um mapa, sem rede. */
public class IdentityResolverTest {

    static final String REPO = "anomalyco/opencode";

    @TempDir
    Path cache;

    /** Caminho da URL (sem a base) → {status, corpo}. */
    final Map<String, Object[]> responses = new HashMap<>();
    final List<String> requested = new ArrayList<>();

    void reply(String path, int status, String body) {
        responses.put(path, new Object[] {status, body});
    }

    GitHubApiClient client() throws Exception {
        return client(responses, requested, cache);
    }

    static GitHubApiClient client(Map<String, Object[]> responses, List<String> requested, Path cache) throws Exception {
        return new GitHubApiClient(URI.create("https://api.github.com/"), "token-de-teste", new RawResponseStore(cache),
                GitHubApiClient.Mode.ONLINE, Duration.ZERO, duration -> { }, request -> {
                    String path = request.uri().getPath().substring(1);
                    requested.add(path);
                    Object[] response = responses.get(path);
                    return response == null
                            ? new GitHubApiClient.ApiResponse(404, "{\"message\":\"Not Found\"}", Map.of())
                            : new GitHubApiClient.ApiResponse((int) response[0], (String) response[1], Map.of());
                });
    }

    @Test
    @DisplayName("E-mails noreply trazem o login, sem consultar a API")
    public void testNoreply() throws Exception {
        assertEquals("alice", IdentityResolver.loginFromNoreply("123+alice@users.noreply.github.com"));
        assertEquals("bob", IdentityResolver.loginFromNoreply("bob@users.noreply.github.com"));
        assertEquals("opencode-agent[bot]",
                IdentityResolver.loginFromNoreply("219766164+opencode-agent[bot]@users.noreply.github.com"));
        assertEquals("Hona", IdentityResolver.loginFromNoreply("10430890+Hona@users.noreply.github.com"));
        assertNull(IdentityResolver.loginFromNoreply("carol@empresa.com"));
        assertNull(IdentityResolver.loginFromNoreply("noreply@github.com"));
        assertNull(IdentityResolver.loginFromNoreply(null));

        IdentityResolver resolver = new IdentityResolver(client(), REPO);
        Identity identity = resolver.resolve("123+alice@users.noreply.github.com", "Alice", "c1", Role.AUTHOR);
        assertEquals(new Identity("123+alice@users.noreply.github.com", "Alice", "alice", Source.NOREPLY, null), identity);
        assertEquals(List.of(), requested);
    }

    @Test
    @DisplayName("Login pelo commit, como autor ou como committer")
    public void testFromCommit() throws Exception {
        reply("repos/" + REPO + "/commits/c1", 200, "{\"author\": {\"login\": \"carol\"}, \"committer\": {\"login\": \"web-flow\"}}");
        reply("repos/" + REPO + "/commits/c5", 200, "{\"author\": null, \"committer\": {\"login\": \"gil\"}}");
        IdentityResolver resolver = new IdentityResolver(client(), REPO);
        assertEquals(new Identity("carol@empresa.com", "Carol", "carol", Source.COMMIT, "c1"),
                resolver.resolve("carol@empresa.com", "Carol", "c1", Role.AUTHOR));
        assertEquals("gil", resolver.resolve("gil@x.com", "Gil", "c5", Role.COMMITTER).login());
    }

    @Test
    @DisplayName("Sem conta no commit: usa o autor do PR integrado; sem PR: fica só o e-mail")
    public void testFallbacks() throws Exception {
        reply("repos/" + REPO + "/commits/c2", 200, "{\"author\": null, \"committer\": null}");
        reply("repos/" + REPO + "/commits/c2/pulls", 200,
                "[{\"merged_at\": null, \"user\": {\"login\": \"outro\"}}, {\"merged_at\": \"2026-01-01T00:00:00Z\", \"user\": {\"login\": \"dave\"}}]");
        reply("repos/" + REPO + "/commits/c3", 200, "{\"author\": null}");
        reply("repos/" + REPO + "/commits/c3/pulls", 200, "[]");
        IdentityResolver resolver = new IdentityResolver(client(), REPO);

        assertEquals(new Identity("dave@notebook.local", "Dave", "dave", Source.PULL_REQUEST, "c2"),
                resolver.resolve("dave@notebook.local", "Dave", "c2", Role.AUTHOR));
        assertEquals(new Identity("erin@x.com", "Erin", null, Source.NONE, "c3"),
                resolver.resolve("erin@x.com", "Erin", "c3", Role.AUTHOR));
        // commit que o GitHub não conhece (404) e e-mail sem commit
        assertEquals(Source.NONE, resolver.resolve("frank@x.com", "Frank", "c404", Role.AUTHOR).source());
        assertEquals(new Identity("sem@commit.com", "", null, Source.NONE, null),
                resolver.resolve("sem@commit.com", "", null, Role.AUTHOR));
    }

    @Test
    @DisplayName("PR: quem integrou e quem abriu; PR inexistente devolve vazio")
    public void testPull() throws Exception {
        reply("repos/" + REPO + "/pulls/10", 200,
                "{\"user\": {\"login\": \"ana\"}, \"merged_by\": {\"login\": \"dax\"}, \"merged_at\": \"2026-02-01T10:00:00Z\"}");
        reply("repos/" + REPO + "/pulls/11", 200, "{\"user\": {\"login\": \"ana\"}, \"merged_by\": null, \"merged_at\": null}");
        IdentityResolver resolver = new IdentityResolver(client(), REPO);
        assertEquals(new PullInfo(10, "dax", "ana", "2026-02-01T10:00:00Z"), resolver.pull(10));
        assertEquals(new PullInfo(11, null, "ana", null), resolver.pull(11));
        assertEquals(new PullInfo(99, null, null, null), resolver.pull(99));
    }

    @Test
    @DisplayName("Respostas ficam no cache: consultar de novo não repete a requisição")
    public void testCache() throws Exception {
        reply("repos/" + REPO + "/commits/c1", 200, "{\"author\": {\"login\": \"carol\"}}");
        new IdentityResolver(client(), REPO).resolve("carol@empresa.com", "", "c1", Role.AUTHOR);
        int before = requested.size();
        IdentityResolver again = new IdentityResolver(client(), REPO); // novo cliente, mesmo cache em disco
        assertEquals("carol", again.resolve("carol@empresa.com", "", "c1", Role.AUTHOR).login());
        assertEquals(before, requested.size());
    }

    @Test
    @DisplayName("Erros que não são 'não encontrado' interrompem; repositório inválido é recusado")
    public void testErrors() throws Exception {
        reply("repos/" + REPO + "/commits/c9", 401, "{\"message\":\"Bad credentials\"}");
        IdentityResolver resolver = new IdentityResolver(client(), REPO);
        assertThrows(GitHubApiException.class, () -> resolver.resolve("x@y.com", "", "c9", Role.AUTHOR));
        assertThrows(IllegalArgumentException.class, () -> new IdentityResolver(client(), "sem-barra"));
        assertThrows(IllegalArgumentException.class, () -> new IdentityResolver(client(), "a/b/c"));
    }
}
