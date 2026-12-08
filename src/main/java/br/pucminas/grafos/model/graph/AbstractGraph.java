package br.pucminas.grafos.model.graph;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Classe base da biblioteca de grafos simples, direcionados e ponderados (Etapa 1).
 *
 * <p>Decisões documentadas conforme a seção 2.4 do enunciado:
 * <ul>
 *   <li>Os vértices são inteiros contínuos em {@code [0, numVertex - 1]} e fixados na construção.</li>
 *   <li>Pesos iniciais padrão: {@link #DEFAULT_VERTEX_WEIGHT} ({@code 0.0}) para vértices e
 *       {@link #DEFAULT_EDGE_WEIGHT} ({@code 1.0}) para arestas.</li>
 *   <li>Grafos simples: laços {@code (u, u)} lançam exceção e {@link #addEdge(int, int)} é idempotente
 *       (chamadas repetidas não duplicam a aresta nem sobrescrevem o peso atual).</li>
 *   <li>{@link #isSuccessor(int, int)} e {@link #isPredecessor(int, int)} retornam {@code true}
 *       quando existe a aresta direcionada {@code u -> v} (seção 2.4).</li>
 *   <li>{@link #exportToGEPHI(String)} gera GEXF 1.3 direcionado preservando pesos de arestas e vértices.</li>
 * </ul>
 */
public abstract class AbstractGraph {

    public static final String MSG1_EXCEPTION = "There is no edge between these vertices.";
    public static final String MSG2_EXCEPTION = "The vertex you are trying to access does not exist.";
    public static final String MSG3_EXCEPTION = "This edge has already been created.";
    public static final String MSG4_EXCEPTION = "There is no such edge.";
    public static final String MSG5_EXCEPTION = "It is not possible to create a graph with fewer than one vertex.";
    public static final String MSG6_EXCEPTION = "Self-loops are not allowed.";

    public static final double DEFAULT_VERTEX_WEIGHT = 0.0;
    public static final double DEFAULT_EDGE_WEIGHT = 1.0;

    protected int numVertex;
    protected int edgeCount;
    protected double[] listVertexWeight;

    public AbstractGraph(int numVertex) throws Exception {
        if (numVertex <= 0) {
            throw new IllegalArgumentException(MSG5_EXCEPTION);
        }
        this.numVertex = numVertex;
        this.edgeCount = 0;
        this.listVertexWeight = new double[numVertex];
        Arrays.fill(this.listVertexWeight, DEFAULT_VERTEX_WEIGHT);
    }

    public int getVertexCount() {
        return numVertex;
    }

    public int getEdgeCount() {
        return edgeCount;
    }

    public boolean hasVertex(int u) throws Exception {
        return u >= 0 && u < numVertex;
    }

    protected void validateVertex(int u) throws Exception {
        if (!hasVertex(u)) {
            throw new IllegalArgumentException(MSG2_EXCEPTION);
        }
    }

    public double getVertexWeight(int v) throws Exception {
        validateVertex(v);
        return listVertexWeight[v];
    }

    public void setVertexWeight(int v, double w) throws Exception {
        validateVertex(v);
        listVertexWeight[v] = w;
    }

    public abstract int getVertexInDegree(int u) throws Exception;

    public abstract int getVertexOutDegree(int u) throws Exception;

    public abstract double getEdgeWeight(int u, int v) throws Exception;

    public abstract void setEdgeWeight(int u, int v, double w) throws Exception;

    public abstract boolean hasEdge(int u, int v) throws Exception;

    public abstract void addEdge(int u, int v) throws Exception;

    public abstract void removeEdge(int u, int v) throws Exception;

    /**
     * Retorna os vizinhos de saída de {@code u} (vértices {@code v} tais que existe a aresta {@code u -> v}).
     */
    public abstract List<Integer> getOutNeighbors(int u) throws Exception;

    /**
     * Verifica se {@code v} é sucessor de {@code u} (existe aresta direcionada {@code u -> v}).
     */
    public boolean isSuccessor(int u, int v) throws Exception {
        return hasEdge(u, v);
    }

    /**
     * Verifica se {@code u} é predecessor de {@code v} (existe aresta direcionada {@code u -> v},
     * conforme definição normativa da seção 2.4 do enunciado).
     */
    public boolean isPredecessor(int u, int v) throws Exception {
        return hasEdge(u, v);
    }

    /**
     * Verifica se {@code (u1, v1)} e {@code (u2, v2)} são duas arestas distintas existentes com mesma origem.
     */
    public boolean isDivergent(int u1, int v1, int u2, int v2) throws Exception {
        validateVertex(u1);
        validateVertex(v1);
        validateVertex(u2);
        validateVertex(v2);
        return hasEdge(u1, v1) && hasEdge(u2, v2) && u1 == u2 && v1 != v2;
    }

    /**
     * Verifica se {@code (u1, v1)} e {@code (u2, v2)} são duas arestas distintas existentes com mesmo destino.
     */
    public boolean isConvergent(int u1, int v1, int u2, int v2) throws Exception {
        validateVertex(u1);
        validateVertex(v1);
        validateVertex(u2);
        validateVertex(v2);
        return hasEdge(u1, v1) && hasEdge(u2, v2) && v1 == v2 && u1 != u2;
    }

    /**
     * Verifica se o vértice {@code x} é extremidade da aresta existente {@code (u, v)}.
     */
    public boolean isIncident(int u, int v, int x) throws Exception {
        validateVertex(u);
        validateVertex(v);
        validateVertex(x);
        return hasEdge(u, v) && (x == u || x == v);
    }

    /**
     * Verifica conectividade fraca (desconsiderando a orientação das arestas).
     */
    public boolean isConnected() throws Exception {
        if (this.numVertex == 1) {
            return true;
        }
        if (this.edgeCount < this.numVertex - 1) {
            return false;
        }

        List<List<Integer>> undirected = new ArrayList<>(this.numVertex);
        for (int i = 0; i < this.numVertex; i++) {
            undirected.add(new ArrayList<>());
        }
        for (int u = 0; u < this.numVertex; u++) {
            for (int v : getOutNeighbors(u)) {
                undirected.get(u).add(v);
                undirected.get(v).add(u);
            }
        }

        boolean[] visited = new boolean[this.numVertex];
        ArrayDeque<Integer> queue = new ArrayDeque<>();
        visited[0] = true;
        queue.add(0);
        int visitedCount = 1;

        while (!queue.isEmpty()) {
            int current = queue.poll();
            for (int neighbor : undirected.get(current)) {
                if (!visited[neighbor]) {
                    visited[neighbor] = true;
                    visitedCount++;
                    queue.add(neighbor);
                }
            }
        }

        return visitedCount == this.numVertex;
    }

    public boolean isEmptyGraph() throws Exception {
        return this.edgeCount == 0;
    }

    /**
     * Verifica completude direcionada: exige ambas as arestas {@code (u, v)} e {@code (v, u)}
     * para todo par de vértices distintos {@code u != v}, totalizando {@code n * (n - 1)} arestas.
     */
    public boolean isCompleteGraph() throws Exception {
        return this.edgeCount == (long) this.numVertex * (this.numVertex - 1);
    }

    /**
     * Exporta o grafo em formato GEXF 1.3 compatível com o Gephi, preservando direções,
     * pesos de arestas e pesos de vértices.
     */
    public void exportToGEPHI(String path) throws Exception {
        exportToGEPHI(path, null);
    }

    /**
     * Exporta o grafo em formato GEXF 1.3 permitindo associar rótulos legíveis aos vértices
     * (por exemplo, logins de usuários do GitHub).
     */
    public void exportToGEPHI(String path, Map<Integer, String> vertexLabels) throws Exception {
        if (path == null || path.isBlank()) {
            throw new IllegalArgumentException("O caminho do arquivo GEXF não pode ser vazio.");
        }

        Path target = Path.of(path);
        Path parent = target.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }

        try (BufferedWriter writer = Files.newBufferedWriter(target, StandardCharsets.UTF_8)) {
            writer.write("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
            writer.write("<gexf xmlns=\"http://gexf.net/1.3\" version=\"1.3\">\n");
            writer.write("  <graph mode=\"static\" defaultedgetype=\"directed\">\n");
            writer.write("    <attributes class=\"node\">\n");
            writer.write("      <attribute id=\"0\" title=\"weight\" type=\"double\"/>\n");
            writer.write("    </attributes>\n");
            writer.write("    <nodes>\n");
            for (int v = 0; v < this.numVertex; v++) {
                String label = (vertexLabels != null && vertexLabels.containsKey(v)
                        && vertexLabels.get(v) != null && !vertexLabels.get(v).isBlank())
                        ? vertexLabels.get(v)
                        : String.valueOf(v);
                writer.write(String.format(Locale.ROOT,
                        "      <node id=\"%d\" label=\"%s\">\n", v, escapeXml(label)));
                writer.write("        <attvalues>\n");
                writer.write(String.format(Locale.ROOT,
                        "          <attvalue for=\"0\" value=\"%s\"/>\n", formatDouble(listVertexWeight[v])));
                writer.write("        </attvalues>\n");
                writer.write("      </node>\n");
            }
            writer.write("    </nodes>\n");
            writer.write("    <edges>\n");
            long edgeId = 0;
            for (int u = 0; u < this.numVertex; u++) {
                List<Integer> neighbors = new ArrayList<>(getOutNeighbors(u));
                Collections.sort(neighbors);
                for (int v : neighbors) {
                    double weight = getEdgeWeight(u, v);
                    writer.write(String.format(Locale.ROOT,
                            "      <edge id=\"%d\" source=\"%d\" target=\"%d\" weight=\"%s\"/>\n",
                            edgeId++, u, v, formatDouble(weight)));
                }
            }
            writer.write("    </edges>\n");
            writer.write("  </graph>\n");
            writer.write("</gexf>\n");
        } catch (IOException e) {
            throw new IOException("Falha ao exportar grafo para Gephi em " + path + ": " + e.getMessage(), e);
        }
    }

    private static String formatDouble(double value) {
        return Double.toString(value);
    }

    private static String escapeXml(String text) {
        StringBuilder sb = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '&' -> sb.append("&amp;");
                case '<' -> sb.append("&lt;");
                case '>' -> sb.append("&gt;");
                case '"' -> sb.append("&quot;");
                case '\'' -> sb.append("&apos;");
                default -> sb.append(c);
            }
        }
        return sb.toString();
    }
}
