package br.pucminas.grafos.model.algorithms;

import br.pucminas.grafos.model.graph.AbstractGraph;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.IntPredicate;

/**
 * Menor caminho (em número de arestas) por busca em largura.
 *
 * <p>Usado para saber se uma aresta {@code u → v} fecha um ciclo (existe caminho de {@code v} até
 * {@code u}) e para mostrar o menor ciclo como exemplo. Reaproveita os vetores entre chamadas, então
 * cada busca só custa o que ela visita.
 */
public final class ShortestPath {

    private final AbstractGraph graph;
    private int[] visitedStamp;
    private int[] parent;
    private int[] queue;
    private int stamp;

    public ShortestPath(AbstractGraph graph) {
        this.graph = graph;
        int n = graph.getVertexCount();
        visitedStamp = new int[n];
        parent = new int[n];
        queue = new int[n];
    }

    /**
     * Menor caminho de {@code from} até {@code to}, passando só por vértices permitidos.
     *
     * @return os vértices do caminho, de {@code from} a {@code to}, ou lista vazia se não houver
     */
    public List<Integer> find(int from, int to, IntPredicate allowed) throws Exception {
        if (from == to) {
            return List.of(from);
        }
        stamp++;
        int head = 0;
        int tail = 0;
        queue[tail++] = from;
        visitedStamp[from] = stamp;
        parent[from] = -1;
        while (head < tail) {
            int v = queue[head++];
            for (int w : graph.getOutNeighbors(v)) {
                if (visitedStamp[w] == stamp || !allowed.test(w)) {
                    continue;
                }
                visitedStamp[w] = stamp;
                parent[w] = v;
                if (w == to) {
                    List<Integer> path = new ArrayList<>();
                    for (int x = to; x != -1; x = parent[x]) {
                        path.add(x);
                    }
                    Collections.reverse(path);
                    return path;
                }
                queue[tail++] = w;
            }
        }
        return List.of();
    }

    /** Menor caminho sem restrição de vértices. */
    public List<Integer> find(int from, int to) throws Exception {
        return find(from, to, v -> true);
    }
}
