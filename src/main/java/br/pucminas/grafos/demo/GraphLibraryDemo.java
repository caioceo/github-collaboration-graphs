package br.pucminas.grafos.demo;

import br.pucminas.grafos.model.graph.AbstractGraph;
import br.pucminas.grafos.model.graph.AdjacencyListGraph;
import br.pucminas.grafos.model.graph.AdjacencyMatrixGraph;
import java.nio.file.Path;
import java.util.Map;

/**
 * Aplicação separada de demonstração da biblioteca de grafos (Etapa 1 - T2.2).
 *
 * <p>Executa o mesmo roteiro completo em {@link AdjacencyMatrixGraph} e {@link AdjacencyListGraph},
 * cobrindo todas as operações da API obrigatória (seções 2.3 a 2.5 do enunciado).
 * Depende exclusivamente do pacote {@code br.pucminas.grafos.model.graph}.
 */
public final class GraphLibraryDemo {

    private GraphLibraryDemo() {
    }

    public static void main(String[] args) {
        Path outputDir = args.length > 0 ? Path.of(args[0]) : Path.of("data", "gephi");
        try {
            demonstrateRepresentation(
                    "AdjacencyMatrixGraph (Matriz de Adjacência)",
                    new AdjacencyMatrixGraph(4),
                    new AdjacencyMatrixGraph(3),
                    outputDir.resolve("demo_matrix.gexf"));

            demonstrateRepresentation(
                    "AdjacencyListGraph (Lista de Adjacência)",
                    new AdjacencyListGraph(4),
                    new AdjacencyListGraph(3),
                    outputDir.resolve("demo_list.gexf"));
        } catch (Exception e) {
            System.err.println("Erro inesperado na demonstração: " + e.getMessage());
            System.exit(1);
        }
    }

    private static void demonstrateRepresentation(
            String title,
            AbstractGraph graph,
            AbstractGraph completeDemo,
            Path gephiOutput) throws Exception {
        System.out.println("============================================================");
        System.out.println("DEMONSTRAÇÃO: " + title);
        System.out.println("============================================================");

        // 1. Criação e estado inicial
        System.out.printf("1. Estado inicial -> vértices=%d, arestas=%d, isEmptyGraph=%b, isConnected=%b%n",
                graph.getVertexCount(), graph.getEdgeCount(), graph.isEmptyGraph(), graph.isConnected());

        // 2. Validação de criação inválida
        try {
            if (graph instanceof AdjacencyMatrixGraph) {
                new AdjacencyMatrixGraph(0);
            } else {
                new AdjacencyListGraph(0);
            }
        } catch (Exception e) {
            System.out.println("   [OK] Criação com 0 vértices bloqueada: " + e.getMessage());
        }

        // 3. Inserção, direcionalidade e idempotência
        graph.addEdge(0, 1);
        graph.addEdge(0, 2);
        graph.addEdge(1, 2);
        graph.setEdgeWeight(0, 1, 5.0);
        graph.addEdge(0, 1); // chamada repetida (idempotente)
        System.out.printf("2. Arestas (0->1, 0->2, 1->2) inseridas + repetição (0->1):%n");
        System.out.printf("   hasEdge(0,1)=%b, hasEdge(1,0)=%b, edgeCount=%d, weight(0,1)=%.1f%n",
                graph.hasEdge(0, 1), graph.hasEdge(1, 0), graph.getEdgeCount(), graph.getEdgeWeight(0, 1));

        // 4. Exceções em operações proibidas/inconsistentes
        expectException("Laço (1->1)", () -> graph.addEdge(1, 1));
        expectException("Índice inválido (-1->0)", () -> graph.addEdge(-1, 0));
        expectException("Peso de aresta inexistente (3->0)", () -> graph.getEdgeWeight(3, 0));
        expectException("Remoção de aresta inexistente (3->0)", () -> graph.removeEdge(3, 0));

        // 5. Pesos de vértices e arestas
        graph.setVertexWeight(0, 10.5);
        graph.setEdgeWeight(0, 2, 2.5);
        graph.setEdgeWeight(1, 2, 4.0);
        System.out.printf("3. Pesos -> vertexWeight(0)=%.1f, vertexWeight(1)=%.1f (padrão), edgeWeight(1,2)=%.1f%n",
                graph.getVertexWeight(0), graph.getVertexWeight(1), graph.getEdgeWeight(1, 2));

        // 6. Graus de entrada e saída
        System.out.printf("4. Graus -> v0(in=%d, out=%d), v1(in=%d, out=%d), v2(in=%d, out=%d)%n",
                graph.getVertexInDegree(0), graph.getVertexOutDegree(0),
                graph.getVertexInDegree(1), graph.getVertexOutDegree(1),
                graph.getVertexInDegree(2), graph.getVertexOutDegree(2));

        // 7. Relações entre vértices e arestas
        System.out.printf("5. Predicados -> isSuccessor(0,1)=%b, isPredecessor(0,1)=%b, isPredecessor(1,0)=%b%n",
                graph.isSuccessor(0, 1), graph.isPredecessor(0, 1), graph.isPredecessor(1, 0));
        System.out.printf("   isDivergent(0,1, 0,2)=%b, isConvergent(0,2, 1,2)=%b, isIncident(0,1, 1)=%b, isIncident(0,1, 3)=%b%n",
                graph.isDivergent(0, 1, 0, 2),
                graph.isConvergent(0, 2, 1, 2),
                graph.isIncident(0, 1, 1),
                graph.isIncident(0, 1, 3));

        // 8. Conectividade fraca (vértice 3 ainda isolado vs conectado por 3->2)
        System.out.printf("6. Conectividade fraca -> com vértice 3 isolado: %b", graph.isConnected());
        graph.addEdge(3, 2);
        graph.setEdgeWeight(3, 2, 3.0);
        System.out.printf(" | após adicionar (3->2): %b%n", graph.isConnected());

        // 9. Completude direcionada em grafo separado de 3 vértices
        for (int u = 0; u < 3; u++) {
            for (int v = 0; v < 3; v++) {
                if (u != v) {
                    completeDemo.addEdge(u, v);
                }
            }
        }
        System.out.printf("7. Completude direcionada -> grafo principal (4v, %da): %b | grafo completo (3v, %da): %b%n",
                graph.getEdgeCount(), graph.isCompleteGraph(),
                completeDemo.getEdgeCount(), completeDemo.isCompleteGraph());

        // 10. Exportação para Gephi antes da remoção
        Map<Integer, String> labels = Map.of(0, "Alice", 1, "Bob", 2, "Carol", 3, "Dave");
        graph.exportToGEPHI(gephiOutput.toString(), labels);
        System.out.println("8. Exportação GEXF concluída em: " + gephiOutput.toAbsolutePath());

        // 11. Remoção de aresta e consistência final
        graph.removeEdge(0, 1);
        System.out.printf("9. Após removeEdge(0,1) -> hasEdge(0,1)=%b, edgeCount=%d, outDegree(0)=%d, inDegree(1)=%d%n%n",
                graph.hasEdge(0, 1), graph.getEdgeCount(), graph.getVertexOutDegree(0), graph.getVertexInDegree(1));
    }

    @FunctionalInterface
    private interface ThrowingAction {
        void run() throws Exception;
    }

    private static void expectException(String label, ThrowingAction action) {
        try {
            action.run();
            throw new IllegalStateException("Esperava exceção em: " + label);
        } catch (Exception e) {
            System.out.println("   [OK] Exceção esperada (" + label + "): " + e.getMessage());
        }
    }
}
