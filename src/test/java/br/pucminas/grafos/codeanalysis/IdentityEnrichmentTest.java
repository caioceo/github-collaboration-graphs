package br.pucminas.grafos.codeanalysis;

import br.pucminas.grafos.codeanalysis.IdentityEnrichment.CommitRef;
import br.pucminas.grafos.codeanalysis.IdentityResolver.Role;
import java.io.BufferedReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

public class IdentityEnrichmentTest {

    @TempDir
    Path dir;

    @TempDir
    Path cache;

    private void write(String name, String... lines) throws Exception {
        Files.write(dir.resolve(name), List.of(lines), StandardCharsets.UTF_8);
    }

    private List<Map<String, String>> read(String name) throws Exception {
        List<Map<String, String>> rows = new ArrayList<>();
        try (BufferedReader reader = Files.newBufferedReader(dir.resolve(name), StandardCharsets.UTF_8)) {
            List<String> header = Csv.parse(reader.readLine());
            String line;
            while ((line = reader.readLine()) != null) {
                List<String> values = Csv.parse(line);
                Map<String, String> row = new HashMap<>();
                for (int i = 0; i < header.size(); i++) {
                    row.put(header.get(i), values.get(i));
                }
                rows.add(row);
            }
        }
        return rows;
    }

    private static CommitRef ref(String sha) {
        return new CommitRef(sha, Role.AUTHOR, new LinkedHashSet<>(Set.of("nome do git")));
    }

    @Test
    @DisplayName("Logins acrescentados aos CSV, integradores dos PRs e execução repetida sem duplicar colunas")
    public void testEnrichment() throws Exception {
        write("code-edges.csv",
                "event,origin_author_name,origin_author_email",
                "ADDED,Carol,carol@empresa.com",
                "ADDED,Alice,1+alice@users.noreply.github.com");
        write("code-commits.csv",
                "commit_index,integration_commit,integration_time,pr_number,integrator_name,integrator_email",
                "0,s0,t,10,,",
                "1,s1,t,,Carol,carol@empresa.com",
                "2,s2,t,11,Erin,erin@x.com");
        write("cycle-events.csv",
                "event,responsible_name,responsible_email,participants",
                "CLOSED,Carol,carol@empresa.com,carol@empresa.com;erin@x.com;1+alice@users.noreply.github.com");
        write("pagerank-owners.csv",
                "commit_index,rank,owner_email",
                "0,1,carol@empresa.com",
                "0,2,");

        Map<String, Object[]> responses = new HashMap<>();
        responses.put("repos/acme/app/commits/c-carol", new Object[] {200, "{\"author\": {\"login\": \"carol\"}}"});
        responses.put("repos/acme/app/commits/c-erin", new Object[] {200, "{\"author\": null}"});
        responses.put("repos/acme/app/commits/c-erin/pulls", new Object[] {200, "[]"});
        responses.put("repos/acme/app/pulls/10", new Object[] {200,
                "{\"user\": {\"login\": \"ana\"}, \"merged_by\": {\"login\": \"dax\"}, \"merged_at\": \"2026-01-01T00:00:00Z\"}"});
        responses.put("repos/acme/app/pulls/11", new Object[] {200,
                "{\"user\": {\"login\": \"bia\"}, \"merged_by\": {\"login\": \"dax\"}, \"merged_at\": \"2026-01-02T00:00:00Z\"}"});
        IdentityResolver resolver = new IdentityResolver(
                IdentityResolverTest.client(responses, new ArrayList<>(), cache), "acme/app");
        Map<String, CommitRef> commits = Map.of("carol@empresa.com", ref("c-carol"), "erin@x.com", ref("c-erin"));

        IdentityEnrichment.Summary summary = IdentityEnrichment.run(dir, resolver, commits, message -> { });
        assertEquals(3, summary.emails());
        assertEquals(2, summary.pulls());
        assertEquals(2, summary.pullsWithMerger());

        Map<String, Map<String, String>> identities = new HashMap<>();
        read("identities.csv").forEach(row -> identities.put(row.get("email"), row));
        assertEquals("carol", identities.get("carol@empresa.com").get("login"));
        assertEquals("COMMIT", identities.get("carol@empresa.com").get("source"));
        assertEquals("Carol;nome do git", identities.get("carol@empresa.com").get("names"));
        assertEquals("NOREPLY", identities.get("1+alice@users.noreply.github.com").get("source"));
        assertEquals("", identities.get("erin@x.com").get("login"));
        assertEquals("NONE", identities.get("erin@x.com").get("source"));

        // integrador: pelo PR quando o git não sabe; pelo e-mail quando sabe
        List<Map<String, String>> commitRows = read("code-commits.csv");
        assertEquals("dax", commitRows.get(0).get("integrator_login"));
        assertEquals("ana", commitRows.get(0).get("pr_author_login"));
        assertEquals("carol", commitRows.get(1).get("integrator_login"));
        assertEquals("", commitRows.get(1).get("pr_author_login"));
        assertEquals("", commitRows.get(2).get("integrator_login")); // Erin não tem conta
        assertEquals("bia", commitRows.get(2).get("pr_author_login"));

        assertEquals(List.of("carol", "alice"), read("code-edges.csv").stream().map(r -> r.get("origin_login")).toList());
        Map<String, String> cycle = read("cycle-events.csv").get(0);
        assertEquals("carol", cycle.get("responsible_login"));
        assertEquals("carol;erin@x.com;alice", cycle.get("participants_logins"));
        assertEquals(List.of("carol", ""), read("pagerank-owners.csv").stream().map(r -> r.get("owner_login")).toList());

        // segunda execução: mesmas colunas, sem duplicar
        String before = Files.readString(dir.resolve("code-commits.csv"));
        IdentityEnrichment.run(dir, resolver, commits, message -> { });
        assertEquals(before, Files.readString(dir.resolve("code-commits.csv")));
    }
}
