package br.pucminas.grafos.model.algorithms;

import br.pucminas.grafos.model.graph.AbstractGraph;
import br.pucminas.grafos.model.graph.AdjacencyListGraph;
import br.pucminas.grafos.model.graph.AdjacencyMatrixGraph;
import java.util.Random;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

public class PageRankTest {

    private static final double D = PageRank.DEFAULT_DAMPING;

    private static AbstractGraph graph(int n, int[][] edges) throws Exception {
        AbstractGraph graph = new AdjacencyListGraph(n);
        for (int[] edge : edges) {
            graph.addEdge(edge[0], edge[1]);
        }
        return graph;
    }

    /**
     * Solução exata pelo sistema linear (I - d·Pᵀ)·x = (1 - d)/n, em que P é a matriz de transição
     * (vértices sem saída vão para todos com probabilidade 1/n). Resolvido por eliminação de Gauss.
     */
    private static double[] exact(AbstractGraph graph, boolean[] active) throws Exception {
        int total = graph.getVertexCount();
        int[] index = new int[total];
        int n = 0;
        for (int v = 0; v < total; v++) {
            index[v] = active[v] ? n++ : -1;
        }
        double[][] a = new double[n][n + 1];
        for (int i = 0; i < n; i++) {
            a[i][i] = 1;
            a[i][n] = (1 - D) / n;
        }
        for (int u = 0; u < total; u++) {
            if (!active[u]) {
                continue;
            }
            int out = 0;
            for (int v : graph.getOutNeighbors(u)) {
                if (active[v]) {
                    out++;
                }
            }
            for (int v = 0; v < total; v++) {
                if (!active[v]) {
                    continue;
                }
                double p = out == 0 ? 1.0 / n : (graph.hasEdge(u, v) ? 1.0 / out : 0);
                a[index[v]][index[u]] -= D * p;
            }
        }
        for (int col = 0; col < n; col++) {
            int pivot = col;
            for (int row = col + 1; row < n; row++) {
                if (Math.abs(a[row][col]) > Math.abs(a[pivot][col])) {
                    pivot = row;
                }
            }
            double[] swap = a[col];
            a[col] = a[pivot];
            a[pivot] = swap;
            for (int row = 0; row < n; row++) {
                if (row != col) {
                    double factor = a[row][col] / a[col][col];
                    for (int k = col; k <= n; k++) {
                        a[row][k] -= factor * a[col][k];
                    }
                }
            }
        }
        double[] result = new double[total];
        for (int v = 0; v < total; v++) {
            if (active[v]) {
                result[v] = a[index[v]][n] / a[index[v]][index[v]];
            }
        }
        return result;
    }

    @Test
    @DisplayName("Ciclo: todos os vértices têm a mesma pontuação")
    public void testCycleIsUniform() throws Exception {
        PageRank.Result result = PageRank.compute(graph(4, new int[][] {{0, 1}, {1, 2}, {2, 3}, {3, 0}}));
        assertTrue(result.converged());
        for (double score : result.scores()) {
            assertEquals(0.25, score, 1e-9);
        }
    }

    @Test
    @DisplayName("Vértice do qual todos dependem fica em primeiro")
    public void testHubIsFirst() throws Exception {
        PageRank.Result result = PageRank.compute(graph(5, new int[][] {{1, 0}, {2, 0}, {3, 0}, {4, 0}, {4, 1}}));
        double[] s = result.scores();
        for (int v = 1; v < 5; v++) {
            assertTrue(s[0] > s[v], "vértice 0 deveria vencer o " + v);
        }
        assertTrue(s[1] > s[2], "o 1 recebe do 4, o 2 não recebe de ninguém");
    }

    @Test
    @DisplayName("Grafos aleatórios: igual à solução exata do sistema linear, e soma 1")
    public void testMatchesExactSolution() throws Exception {
        Random random = new Random(42);
        for (int trial = 0; trial < 200; trial++) {
            int n = 2 + random.nextInt(25);
            double density = random.nextDouble() * 0.4;
            AbstractGraph graph = trial % 2 == 0 ? new AdjacencyListGraph(n) : new AdjacencyMatrixGraph(n);
            for (int u = 0; u < n; u++) {
                for (int v = 0; v < n; v++) {
                    if (u != v && random.nextDouble() < density) {
                        graph.addEdge(u, v);
                    }
                }
            }
            boolean[] active = new boolean[n];
            for (int v = 0; v < n; v++) {
                active[v] = trial % 3 != 0 || random.nextDouble() < 0.8;
            }
            active[0] = true;
            PageRank.Result result = PageRank.compute(graph, v -> active[v], D, 1e-13, 10_000, null);
            double[] expected = exact(graph, active);
            double sum = 0;
            for (int v = 0; v < n; v++) {
                assertEquals(expected[v], result.scores()[v], 1e-9, "tentativa " + trial + ", vértice " + v);
                sum += result.scores()[v];
                if (!active[v]) {
                    assertEquals(0.0, result.scores()[v]);
                }
            }
            assertEquals(1.0, sum, 1e-9);
            assertTrue(result.converged());
        }
    }

    @Test
    @DisplayName("Começar da pontuação anterior chega ao mesmo resultado")
    public void testWarmStart() throws Exception {
        AbstractGraph graph = graph(6, new int[][] {{0, 1}, {1, 2}, {2, 0}, {3, 2}, {4, 3}, {5, 4}, {5, 0}});
        double[] cold = PageRank.compute(graph).scores();
        double[] guess = {0.5, 0.1, 0.1, 0.1, 0.1, 0.1};
        PageRank.Result warm = PageRank.compute(graph, v -> true, D, PageRank.DEFAULT_TOLERANCE, 1000, guess);
        for (int v = 0; v < 6; v++) {
            assertEquals(cold[v], warm.scores()[v], 1e-9);
        }
    }

    @Test
    @DisplayName("Sem vértices ativos, ou com parâmetros inválidos")
    public void testEdgeCases() throws Exception {
        AbstractGraph graph = graph(3, new int[][] {{0, 1}});
        PageRank.Result none = PageRank.compute(graph, v -> false, D, 1e-10, 100, null);
        assertEquals(0, none.iterations());
        assertArrayEquals(new double[3], none.scores());
        assertThrows(IllegalArgumentException.class, () -> PageRank.compute(graph, v -> true, 1.5, 1e-10, 100, null));
        assertThrows(IllegalArgumentException.class, () -> PageRank.compute(graph, v -> true, D, 0, 100, null));
        assertThrows(IllegalArgumentException.class, () -> PageRank.compute(graph, v -> true, D, 1e-10, 0, null));
        assertThrows(IllegalArgumentException.class, () -> PageRank.compute(graph, v -> true, D, 1e-10, 10, new double[2]));
    }
}
