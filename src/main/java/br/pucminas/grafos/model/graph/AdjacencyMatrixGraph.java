package br.pucminas.grafos.model.graph;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Grafo simples direcionado e ponderado representado por matriz de adjacência (T1.2). */
public class AdjacencyMatrixGraph extends AbstractGraph {

    public Double[][] adjacencyMatrix;

    public AdjacencyMatrixGraph(int numVertex) throws Exception {
        super(numVertex);
        this.adjacencyMatrix = new Double[this.numVertex][this.numVertex];
    }

    public void viewMatrix() {
        for (int i = 0; i < this.numVertex; i++) {
            System.out.print(" | ");
            for (int j = 0; j < this.numVertex; j++) {
                System.out.print(adjacencyMatrix[i][j] + " | ");
            }
            System.out.println();
        }
    }

    @Override
    public int getVertexInDegree(int u) throws Exception {
        validateVertex(u);
        int degree = 0;
        for (int i = 0; i < this.numVertex; i++) {
            if (i != u && adjacencyMatrix[i][u] != null) {
                degree++;
            }
        }
        return degree;
    }

    @Override
    public int getVertexOutDegree(int u) throws Exception {
        validateVertex(u);
        int degree = 0;
        for (int j = 0; j < this.numVertex; j++) {
            if (j != u && adjacencyMatrix[u][j] != null) {
                degree++;
            }
        }
        return degree;
    }

    @Override
    public double getEdgeWeight(int u, int v) throws Exception {
        if (!hasEdge(u, v)) {
            throw new IllegalArgumentException(MSG1_EXCEPTION);
        }
        return adjacencyMatrix[u][v];
    }

    @Override
    public void setEdgeWeight(int u, int v, double w) throws Exception {
        if (!hasEdge(u, v)) {
            throw new IllegalArgumentException(MSG1_EXCEPTION);
        }
        adjacencyMatrix[u][v] = w;
    }

    @Override
    public void addEdge(int u, int v) throws Exception {
        validateVertex(u);
        validateVertex(v);
        if (u == v) {
            throw new IllegalArgumentException(MSG6_EXCEPTION);
        }
        if (adjacencyMatrix[u][v] != null) {
            return; // Idempotente: não duplica aresta nem altera o peso existente
        }
        adjacencyMatrix[u][v] = DEFAULT_EDGE_WEIGHT;
        this.edgeCount++;
    }

    @Override
    public boolean hasEdge(int u, int v) throws Exception {
        validateVertex(u);
        validateVertex(v);
        return adjacencyMatrix[u][v] != null;
    }

    @Override
    public void removeEdge(int u, int v) throws Exception {
        validateVertex(u);
        validateVertex(v);
        if (adjacencyMatrix[u][v] == null) {
            throw new IllegalArgumentException(MSG4_EXCEPTION);
        }
        adjacencyMatrix[u][v] = null;
        this.edgeCount--;
    }

    @Override
    public List<Integer> getOutNeighbors(int u) throws Exception {
        validateVertex(u);
        List<Integer> neighbors = new ArrayList<>();
        for (int v = 0; v < this.numVertex; v++) {
            if (adjacencyMatrix[u][v] != null) {
                neighbors.add(v);
            }
        }
        return Collections.unmodifiableList(neighbors);
    }
}
