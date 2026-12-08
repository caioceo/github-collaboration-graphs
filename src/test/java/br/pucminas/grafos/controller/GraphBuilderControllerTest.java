package br.pucminas.grafos.controller;

import br.pucminas.grafos.model.github.CollectedData;
import br.pucminas.grafos.model.github.CollectionRequest;
import br.pucminas.grafos.model.github.Interaction;
import br.pucminas.grafos.model.github.InteractionType;
import br.pucminas.grafos.model.github.Opening;
import br.pucminas.grafos.model.github.User;
import br.pucminas.grafos.model.graph.AbstractGraph;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

public class GraphBuilderControllerTest {

    private static CollectedData sampleDataset() {
        Instant since = Instant.parse("2026-11-01T00:00:00Z");
        Instant until = Instant.parse("2026-12-01T00:00:00Z");
        CollectionRequest req = new CollectionRequest("acme/demo", since, until);

        User alice = new User(10L, "alice", "User");
        User bob = new User(20L, "bob", "User");
        User carol = new User(30L, "carol", "User");
        User dave = new User(40L, "dave", "User"); // usuário isolado (apenas abriu uma issue)

        List<Opening> openings = List.of(
                new Opening("acme/demo:issue_opened:1", "ISSUE_OPENED", 1, 10L, since.plusSeconds(10), ""),
                new Opening("acme/demo:issue_opened:2", "ISSUE_OPENED", 2, 40L, since.plusSeconds(20), ""));

        List<Interaction> interactions = List.of(
                // Discussões: bob -> alice (2 + 2 = 4), carol -> alice (2)
                new Interaction("ev:1", 20L, 10L, InteractionType.ISSUE_COMMENT, since.plusSeconds(100), 1, ""),
                new Interaction("ev:2", 20L, 10L, InteractionType.REVIEW_COMMENT, since.plusSeconds(110), 2, ""),
                new Interaction("ev:3", 30L, 10L, InteractionType.PULL_REQUEST_COMMENT, since.plusSeconds(120), 2, ""),
                // Gerenciamento de issues: bob -> alice (3), carol -> bob (3)
                new Interaction("ev:4", 20L, 10L, InteractionType.ISSUE_CLOSED, since.plusSeconds(130), 1, ""),
                new Interaction("ev:5", 30L, 20L, InteractionType.ISSUE_CLOSED, since.plusSeconds(140), 3, ""),
                // Revisão e integração: bob -> alice (review 4 + merge 5 = 9), alice -> bob (approval 4)
                new Interaction("ev:6", 20L, 10L, InteractionType.PULL_REQUEST_REVIEW, since.plusSeconds(150), 2, ""),
                new Interaction("ev:7", 20L, 10L, InteractionType.PULL_REQUEST_MERGE, since.plusSeconds(160), 2, ""),
                new Interaction("ev:8", 10L, 20L, InteractionType.PULL_REQUEST_APPROVAL, since.plusSeconds(170), 4, ""),
                // Evento duplicado propositalmente para validar proteção contra contagem dupla
                new Interaction("ev:6", 20L, 10L, InteractionType.PULL_REQUEST_REVIEW, since.plusSeconds(150), 2, "")
        );

        return new CollectedData(req, "https://github.com/acme/demo", 5200L,
                List.of(dave, carol, bob, alice), openings, interactions, Map.of("self_interaction", 1));
    }

    @Test
    @DisplayName("Constrói as 3 redes temáticas e o grafo consolidado acumulando pesos sem contagem dupla")
    public void testBuildFourGraphsAndAccumulateWeights() throws Exception {
        CollectedData data = sampleDataset();
        GraphBuilderController builder = new GraphBuilderController();

        CollaborationGraphs graphs = builder.build(data, GraphBuilderController.Representation.ADJACENCY_LIST);
        UserIndexer idx = graphs.indexer();

        int alice = idx.indexOfUserId(10L);
        int bob = idx.indexOfUserId(20L);
        int carol = idx.indexOfUserId(30L);
        int dave = idx.indexOfUserId(40L);

        assertEquals(4, idx.size());
        assertEquals(8, graphs.processedInteractions());
        assertEquals(1, graphs.duplicateEventsSkipped());

        // 1. Rede de discussões
        AbstractGraph disc = graphs.discussionsGraph();
        assertEquals(4, disc.getVertexCount());
        assertEquals(2, disc.getEdgeCount());
        assertEquals(4.0, disc.getEdgeWeight(bob, alice), 0.0001);
        assertEquals(2.0, disc.getEdgeWeight(carol, alice), 0.0001);
        assertFalse(disc.hasEdge(alice, bob));

        // 2. Rede de gerenciamento de issues
        AbstractGraph issues = graphs.issueManagementGraph();
        assertEquals(2, issues.getEdgeCount());
        assertEquals(3.0, issues.getEdgeWeight(bob, alice), 0.0001);
        assertEquals(3.0, issues.getEdgeWeight(carol, bob), 0.0001);

        // 3. Rede de revisão e integração
        AbstractGraph review = graphs.codeReviewGraph();
        assertEquals(2, review.getEdgeCount());
        assertEquals(9.0, review.getEdgeWeight(bob, alice), 0.0001); // 4 + 5 (sem contar ev:6 duas vezes)
        assertEquals(4.0, review.getEdgeWeight(alice, bob), 0.0001);

        // 4. Grafo consolidado
        AbstractGraph consolidated = graphs.consolidatedGraph();
        assertEquals(4, consolidated.getVertexCount());
        assertEquals(4, consolidated.getEdgeCount()); // (bob->alice), (carol->alice), (carol->bob), (alice->bob)
        assertEquals(16.0, consolidated.getEdgeWeight(bob, alice), 0.0001); // 4 + 3 + 9
        assertEquals(2.0, consolidated.getEdgeWeight(carol, alice), 0.0001);
        assertEquals(3.0, consolidated.getEdgeWeight(carol, bob), 0.0001);
        assertEquals(4.0, consolidated.getEdgeWeight(alice, bob), 0.0001);

        // Usuário isolado (dave) permanece como vértice de grau 0; aberturas não criam arestas
        assertEquals(0, consolidated.getVertexInDegree(dave));
        assertEquals(0, consolidated.getVertexOutDegree(dave));
        assertFalse(consolidated.isConnected());
    }

    @Test
    @DisplayName("Construção via AdjacencyMatrixGraph produz o mesmo resultado que AdjacencyListGraph")
    public void testMatrixAndListProduceEquivalentCollaborationGraphs() throws Exception {
        CollectedData data = sampleDataset();
        GraphBuilderController builder = new GraphBuilderController();

        CollaborationGraphs byList = builder.build(data, GraphBuilderController.Representation.ADJACENCY_LIST);
        CollaborationGraphs byMatrix = builder.build(data, GraphBuilderController.Representation.ADJACENCY_MATRIX);

        int n = byList.indexer().size();
        assertEquals(n, byMatrix.indexer().size());
        assertGraphsEqual(byList.discussionsGraph(), byMatrix.discussionsGraph(), n);
        assertGraphsEqual(byList.issueManagementGraph(), byMatrix.issueManagementGraph(), n);
        assertGraphsEqual(byList.codeReviewGraph(), byMatrix.codeReviewGraph(), n);
        assertGraphsEqual(byList.consolidatedGraph(), byMatrix.consolidatedGraph(), n);
    }

    @Test
    @DisplayName("Round-trip JSON de CollectedData e exportação dos 4 grafos para Gephi")
    public void testJsonRoundTripAndGephiExport(@TempDir Path tempDir) throws Exception {
        CollectedData original = sampleDataset();
        Path jsonFile = tempDir.resolve("coleta.json");
        Files.writeString(jsonFile, original.toJson().toString(2));

        CollectedData reloaded = CollectedData.loadFromFile(jsonFile);
        assertEquals(original.request(), reloaded.request());
        assertEquals(original.users(), reloaded.users());
        assertEquals(original.openings(), reloaded.openings());
        assertEquals(original.interactions(), reloaded.interactions());
        assertEquals(original.exclusions(), reloaded.exclusions());

        CollaborationGraphs graphs = new GraphBuilderController().build(reloaded);
        Path gephiDir = tempDir.resolve("gephi");
        graphs.exportAllToGephi(gephiDir, "acme");

        Path consolidatedGexf = gephiDir.resolve("acme_consolidated.gexf");
        assertTrue(Files.exists(gephiDir.resolve("acme_discussions.gexf")));
        assertTrue(Files.exists(gephiDir.resolve("acme_issue_management.gexf")));
        assertTrue(Files.exists(gephiDir.resolve("acme_code_review.gexf")));
        assertTrue(Files.exists(consolidatedGexf));

        String xml = Files.readString(consolidatedGexf);
        assertTrue(xml.contains("label=\"alice\""));
        assertTrue(xml.contains("label=\"bob\""));
        assertTrue(xml.contains("label=\"dave\""));
        assertTrue(xml.contains("weight=\"16.0\""));
    }

    @Test
    @DisplayName("Falha explícita quando CollectedData não tem usuários ou referencia usuário desconhecido")
    public void testInvalidCollectedDataThrows() {
        Instant since = Instant.parse("2026-11-01T00:00:00Z");
        Instant until = Instant.parse("2026-12-01T00:00:00Z");
        CollectionRequest req = new CollectionRequest("acme/demo", since, until);

        CollectedData emptyUsers = new CollectedData(req, "", 0, List.of(), List.of(), List.of(), Map.of());
        assertThrows(IllegalArgumentException.class, () -> new GraphBuilderController().build(emptyUsers));

        CollectedData unknownActor = new CollectedData(
                req, "", 0,
                List.of(new User(10L, "alice", "User")),
                List.of(),
                List.of(new Interaction("ev:x", 99L, 10L, InteractionType.ISSUE_COMMENT, since, 1, "")),
                Map.of());
        assertThrows(IllegalArgumentException.class, () -> new GraphBuilderController().build(unknownActor));
    }

    private static void assertGraphsEqual(AbstractGraph a, AbstractGraph b, int n) throws Exception {
        assertEquals(a.getVertexCount(), b.getVertexCount());
        assertEquals(a.getEdgeCount(), b.getEdgeCount());
        assertEquals(a.isConnected(), b.isConnected());
        assertEquals(a.isEmptyGraph(), b.isEmptyGraph());
        assertEquals(a.isCompleteGraph(), b.isCompleteGraph());
        for (int u = 0; u < n; u++) {
            for (int v = 0; v < n; v++) {
                assertEquals(a.hasEdge(u, v), b.hasEdge(u, v));
                if (a.hasEdge(u, v)) {
                    assertEquals(a.getEdgeWeight(u, v), b.getEdgeWeight(u, v), 0.0001);
                }
            }
        }
    }
}
