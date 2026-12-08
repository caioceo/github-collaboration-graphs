package br.pucminas.grafos.controller;

import br.pucminas.grafos.model.github.CollectedData;
import br.pucminas.grafos.model.github.Interaction;
import br.pucminas.grafos.model.graph.AbstractGraph;
import br.pucminas.grafos.model.graph.AdjacencyListGraph;
import br.pucminas.grafos.model.graph.AdjacencyMatrixGraph;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;

/**
 * Constrói os três grafos temáticos e o grafo consolidado a partir de {@link CollectedData} (T3.5),
 * utilizando exclusivamente a biblioteca própria da Etapa 1.
 *
 * <p>Regras aplicadas (seções 3.3 e 3.4 do enunciado):
 * <ul>
 *   <li>Todos os quatro grafos compartilham o mesmo {@link UserIndexer} ({@code 0..n-1}).</li>
 *   <li>Cada {@code eventId} é processado no máximo uma vez (sem contagem dupla).</li>
 *   <li>Interações repetidas no mesmo par ordenado {@code (u, v)} acumulam peso na única aresta simples.</li>
 *   <li>Aberturas ({@code openings}) não geram laços nem arestas artificiais.</li>
 * </ul>
 */
public final class GraphBuilderController {

    public enum Representation {
        ADJACENCY_LIST,
        ADJACENCY_MATRIX
    }

    public CollaborationGraphs build(CollectedData data) throws Exception {
        return build(data, Representation.ADJACENCY_LIST);
    }

    public CollaborationGraphs build(CollectedData data, Representation representation) throws Exception {
        Objects.requireNonNull(data, "CollectedData não pode ser nulo");
        Objects.requireNonNull(representation, "Representation não pode ser nula");

        UserIndexer indexer = UserIndexer.fromUsers(data.users());
        if (indexer.size() == 0) {
            throw new IllegalArgumentException("CollectedData não possui usuários válidos para construir os grafos.");
        }

        AbstractGraph discussions = createGraph(representation, indexer.size());
        AbstractGraph issueManagement = createGraph(representation, indexer.size());
        AbstractGraph codeReview = createGraph(representation, indexer.size());
        AbstractGraph consolidated = createGraph(representation, indexer.size());

        Set<String> seenEventIds = new HashSet<>();
        int processed = 0;
        int duplicates = 0;

        for (Interaction interaction : data.interactions()) {
            Objects.requireNonNull(interaction, "Interação nula em CollectedData");
            if (!seenEventIds.add(interaction.eventId())) {
                duplicates++;
                continue;
            }

            int u = indexer.indexOfUserId(interaction.sourceUserId());
            int v = indexer.indexOfUserId(interaction.targetUserId());
            if (u == v) {
                continue;
            }

            double weight = interaction.type().weight();
            AbstractGraph networkGraph = switch (interaction.type().network()) {
                case DISCUSSIONS -> discussions;
                case ISSUE_MANAGEMENT -> issueManagement;
                case CODE_REVIEW -> codeReview;
            };

            addOrAccumulateWeight(networkGraph, u, v, weight);
            addOrAccumulateWeight(consolidated, u, v, weight);
            processed++;
        }

        return new CollaborationGraphs(
                indexer,
                discussions,
                issueManagement,
                codeReview,
                consolidated,
                processed,
                duplicates);
    }

    private static AbstractGraph createGraph(Representation representation, int numVertices) throws Exception {
        return switch (representation) {
            case ADJACENCY_LIST -> new AdjacencyListGraph(numVertices);
            case ADJACENCY_MATRIX -> new AdjacencyMatrixGraph(numVertices);
        };
    }

    private static void addOrAccumulateWeight(AbstractGraph graph, int u, int v, double weight) throws Exception {
        if (graph.hasEdge(u, v)) {
            graph.setEdgeWeight(u, v, graph.getEdgeWeight(u, v) + weight);
        } else {
            graph.addEdge(u, v);
            graph.setEdgeWeight(u, v, weight);
        }
    }
}
