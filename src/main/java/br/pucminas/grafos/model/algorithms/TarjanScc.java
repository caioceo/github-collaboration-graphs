package br.pucminas.grafos.model.algorithms;

import br.pucminas.grafos.model.graph.AbstractGraph;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.function.IntPredicate;

/**
 * Componentes fortemente conexos pelo algoritmo de Tarjan (1972), "Depth-first search and linear
 * graph algorithms".
 *
 * <p>Dois vértices estão no mesmo componente quando cada um alcança o outro. Em um grafo de
 * dependências, todo componente com mais de um vértice contém pelo menos um ciclo.
 *
 * <p>O algoritmo faz uma única busca em profundidade, em tempo O(V + E). Cada vértice recebe um
 * número de visita ({@code index}) e o menor número alcançável pela sua subárvore e pelas arestas que
 * voltam para vértices ainda na pilha ({@code lowlink}). Quando {@code lowlink == index}, o vértice é
 * a raiz de um componente, formado pelos vértices acima dele na pilha.
 *
 * <p>Esta versão é iterativa (com pilha própria), para não estourar a pilha do Java em grafos com
 * milhares de vértices. Os componentes saem em ordem topológica reversa: um componente aparece antes
 * dos componentes que dependem dele.
 */
public final class TarjanScc {

    /**
     * @param componentOf componente de cada vértice (-1 para vértices inativos)
     * @param components  vértices de cada componente, em ordem crescente
     */
    public record Result(int[] componentOf, List<List<Integer>> components) {

        /** Componentes com mais de um vértice, ou seja, que contêm ciclos. */
        public List<List<Integer>> cyclic() {
            List<List<Integer>> cyclic = new ArrayList<>();
            for (List<Integer> component : components) {
                if (component.size() > 1) {
                    cyclic.add(component);
                }
            }
            return cyclic;
        }
    }

    private TarjanScc() {
    }

    /** Componentes de todos os vértices. */
    public static Result compute(AbstractGraph graph) throws Exception {
        return compute(graph, v -> true);
    }

    /** Componentes dos vértices ativos; arestas que tocam vértices inativos são ignoradas. */
    public static Result compute(AbstractGraph graph, IntPredicate active) throws Exception {
        int total = graph.getVertexCount();
        int[] index = new int[total];
        int[] lowlink = new int[total];
        boolean[] onStack = new boolean[total];
        int[] componentOf = new int[total];
        Arrays.fill(index, -1);
        Arrays.fill(componentOf, -1);

        int[] stack = new int[total];
        int stackSize = 0;
        // Pilha da busca: vértice e a posição do próximo vizinho a visitar.
        int[] callVertex = new int[total];
        int[] callNext = new int[total];
        int[][] neighbors = new int[total][];
        List<List<Integer>> components = new ArrayList<>();
        int counter = 0;

        for (int start = 0; start < total; start++) {
            if (index[start] != -1 || !active.test(start)) {
                continue;
            }
            int depth = 0;
            callVertex[0] = start;
            callNext[0] = 0;
            index[start] = lowlink[start] = counter++;
            stack[stackSize++] = start;
            onStack[start] = true;
            neighbors[start] = activeNeighbors(graph, start, active);

            while (depth >= 0) {
                int v = callVertex[depth];
                if (callNext[depth] < neighbors[v].length) {
                    int w = neighbors[v][callNext[depth]++];
                    if (index[w] == -1) {
                        index[w] = lowlink[w] = counter++;
                        stack[stackSize++] = w;
                        onStack[w] = true;
                        neighbors[w] = activeNeighbors(graph, w, active);
                        depth++;
                        callVertex[depth] = w;
                        callNext[depth] = 0;
                    } else if (onStack[w]) {
                        lowlink[v] = Math.min(lowlink[v], index[w]);
                    }
                    continue;
                }
                // Todos os vizinhos de v foram vistos.
                if (lowlink[v] == index[v]) {
                    List<Integer> component = new ArrayList<>();
                    int w;
                    do {
                        w = stack[--stackSize];
                        onStack[w] = false;
                        componentOf[w] = components.size();
                        component.add(w);
                    } while (w != v);
                    Collections.sort(component);
                    components.add(Collections.unmodifiableList(component));
                }
                neighbors[v] = null; // libera memória
                depth--;
                if (depth >= 0) {
                    int parent = callVertex[depth];
                    lowlink[parent] = Math.min(lowlink[parent], lowlink[v]);
                }
            }
        }
        return new Result(componentOf, Collections.unmodifiableList(components));
    }

    private static int[] activeNeighbors(AbstractGraph graph, int v, IntPredicate active) throws Exception {
        List<Integer> list = graph.getOutNeighbors(v);
        int[] result = new int[list.size()];
        int count = 0;
        for (int w : list) {
            if (active.test(w)) {
                result[count++] = w;
            }
        }
        return count == result.length ? result : Arrays.copyOf(result, count);
    }
}
