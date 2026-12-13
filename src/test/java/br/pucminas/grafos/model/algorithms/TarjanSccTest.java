package br.pucminas.grafos.model.algorithms;

import br.pucminas.grafos.model.graph.AbstractGraph;
import br.pucminas.grafos.model.graph.AdjacencyListGraph;
import br.pucminas.grafos.model.graph.AdjacencyMatrixGraph;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

public class TarjanSccTest {

    private static AbstractGraph graph(int n, int[][] edges) throws Exception {
        AbstractGraph graph = new AdjacencyListGraph(n);
        for (int[] edge : edges) {
            graph.addEdge(edge[0], edge[1]);
        }
        return graph;
    }

    private static Set<List<Integer>> asSet(List<List<Integer>> components) {
        return new HashSet<>(components);
    }

    @Test
    @DisplayName("Exemplo clássico (Cormen et al., figura de componentes fortemente conexos)")
    public void testTextbookExample() throws Exception {
        // a=0 b=1 c=2 d=3 e=4 f=5 g=6 h=7 (o laço h→h do livro fica de fora: a biblioteca não aceita laços)
        AbstractGraph g = graph(8, new int[][] {
            {0, 1}, {1, 2}, {1, 4}, {1, 5}, {2, 3}, {2, 6}, {3, 2}, {3, 7},
            {4, 0}, {4, 5}, {5, 6}, {6, 5}, {6, 7}
        });
        TarjanScc.Result result = TarjanScc.compute(g);
        assertEquals(Set.of(List.of(0, 1, 4), List.of(2, 3), List.of(5, 6), List.of(7)), asSet(result.components()));
        assertEquals(3, result.cyclic().size());
    }

    @Test
    @DisplayName("Grafo sem ciclos: cada vértice é um componente, em ordem topológica reversa")
    public void testAcyclic() throws Exception {
        AbstractGraph g = graph(4, new int[][] {{0, 1}, {1, 2}, {0, 3}, {3, 2}});
        TarjanScc.Result result = TarjanScc.compute(g);
        assertEquals(4, result.components().size());
        assertTrue(result.cyclic().isEmpty());
        // quem é dependência aparece antes de quem depende dele
        assertTrue(result.componentOf()[2] < result.componentOf()[1]);
        assertTrue(result.componentOf()[1] < result.componentOf()[0]);
    }

    @Test
    @DisplayName("Grafos aleatórios: mesmo resultado que a força bruta pelo fecho transitivo")
    public void testMatchesBruteForce() throws Exception {
        Random random = new Random(7);
        for (int trial = 0; trial < 300; trial++) {
            int n = 1 + random.nextInt(30);
            double density = random.nextDouble() * 0.25;
            AbstractGraph g = trial % 2 == 0 ? new AdjacencyListGraph(n) : new AdjacencyMatrixGraph(n);
            boolean[][] reach = new boolean[n][n];
            for (int u = 0; u < n; u++) {
                reach[u][u] = true;
                for (int v = 0; v < n; v++) {
                    if (u != v && random.nextDouble() < density) {
                        g.addEdge(u, v);
                        reach[u][v] = true;
                    }
                }
            }
            boolean[] active = new boolean[n];
            for (int v = 0; v < n; v++) {
                active[v] = trial % 4 != 0 || random.nextDouble() < 0.7;
                if (!active[v]) {
                    for (int w = 0; w < n; w++) {
                        reach[v][w] = reach[w][v] = v == w;
                    }
                }
            }
            for (int k = 0; k < n; k++) {
                for (int i = 0; i < n; i++) {
                    for (int j = 0; j < n; j++) {
                        reach[i][j] |= reach[i][k] && reach[k][j];
                    }
                }
            }
            TarjanScc.Result result = TarjanScc.compute(g, v -> active[v]);
            for (int u = 0; u < n; u++) {
                if (!active[u]) {
                    assertEquals(-1, result.componentOf()[u]);
                    continue;
                }
                for (int v = 0; v < n; v++) {
                    if (active[v]) {
                        boolean together = result.componentOf()[u] == result.componentOf()[v];
                        assertEquals(reach[u][v] && reach[v][u], together, "tentativa " + trial + ": " + u + "," + v);
                    }
                }
            }
        }
    }

    @Test
    @DisplayName("Ciclo com 200 mil vértices não estoura a pilha")
    public void testLargeCycleIterative() throws Exception {
        int n = 200_000;
        AbstractGraph g = new AdjacencyListGraph(n);
        for (int v = 0; v < n; v++) {
            g.addEdge(v, (v + 1) % n);
        }
        TarjanScc.Result result = TarjanScc.compute(g);
        assertEquals(1, result.components().size());
        assertEquals(n, result.components().get(0).size());
    }

    @Test
    @DisplayName("Menor caminho por busca em largura")
    public void testShortestPath() throws Exception {
        AbstractGraph g = graph(6, new int[][] {{0, 1}, {1, 2}, {2, 3}, {0, 4}, {4, 3}, {3, 5}});
        ShortestPath bfs = new ShortestPath(g);
        assertEquals(List.of(0, 4, 3), bfs.find(0, 3));
        assertEquals(List.of(0, 1, 2, 3), bfs.find(0, 3, v -> v != 4));
        assertEquals(List.of(), bfs.find(5, 0));
        assertEquals(List.of(2), bfs.find(2, 2));
    }
}
