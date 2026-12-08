package br.pucminas.grafos.model.graph;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

public class AdjacencyMatrixGraphTest {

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

        AdjacencyMatrixGraph g1 = new AdjacencyMatrixGraph(1);
        assertEquals(1, g1.getVertexCount());
        assertEquals(0, g1.getEdgeCount());

        AdjacencyMatrixGraph g4 = new AdjacencyMatrixGraph(4);
        assertEquals(4, g4.getVertexCount());
        assertEquals(0, g4.getEdgeCount());
    }

    @Test
    @DisplayName("Caso Extremo: Criação com 0 ou vértices negativos deve lançar exceção")
    public void testCreateGraphZeroOrNegative() {
        printHeader("Caso Extremo: Criação com 0 e vértices negativos");

        for (int n : new int[] {0, -1, -50}) {
            Exception ex = assertThrows(Exception.class, () -> new AdjacencyMatrixGraph(n));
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
        AdjacencyMatrixGraph graph = new AdjacencyMatrixGraph(3);
        graph.addEdge(0, 1);

        assertTrue(graph.hasEdge(0, 1));
        assertFalse(graph.hasEdge(1, 0));
        assertEquals(1, graph.getEdgeCount());
    }

    @Test
    @DisplayName("Idempotência: adicionar aresta repetida não duplica aresta nem altera o peso")
    public void testAddDuplicateEdgeIsIdempotent() throws Exception {
        printHeader("Idempotência: Adição de Aresta Duplicada");
        AdjacencyMatrixGraph graph = new AdjacencyMatrixGraph(3);

        graph.addEdge(0, 1);
        graph.setEdgeWeight(0, 1, 4.5);

        assertDoesNotThrow(() -> graph.addEdge(0, 1));
        assertEquals(1, graph.getEdgeCount());
        assertEquals(4.5, graph.getEdgeWeight(0, 1), 0.0001);
        assertEquals(1, graph.getVertexOutDegree(0));
        assertEquals(1, graph.getVertexInDegree(1));
    }

    @Test
    @DisplayName("Caso Extremo: Adicionar laço (self-loop u -> u) deve lançar exceção")
    public void testSelfLoopThrowsException() throws Exception {
        printHeader("Caso Extremo: Bloqueio de Laços (u -> u)");
        AdjacencyMatrixGraph graph = new AdjacencyMatrixGraph(3);

        Exception ex = assertThrows(Exception.class, () -> graph.addEdge(1, 1));
        assertEquals(AbstractGraph.MSG6_EXCEPTION, ex.getMessage());
        assertEquals(0, graph.getEdgeCount());
    }

    @Test
    @DisplayName("Remover aresta existente e consultar após remoção")
    public void testRemoveEdge() throws Exception {
        printHeader("Remoção de Aresta Existente");
        AdjacencyMatrixGraph graph = new AdjacencyMatrixGraph(3);
        graph.addEdge(0, 2);
        graph.removeEdge(0, 2);

        assertFalse(graph.hasEdge(0, 2));
        assertEquals(0, graph.getEdgeCount());
    }

    @Test
    @DisplayName("Caso Extremo: Remover aresta inexistente deve lançar exceção")
    public void testRemoveNonExistentEdgeThrowsException() throws Exception {
        printHeader("Caso Extremo: Remoção de Aresta Inexistente");
        AdjacencyMatrixGraph graph = new AdjacencyMatrixGraph(3);

        Exception ex = assertThrows(Exception.class, () -> graph.removeEdge(0, 1));
        assertEquals(AbstractGraph.MSG4_EXCEPTION, ex.getMessage());
    }

    // -------------------------------------------------------------
    // 3. Pesos de arestas e vértices
    // -------------------------------------------------------------

    @Test
    @DisplayName("Manipulação e consulta de pesos de arestas")
    public void testEdgeWeights() throws Exception {
        printHeader("Pesos de Arestas: Padrão, Atualização e Consulta");
        AdjacencyMatrixGraph graph = new AdjacencyMatrixGraph(3);
        graph.addEdge(1, 2);

        assertEquals(AbstractGraph.DEFAULT_EDGE_WEIGHT, graph.getEdgeWeight(1, 2));
        graph.setEdgeWeight(1, 2, 7.85);
        assertEquals(7.85, graph.getEdgeWeight(1, 2), 0.0001);
    }

    @Test
    @DisplayName("Caso Extremo: Consultar ou alterar peso de aresta inexistente deve lançar exceção")
    public void testEdgeWeightsNonExistentThrowsException() throws Exception {
        printHeader("Caso Extremo: Pesos em Aresta Inexistente");
        AdjacencyMatrixGraph graph = new AdjacencyMatrixGraph(3);

        Exception exGet = assertThrows(Exception.class, () -> graph.getEdgeWeight(0, 1));
        assertEquals(AbstractGraph.MSG1_EXCEPTION, exGet.getMessage());

        Exception exSet = assertThrows(Exception.class, () -> graph.setEdgeWeight(0, 1, 5.0));
        assertEquals(AbstractGraph.MSG1_EXCEPTION, exSet.getMessage());
    }

    @Test
    @DisplayName("Manipulação e consulta de pesos de vértices")
    public void testVertexWeights() throws Exception {
        printHeader("Pesos de Vértices: Padrão e Atualização");
        AdjacencyMatrixGraph graph = new AdjacencyMatrixGraph(3);

        assertEquals(AbstractGraph.DEFAULT_VERTEX_WEIGHT, graph.getVertexWeight(0));
        graph.setVertexWeight(0, 15.75);
        assertEquals(15.75, graph.getVertexWeight(0), 0.0001);
    }

    // -------------------------------------------------------------
    // 4. Graus de entrada e saída (in-degree e out-degree)
    // -------------------------------------------------------------

    @Test
    @DisplayName("Cálculo de In-Degree e Out-Degree")
    public void testVertexDegrees() throws Exception {
        printHeader("Graus de Entrada (In) e Saída (Out)");
        AdjacencyMatrixGraph graph = new AdjacencyMatrixGraph(4);
        graph.addEdge(0, 1);
        graph.addEdge(2, 1);
        graph.addEdge(3, 1);
        graph.addEdge(1, 0);
        graph.addEdge(1, 2);

        assertEquals(3, graph.getVertexInDegree(1));
        assertEquals(2, graph.getVertexOutDegree(1));
        assertEquals(1, graph.getVertexInDegree(0));
        assertEquals(1, graph.getVertexOutDegree(0));
    }

    // -------------------------------------------------------------
    // 5. Casos Extremos de Limites de Índices (Fronteira)
    // -------------------------------------------------------------

    @Test
    @DisplayName("Casos Extremos de Fronteira: Índices negativos ou maiores/iguais a numVertex")
    public void testBoundaryVertexIndices() throws Exception {
        printHeader("Casos Extremos: Acesso com Índices Fora dos Limites (< 0 ou >= N)");
        AdjacencyMatrixGraph graph = new AdjacencyMatrixGraph(3);

        assertFalse(graph.hasVertex(-1));
        assertFalse(graph.hasVertex(3));

        assertThrows(Exception.class, () -> graph.addEdge(-1, 0));
        assertThrows(Exception.class, () -> graph.addEdge(0, 3));
        assertThrows(Exception.class, () -> graph.hasEdge(-1, 2));
        assertThrows(Exception.class, () -> graph.getVertexInDegree(5));
        assertThrows(Exception.class, () -> graph.getVertexOutDegree(-1));
        assertThrows(Exception.class, () -> graph.getVertexWeight(3));
        assertThrows(Exception.class, () -> graph.setVertexWeight(-2, 10.0));
        assertThrows(Exception.class, () -> graph.isDivergent(-1, 0, 0, 1));
        assertThrows(Exception.class, () -> graph.isConvergent(0, 1, 0, 3));
        assertThrows(Exception.class, () -> graph.isIncident(0, 1, 3));
    }

    // -------------------------------------------------------------
    // 6. Relações Estruturais e Predicados
    // -------------------------------------------------------------

    @Test
    @DisplayName("Verificações estruturais: isSuccessor, isPredecessor, isDivergent, isConvergent, isIncident, isEmptyGraph")
    public void testStructuralPredicates() throws Exception {
        printHeader("Relações Estruturais e Predicados");
        AdjacencyMatrixGraph graph = new AdjacencyMatrixGraph(4);

        assertTrue(graph.isEmptyGraph());

        graph.addEdge(0, 1);
        graph.addEdge(0, 2);
        assertFalse(graph.isEmptyGraph());

        // Seção 2.4: isSuccessor(u,v) e isPredecessor(u,v) retornam true quando existe u -> v
        assertTrue(graph.isSuccessor(0, 1));
        assertFalse(graph.isSuccessor(1, 0));
        assertTrue(graph.isPredecessor(0, 1));
        assertFalse(graph.isPredecessor(1, 0));

        // Divergência: arestas existentes com mesma origem
        assertTrue(graph.isDivergent(0, 1, 0, 2));
        assertFalse(graph.isDivergent(0, 1, 0, 1), "mesma aresta não forma par divergente");
        assertFalse(graph.isDivergent(0, 1, 0, 3), "(0,3) não existe");

        // Convergência: arestas existentes com mesmo destino
        graph.addEdge(1, 2);
        assertTrue(graph.isConvergent(0, 2, 1, 2));
        assertFalse(graph.isConvergent(0, 2, 0, 2), "mesma aresta não forma par convergente");
        assertFalse(graph.isConvergent(0, 2, 3, 2), "(3,2) não existe");

        // Incidência: exige aresta existente
        assertTrue(graph.isIncident(0, 1, 0));
        assertTrue(graph.isIncident(0, 1, 1));
        assertFalse(graph.isIncident(0, 1, 3));
        assertFalse(graph.isIncident(2, 3, 2), "(2,3) não existe");
    }

    @Test
    @DisplayName("Conectividade fraca: componente único, dois componentes, triângulo + isolado e grafo de 1 vértice")
    public void testWeakConnectivity() throws Exception {
        printHeader("Conectividade Fraca");
        assertTrue(new AdjacencyMatrixGraph(1).isConnected());

        AdjacencyMatrixGraph disconnected = new AdjacencyMatrixGraph(4);
        disconnected.addEdge(0, 1);
        disconnected.addEdge(1, 2);
        disconnected.addEdge(2, 0); // triângulo + vértice 3 isolado (3 arestas >= n-1, mas desconexo)
        assertFalse(disconnected.isConnected());

        AdjacencyMatrixGraph weakChain = new AdjacencyMatrixGraph(4);
        weakChain.addEdge(0, 1);
        weakChain.addEdge(2, 1);
        weakChain.addEdge(2, 3);
        assertTrue(weakChain.isConnected());

        weakChain.removeEdge(2, 1);
        assertFalse(weakChain.isConnected());
    }

    @Test
    @DisplayName("Completude direcionada: exige todas as n*(n-1) arestas entre pares distintos")
    public void testCompleteDirectedGraph() throws Exception {
        printHeader("Completude Direcionada");
        assertTrue(new AdjacencyMatrixGraph(1).isCompleteGraph());

        AdjacencyMatrixGraph complete = new AdjacencyMatrixGraph(3);
        for (int u = 0; u < 3; u++) {
            for (int v = 0; v < 3; v++) {
                if (u != v) {
                    complete.addEdge(u, v);
                }
            }
        }
        assertTrue(complete.isCompleteGraph());

        complete.removeEdge(2, 1);
        assertFalse(complete.isCompleteGraph());
    }

    @Test
    @DisplayName("Exportação para Gephi (GEXF 1.3) preserva direções, pesos e rótulos")
    public void testExportToGephi(@TempDir Path tempDir) throws Exception {
        printHeader("Exportação GEXF");
        AdjacencyMatrixGraph graph = new AdjacencyMatrixGraph(3);
        graph.setVertexWeight(0, 2.5);
        graph.addEdge(0, 1);
        graph.setEdgeWeight(0, 1, 5.0);
        graph.addEdge(1, 2);

        Path output = tempDir.resolve("nested/matrix.gexf");
        graph.exportToGEPHI(output.toString(), Map.of(0, "alice & bob", 1, "carol"));

        assertTrue(Files.exists(output));
        String xml = Files.readString(output);
        assertTrue(xml.contains("defaultedgetype=\"directed\""));
        assertTrue(xml.contains("label=\"alice &amp; bob\""));
        assertTrue(xml.contains("label=\"carol\""));
        assertTrue(xml.contains("label=\"2\""));
        assertTrue(xml.contains("value=\"2.5\""));
        assertTrue(xml.contains("source=\"0\" target=\"1\" weight=\"5.0\""));
        assertTrue(xml.contains("source=\"1\" target=\"2\" weight=\"1.0\""));

        assertThrows(Exception.class, () -> graph.exportToGEPHI("   "));
    }

    // -------------------------------------------------------------
    // 7. Visualização da Matriz com Inputs e Outputs
    // -------------------------------------------------------------

    @Test
    @DisplayName("Visualização da matriz de adjacência antes e depois das operações")
    public void testViewMatrixVisual() throws Exception {
        printHeader("Visualização da Matriz de Adjacência");
        AdjacencyMatrixGraph graph = new AdjacencyMatrixGraph(3);
        graph.addEdge(0, 1);
        graph.addEdge(1, 2);
        graph.addEdge(2, 0);
        graph.setEdgeWeight(1, 2, 9.5);
        graph.removeEdge(0, 1);
        assertDoesNotThrow(graph::viewMatrix);
    }
}
