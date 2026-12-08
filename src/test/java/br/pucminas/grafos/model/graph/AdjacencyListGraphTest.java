package br.pucminas.grafos.model.graph;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Testes unitários da AdjacencyListGraph (T1.5).
 *
 * Seções 1 a 6 espelham o AdjacencyMatrixGraphTest, para que as duas
 * representações sejam verificadas com os mesmos cenários.
 * A seção 7 cobre comportamentos específicos da lista.
 * A equivalência com a matriz fica em GraphEquivalenceTest.
 * A seção 8 verifica conectividade fraca, completude direcionada e exportação Gephi.
 */
public class AdjacencyListGraphTest {

    private void printHeader(String title) {
        System.out.println("\n==================================================");
        System.out.println(">>> TESTE: " + title);
        System.out.println("==================================================");
    }

    // -------------------------------------------------------------
    // 1. Criação e limites de vértices
    // -------------------------------------------------------------

    @Test
    @DisplayName("Criação de grafo com número válido de vértices (incluindo limite mínimo = 1)")
    public void testCreateGraphValid() throws Exception {
        printHeader("Criação de grafo válido (N=1 e N=4)");

        AdjacencyListGraph g1 = new AdjacencyListGraph(1);
        assertEquals(1, g1.getVertexCount());
        assertEquals(0, g1.getEdgeCount());

        AdjacencyListGraph g4 = new AdjacencyListGraph(4);
        assertEquals(4, g4.getVertexCount());
        assertEquals(0, g4.getEdgeCount());
    }

    @Test
    @DisplayName("Caso Extremo: Criação com 0 ou vértices negativos deve lançar exceção")
    public void testCreateGraphZeroOrNegative() {
        printHeader("Caso Extremo: Criação com 0 e vértices negativos");

        for (int n : new int[] {0, -1, -50}) {
            Exception ex = assertThrows(Exception.class, () -> new AdjacencyListGraph(n));
            assertEquals(AbstractGraph.MSG5_EXCEPTION, ex.getMessage());
        }
    }

    // -------------------------------------------------------------
    // 2. Inserção, consulta e remoção de arestas
    // -------------------------------------------------------------

    @Test
    @DisplayName("Adicionar e verificar arestas direcionadas")
    public void testAddAndHasEdge() throws Exception {
        printHeader("Adição e Verificação de Aresta Direcionada (0 -> 1)");
        AdjacencyListGraph graph = new AdjacencyListGraph(3);
        graph.addEdge(0, 1);

        assertTrue(graph.hasEdge(0, 1));
        assertFalse(graph.hasEdge(1, 0));
        assertEquals(1, graph.getEdgeCount());
    }

    @Test
    @DisplayName("Idempotência: adicionar aresta repetida não duplica aresta nem reseta o peso")
    public void testAddDuplicateEdgeIsIdempotent() throws Exception {
        printHeader("Idempotência: Adição de Aresta Duplicada");
        AdjacencyListGraph graph = new AdjacencyListGraph(3);

        graph.addEdge(0, 1);
        graph.setEdgeWeight(0, 1, 4.5);

        assertDoesNotThrow(() -> graph.addEdge(0, 1));
        assertEquals(1, graph.getEdgeCount());
        assertEquals(4.5, graph.getEdgeWeight(0, 1), 0.0001, "a chamada repetida não deve resetar o peso");
        assertEquals(1, graph.getVertexOutDegree(0));
        assertEquals(1, graph.getVertexInDegree(1));
    }

    @Test
    @DisplayName("Caso Extremo: Adicionar laço (self-loop u -> u) deve lançar exceção")
    public void testSelfLoopThrowsException() throws Exception {
        printHeader("Caso Extremo: Bloqueio de Laços (u -> u)");
        AdjacencyListGraph graph = new AdjacencyListGraph(3);

        Exception ex = assertThrows(Exception.class, () -> graph.addEdge(1, 1));
        assertEquals(AbstractGraph.MSG6_EXCEPTION, ex.getMessage());
        assertEquals(0, graph.getEdgeCount());
        assertFalse(graph.hasEdge(1, 1));
    }

    @Test
    @DisplayName("Remover aresta existente e consultar após remoção")
    public void testRemoveEdge() throws Exception {
        printHeader("Remoção de Aresta Existente");
        AdjacencyListGraph graph = new AdjacencyListGraph(3);
        graph.addEdge(0, 2);
        graph.removeEdge(0, 2);

        assertFalse(graph.hasEdge(0, 2));
        assertEquals(0, graph.getEdgeCount());
    }

    @Test
    @DisplayName("Caso Extremo: Remover aresta inexistente deve lançar exceção")
    public void testRemoveNonExistentEdgeThrowsException() throws Exception {
        printHeader("Caso Extremo: Remoção de Aresta Inexistente");
        AdjacencyListGraph graph = new AdjacencyListGraph(3);

        Exception ex = assertThrows(Exception.class, () -> graph.removeEdge(0, 1));
        assertEquals(AbstractGraph.MSG4_EXCEPTION, ex.getMessage());
        assertEquals(0, graph.getEdgeCount());
    }

    // -------------------------------------------------------------
    // 3. Pesos de arestas e vértices
    // -------------------------------------------------------------

    @Test
    @DisplayName("Manipulação e consulta de pesos de arestas")
    public void testEdgeWeights() throws Exception {
        printHeader("Pesos de Arestas: Padrão, Atualização e Consulta");
        AdjacencyListGraph graph = new AdjacencyListGraph(3);
        graph.addEdge(1, 2);

        assertEquals(AbstractGraph.DEFAULT_EDGE_WEIGHT, graph.getEdgeWeight(1, 2));
        graph.setEdgeWeight(1, 2, 7.85);
        assertEquals(7.85, graph.getEdgeWeight(1, 2), 0.0001);
    }

    @Test
    @DisplayName("Caso Extremo: Consultar ou alterar peso de aresta inexistente deve lançar exceção")
    public void testEdgeWeightsNonExistentThrowsException() throws Exception {
        printHeader("Caso Extremo: Pesos em Aresta Inexistente");
        AdjacencyListGraph graph = new AdjacencyListGraph(3);

        Exception exGet = assertThrows(Exception.class, () -> graph.getEdgeWeight(0, 1));
        assertEquals(AbstractGraph.MSG1_EXCEPTION, exGet.getMessage());

        Exception exSet = assertThrows(Exception.class, () -> graph.setEdgeWeight(0, 1, 5.0));
        assertEquals(AbstractGraph.MSG1_EXCEPTION, exSet.getMessage());
    }

    @Test
    @DisplayName("Manipulação e consulta de pesos de vértices")
    public void testVertexWeights() throws Exception {
        printHeader("Pesos de Vértices: Padrão e Atualização");
        AdjacencyListGraph graph = new AdjacencyListGraph(3);

        assertEquals(AbstractGraph.DEFAULT_VERTEX_WEIGHT, graph.getVertexWeight(0));
        graph.setVertexWeight(0, 15.75);
        assertEquals(15.75, graph.getVertexWeight(0), 0.0001);
        assertEquals(AbstractGraph.DEFAULT_VERTEX_WEIGHT, graph.getVertexWeight(1), "outros vértices não são afetados");
    }

    // -------------------------------------------------------------
    // 4. Graus de entrada e saída
    // -------------------------------------------------------------

    @Test
    @DisplayName("Cálculo de In-Degree e Out-Degree")
    public void testVertexDegrees() throws Exception {
        printHeader("Graus de Entrada (In) e Saída (Out)");
        AdjacencyListGraph graph = new AdjacencyListGraph(4);
        graph.addEdge(0, 1);
        graph.addEdge(2, 1);
        graph.addEdge(3, 1);
        graph.addEdge(1, 0);
        graph.addEdge(1, 2);

        assertEquals(3, graph.getVertexInDegree(1));
        assertEquals(2, graph.getVertexOutDegree(1));
        assertEquals(1, graph.getVertexInDegree(0));
        assertEquals(1, graph.getVertexOutDegree(0));
        assertEquals(0, graph.getVertexInDegree(3));
        assertEquals(1, graph.getVertexOutDegree(3));
    }

    @Test
    @DisplayName("Graus são atualizados após remoção de aresta")
    public void testDegreesAfterRemoval() throws Exception {
        printHeader("Graus após remoção de aresta");
        AdjacencyListGraph graph = new AdjacencyListGraph(3);
        graph.addEdge(0, 1);
        graph.addEdge(2, 1);
        assertEquals(2, graph.getVertexInDegree(1));

        graph.removeEdge(0, 1);
        assertEquals(1, graph.getVertexInDegree(1));
        assertEquals(0, graph.getVertexOutDegree(0));
    }

    // -------------------------------------------------------------
    // 5. Casos extremos de índices (fronteira)
    // -------------------------------------------------------------

    @Test
    @DisplayName("Casos Extremos de Fronteira: Índices negativos ou maiores/iguais a numVertex")
    public void testBoundaryVertexIndices() throws Exception {
        printHeader("Casos Extremos: Acesso com Índices Fora dos Limites (< 0 ou >= N)");
        AdjacencyListGraph graph = new AdjacencyListGraph(3);

        assertFalse(graph.hasVertex(-1));
        assertFalse(graph.hasVertex(3));
        assertTrue(graph.hasVertex(0));
        assertTrue(graph.hasVertex(2));

        assertEquals(AbstractGraph.MSG2_EXCEPTION, assertThrows(Exception.class, () -> graph.addEdge(-1, 0)).getMessage());
        assertEquals(AbstractGraph.MSG2_EXCEPTION, assertThrows(Exception.class, () -> graph.addEdge(0, 3)).getMessage());
        assertEquals(AbstractGraph.MSG2_EXCEPTION, assertThrows(Exception.class, () -> graph.hasEdge(-1, 2)).getMessage());
        assertEquals(AbstractGraph.MSG2_EXCEPTION, assertThrows(Exception.class, () -> graph.removeEdge(0, 5)).getMessage());
        assertEquals(AbstractGraph.MSG2_EXCEPTION, assertThrows(Exception.class, () -> graph.getEdgeWeight(0, 3)).getMessage());
        assertEquals(AbstractGraph.MSG2_EXCEPTION, assertThrows(Exception.class, () -> graph.setEdgeWeight(3, 0, 1.0)).getMessage());
        assertEquals(AbstractGraph.MSG2_EXCEPTION, assertThrows(Exception.class, () -> graph.getVertexInDegree(5)).getMessage());
        assertEquals(AbstractGraph.MSG2_EXCEPTION, assertThrows(Exception.class, () -> graph.getVertexOutDegree(-1)).getMessage());
        assertEquals(AbstractGraph.MSG2_EXCEPTION, assertThrows(Exception.class, () -> graph.getVertexWeight(3)).getMessage());
        assertEquals(AbstractGraph.MSG2_EXCEPTION, assertThrows(Exception.class, () -> graph.setVertexWeight(-2, 10.0)).getMessage());
        assertEquals(AbstractGraph.MSG2_EXCEPTION, assertThrows(Exception.class, () -> graph.isDivergent(-1, 0, 0, 1)).getMessage());
        assertEquals(AbstractGraph.MSG2_EXCEPTION, assertThrows(Exception.class, () -> graph.isConvergent(0, 1, 3, 1)).getMessage());
        assertEquals(AbstractGraph.MSG2_EXCEPTION, assertThrows(Exception.class, () -> graph.isIncident(0, 1, 3)).getMessage());

        assertEquals(0, graph.getEdgeCount(), "operações inválidas não podem alterar o grafo");
    }

    // -------------------------------------------------------------
    // 6. Relações estruturais e predicados
    // -------------------------------------------------------------

    @Test
    @DisplayName("Verificações estruturais: isSuccessor, isPredecessor, isDivergent, isConvergent, isIncident, isEmptyGraph")
    public void testStructuralPredicates() throws Exception {
        printHeader("Relações Estruturais e Predicados");
        AdjacencyListGraph graph = new AdjacencyListGraph(4);

        assertTrue(graph.isEmptyGraph());

        graph.addEdge(0, 1);
        graph.addEdge(0, 2);
        assertFalse(graph.isEmptyGraph());

        // Seção 2.4: isSuccessor(u,v) e isPredecessor(u,v) retornam true quando existe u -> v
        assertTrue(graph.isSuccessor(0, 1));
        assertFalse(graph.isSuccessor(1, 0));
        assertTrue(graph.isPredecessor(0, 1));
        assertFalse(graph.isPredecessor(1, 0));

        // Divergência: 0->1 e 0->2 partem do mesmo vértice e ambas existem
        assertTrue(graph.isDivergent(0, 1, 0, 2));
        assertFalse(graph.isDivergent(0, 1, 0, 3), "(0,3) não existe");
        assertFalse(graph.isDivergent(0, 1, 0, 1), "mesma aresta");

        // Convergência: 0->2 e 1->2 chegam no mesmo vértice e ambas existem
        graph.addEdge(1, 2);
        assertTrue(graph.isConvergent(0, 2, 1, 2));
        assertFalse(graph.isConvergent(0, 1, 0, 2), "0->1 e 0->2 não chegam ao mesmo vértice");
        assertFalse(graph.isDivergent(0, 2, 1, 2), "0->2 e 1->2 não partem do mesmo vértice");
        assertFalse(graph.isConvergent(0, 2, 3, 2), "(3,2) não existe");

        // Incidência: exige aresta existente
        assertTrue(graph.isIncident(0, 1, 0));
        assertTrue(graph.isIncident(0, 1, 1));
        assertFalse(graph.isIncident(0, 1, 3));
        assertFalse(graph.isIncident(2, 3, 2), "(2,3) não existe");
    }

    // -------------------------------------------------------------
    // 7. Comportamentos específicos da representação por lista
    // -------------------------------------------------------------

    @Test
    @DisplayName("Lista: arestas de um vértice não aparecem nas listas dos outros")
    public void testEdgesAreIsolatedPerVertex() throws Exception {
        printHeader("Lista: isolamento entre as listas de adjacência");
        AdjacencyListGraph graph = new AdjacencyListGraph(4);
        graph.addEdge(0, 1);
        graph.addEdge(0, 2);

        assertEquals(2, graph.getVertexOutDegree(0));
        assertEquals(0, graph.getVertexOutDegree(1));
        assertEquals(0, graph.getVertexOutDegree(2));
        assertEquals(0, graph.getVertexOutDegree(3));
        assertFalse(graph.hasEdge(1, 0));
        assertFalse(graph.hasEdge(2, 0));
        assertFalse(graph.hasEdge(0, 3));
    }

    @Test
    @DisplayName("Lista: cada aresta guarda o seu próprio peso")
    public void testWeightsAreIndependentPerEdge() throws Exception {
        printHeader("Lista: pesos independentes por aresta");
        AdjacencyListGraph graph = new AdjacencyListGraph(3);
        graph.addEdge(0, 1);
        graph.addEdge(0, 2);
        graph.addEdge(1, 2);

        graph.setEdgeWeight(0, 1, 2.0);
        graph.setEdgeWeight(0, 2, 5.0);

        assertEquals(2.0, graph.getEdgeWeight(0, 1), 0.0001);
        assertEquals(5.0, graph.getEdgeWeight(0, 2), 0.0001);
        assertEquals(AbstractGraph.DEFAULT_EDGE_WEIGHT, graph.getEdgeWeight(1, 2), 0.0001);
    }

    @Test
    @DisplayName("Lista: aresta removida e recriada volta ao peso padrão")
    public void testRecreatedEdgeHasDefaultWeight() throws Exception {
        printHeader("Lista: recriar aresta removida");
        AdjacencyListGraph graph = new AdjacencyListGraph(3);
        graph.addEdge(0, 1);
        graph.setEdgeWeight(0, 1, 9.0);

        graph.removeEdge(0, 1);
        graph.addEdge(0, 1);

        assertEquals(AbstractGraph.DEFAULT_EDGE_WEIGHT, graph.getEdgeWeight(0, 1), 0.0001);
        assertEquals(1, graph.getEdgeCount());
    }

    @Test
    @DisplayName("Lista: grafo esparso grande mantém contadores e consultas corretos")
    public void testLargeSparseGraph() throws Exception {
        printHeader("Lista: grafo esparso com 2000 vértices (ciclo)");
        int n = 2000;
        AdjacencyListGraph graph = new AdjacencyListGraph(n);
        for (int i = 0; i < n; i++) {
            graph.addEdge(i, (i + 1) % n);
        }

        assertEquals(n, graph.getVertexCount());
        assertEquals(n, graph.getEdgeCount());
        assertTrue(graph.isConnected());
        assertFalse(graph.isCompleteGraph());
        for (int i = 0; i < n; i++) {
            assertTrue(graph.hasEdge(i, (i + 1) % n));
            assertFalse(graph.hasEdge((i + 1) % n, i));
            assertEquals(1, graph.getVertexOutDegree(i));
            assertEquals(1, graph.getVertexInDegree(i));
        }
    }

    // -------------------------------------------------------------
    // 8. Conectividade fraca, completude direcionada e Gephi (T1.4 / T2.1)
    // -------------------------------------------------------------

    @Test
    @DisplayName("isConnected: grafo com dois componentes não deve ser considerado conectado")
    public void testIsConnectedDetectsTwoComponents() throws Exception {
        AdjacencyListGraph graph = new AdjacencyListGraph(4);
        graph.addEdge(0, 1);
        graph.addEdge(1, 0);
        graph.addEdge(2, 3); // componentes {0,1} e {2,3}: 3 arestas, mas desconexo
        assertFalse(graph.isConnected());
    }

    @Test
    @DisplayName("isConnected: cadeia 0->1<-2->3 é fracamente conectada (orientação ignorada)")
    public void testIsConnectedWeakChain() throws Exception {
        AdjacencyListGraph graph = new AdjacencyListGraph(4);
        graph.addEdge(0, 1);
        graph.addEdge(2, 1);
        graph.addEdge(2, 3);
        assertTrue(graph.isConnected());
    }

    @Test
    @DisplayName("isCompleteGraph: todas as arestas (u,v) e (v,u) entre vértices distintos")
    public void testIsCompleteGraphDirected() throws Exception {
        AdjacencyListGraph complete = new AdjacencyListGraph(3);
        for (int u = 0; u < 3; u++) {
            for (int v = 0; v < 3; v++) {
                if (u != v) {
                    complete.addEdge(u, v);
                }
            }
        }
        assertTrue(complete.isCompleteGraph());

        AdjacencyListGraph incomplete = new AdjacencyListGraph(3);
        incomplete.addEdge(0, 1);
        incomplete.addEdge(1, 0);
        incomplete.addEdge(1, 2);
        incomplete.addEdge(2, 1);
        assertFalse(incomplete.isCompleteGraph());
    }

    @Test
    @DisplayName("exportToGEPHI gera GEXF 1.3 válido com pesos e direções")
    public void testExportToGephi(@TempDir Path tempDir) throws Exception {
        AdjacencyListGraph graph = new AdjacencyListGraph(2);
        graph.setVertexWeight(1, 3.25);
        graph.addEdge(0, 1);
        graph.setEdgeWeight(0, 1, 6.0);

        Path output = tempDir.resolve("list.gexf");
        graph.exportToGEPHI(output.toString(), Map.of(0, "devA", 1, "devB"));

        String xml = Files.readString(output);
        assertTrue(xml.contains("<gexf xmlns=\"http://gexf.net/1.3\" version=\"1.3\">"));
        assertTrue(xml.contains("defaultedgetype=\"directed\""));
        assertTrue(xml.contains("id=\"0\" label=\"devA\""));
        assertTrue(xml.contains("id=\"1\" label=\"devB\""));
        assertTrue(xml.contains("value=\"3.25\""));
        assertTrue(xml.contains("source=\"0\" target=\"1\" weight=\"6.0\""));
    }
}
