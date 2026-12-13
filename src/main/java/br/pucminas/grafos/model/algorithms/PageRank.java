package br.pucminas.grafos.model.algorithms;

import br.pucminas.grafos.model.graph.AbstractGraph;
import java.util.List;
import java.util.function.IntPredicate;

/**
 * PageRank (Page, Brin, Motwani e Winograd, 1999), pelo método das potências.
 *
 * <p>A pontuação de um vértice é a probabilidade de um "navegador aleatório" estar nele: a cada
 * passo, com probabilidade {@code d} (amortecimento) ele segue uma aresta de saída escolhida ao
 * acaso; com probabilidade {@code 1 - d}, salta para um vértice qualquer. Vértices sem arestas de
 * saída distribuem a pontuação igualmente entre todos. Assim:
 *
 * <pre>
 * PR(v) = (1 - d) / n  +  d * ( soma de PR(u) / grauSaída(u), para cada aresta u → v
 *                              + soma de PR(w) / n, para cada w sem saída )
 * </pre>
 *
 * <p>Com a aresta {@code A → B} significando "A depende de B", vértices dos quais muitos dependem,
 * direta ou indiretamente, recebem pontuação alta.
 *
 * <p>As arestas não têm peso (cada aresta conta igual). É possível restringir o cálculo a um
 * subconjunto de vértices ativos: os inativos ficam com pontuação 0 e as arestas que tocam neles são
 * ignoradas. A soma das pontuações dos ativos é 1.
 */
public final class PageRank {

    /** Amortecimento usado no artigo original. */
    public static final double DEFAULT_DAMPING = 0.85;
    /** Para quando a soma das mudanças entre duas iterações fica abaixo deste valor. */
    public static final double DEFAULT_TOLERANCE = 1e-10;
    public static final int DEFAULT_MAX_ITERATIONS = 1000;

    /**
     * @param scores     pontuação de cada vértice (0 para inativos)
     * @param iterations iterações feitas
     * @param converged  se a tolerância foi atingida antes do limite de iterações
     */
    public record Result(double[] scores, int iterations, boolean converged) {
    }

    private PageRank() {
    }

    /** PageRank de todos os vértices, com os valores padrão. */
    public static Result compute(AbstractGraph graph) throws Exception {
        return compute(graph, v -> true, DEFAULT_DAMPING, DEFAULT_TOLERANCE, DEFAULT_MAX_ITERATIONS, null);
    }

    /**
     * PageRank dos vértices ativos.
     *
     * @param graph         grafo
     * @param active        quais vértices participam
     * @param damping       amortecimento {@code d}, entre 0 e 1
     * @param tolerance     critério de parada (soma das diferenças absolutas)
     * @param maxIterations limite de iterações
     * @param initial       pontuação inicial (por exemplo, a do cálculo anterior), ou {@code null}
     *                      para começar uniforme; é normalizada sobre os ativos
     * @throws IllegalArgumentException se algum parâmetro for inválido
     */
    public static Result compute(AbstractGraph graph, IntPredicate active, double damping, double tolerance,
                                 int maxIterations, double[] initial) throws Exception {
        if (damping < 0 || damping > 1 || tolerance <= 0 || maxIterations < 1) {
            throw new IllegalArgumentException("Parâmetros do PageRank inválidos.");
        }
        int total = graph.getVertexCount();
        if (initial != null && initial.length != total) {
            throw new IllegalArgumentException("A pontuação inicial deve ter um valor por vértice.");
        }

        // Vértices ativos e suas arestas de saída para outros ativos, lidos uma vez da biblioteca.
        boolean[] isActive = new boolean[total];
        int n = 0;
        for (int v = 0; v < total; v++) {
            if (active.test(v)) {
                isActive[v] = true;
                n++;
            }
        }
        double[] scores = new double[total];
        if (n == 0) {
            return new Result(scores, 0, true);
        }
        int[][] out = new int[total][];
        for (int u = 0; u < total; u++) {
            if (!isActive[u]) {
                continue;
            }
            List<Integer> neighbors = graph.getOutNeighbors(u);
            int count = 0;
            int[] targets = new int[neighbors.size()];
            for (int v : neighbors) {
                if (isActive[v]) {
                    targets[count++] = v;
                }
            }
            out[u] = count == targets.length ? targets : java.util.Arrays.copyOf(targets, count);
        }

        double initialSum = 0;
        if (initial != null) {
            for (int v = 0; v < total; v++) {
                if (isActive[v] && initial[v] > 0) {
                    initialSum += initial[v];
                }
            }
        }
        for (int v = 0; v < total; v++) {
            if (isActive[v]) {
                scores[v] = initialSum > 0 ? Math.max(initial[v], 0) / initialSum : 1.0 / n;
            }
        }

        double[] next = new double[total];
        for (int iteration = 1; iteration <= maxIterations; iteration++) {
            double dangling = 0;
            for (int u = 0; u < total; u++) {
                if (isActive[u] && out[u].length == 0) {
                    dangling += scores[u];
                }
            }
            double base = (1 - damping) / n + damping * dangling / n;
            for (int v = 0; v < total; v++) {
                next[v] = isActive[v] ? base : 0;
            }
            for (int u = 0; u < total; u++) {
                if (isActive[u] && out[u].length > 0) {
                    double share = damping * scores[u] / out[u].length;
                    for (int v : out[u]) {
                        next[v] += share;
                    }
                }
            }
            double change = 0;
            for (int v = 0; v < total; v++) {
                change += Math.abs(next[v] - scores[v]);
            }
            double[] swap = scores;
            scores = next;
            next = swap;
            if (change < tolerance) {
                return new Result(scores, iteration, true);
            }
        }
        return new Result(scores, maxIterations, false);
    }
}
