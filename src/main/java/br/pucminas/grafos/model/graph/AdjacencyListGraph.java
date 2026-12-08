package br.pucminas.grafos.model.graph;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Grafo simples direcionado e ponderado representado por listas/mapas de adjacência (T1.3). */
public class AdjacencyListGraph extends AbstractGraph {

    private final List<Map<Integer, Double>> list;
    private final int[] inDegrees;

    public AdjacencyListGraph(int numVertices) throws Exception {
        super(numVertices);
        this.list = new ArrayList<>(numVertices);
        this.inDegrees = new int[numVertices];
        for (int i = 0; i < numVertices; i++) {
            this.list.add(new HashMap<>());
        }
    }

    @Override
    public boolean hasEdge(int u, int v) throws Exception {
        validateVertex(u);
        validateVertex(v);
        return list.get(u).containsKey(v);
    }

    @Override
    public void addEdge(int u, int v) throws Exception {
        validateVertex(u);
        validateVertex(v);
        if (u == v) {
            throw new IllegalArgumentException(MSG6_EXCEPTION);
        }
        if (list.get(u).containsKey(v)) {
            return; // Idempotente: não duplica aresta nem altera o peso existente
        }
        list.get(u).put(v, DEFAULT_EDGE_WEIGHT);
        this.edgeCount++;
        this.inDegrees[v]++;
    }

    @Override
    public void removeEdge(int u, int v) throws Exception {
        validateVertex(u);
        validateVertex(v);
        if (!list.get(u).containsKey(v)) {
            throw new IllegalArgumentException(MSG4_EXCEPTION);
        }
        list.get(u).remove(v);
        this.edgeCount--;
        this.inDegrees[v]--;
    }

    @Override
    public double getEdgeWeight(int u, int v) throws Exception {
        validateVertex(u);
        validateVertex(v);
        Double weight = list.get(u).get(v);
        if (weight == null) {
            throw new IllegalArgumentException(MSG1_EXCEPTION);
        }
        return weight;
    }

    @Override
    public void setEdgeWeight(int u, int v, double w) throws Exception {
        validateVertex(u);
        validateVertex(v);
        if (!list.get(u).containsKey(v)) {
            throw new IllegalArgumentException(MSG1_EXCEPTION);
        }
        list.get(u).put(v, w);
    }

    @Override
    public int getVertexInDegree(int u) throws Exception {
        validateVertex(u);
        return this.inDegrees[u];
    }

    @Override
    public int getVertexOutDegree(int u) throws Exception {
        validateVertex(u);
        return list.get(u).size();
    }

    @Override
    public List<Integer> getOutNeighbors(int u) throws Exception {
        validateVertex(u);
        return Collections.unmodifiableList(new ArrayList<>(list.get(u).keySet()));
    }
}
