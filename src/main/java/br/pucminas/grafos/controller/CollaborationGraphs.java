package br.pucminas.grafos.controller;

import br.pucminas.grafos.model.github.InteractionType;
import br.pucminas.grafos.model.graph.AbstractGraph;
import java.nio.file.Path;
import java.util.Objects;

/**
 * Conjunto imutável dos quatro grafos construídos na Etapa 2 (T3.5),
 * compartilhando o mesmo {@link UserIndexer}.
 */
public record CollaborationGraphs(
        UserIndexer indexer,
        AbstractGraph discussionsGraph,
        AbstractGraph issueManagementGraph,
        AbstractGraph codeReviewGraph,
        AbstractGraph consolidatedGraph,
        int processedInteractions,
        int duplicateEventsSkipped) {

    public CollaborationGraphs {
        Objects.requireNonNull(indexer, "indexer");
        Objects.requireNonNull(discussionsGraph, "discussionsGraph");
        Objects.requireNonNull(issueManagementGraph, "issueManagementGraph");
        Objects.requireNonNull(codeReviewGraph, "codeReviewGraph");
        Objects.requireNonNull(consolidatedGraph, "consolidatedGraph");
    }

    public AbstractGraph graphFor(InteractionType.Network network) {
        Objects.requireNonNull(network, "network");
        return switch (network) {
            case DISCUSSIONS -> discussionsGraph;
            case ISSUE_MANAGEMENT -> issueManagementGraph;
            case CODE_REVIEW -> codeReviewGraph;
        };
    }

    /**
     * Exporta os quatro grafos em GEXF para {@code outputDir}, usando os logins do GitHub como rótulos.
     */
    public void exportAllToGephi(Path outputDir, String prefix) throws Exception {
        Objects.requireNonNull(outputDir, "outputDir");
        String base = (prefix == null || prefix.isBlank()) ? "" : prefix.trim() + "_";
        var labels = indexer.vertexLabels();
        discussionsGraph.exportToGEPHI(outputDir.resolve(base + "discussions.gexf").toString(), labels);
        issueManagementGraph.exportToGEPHI(outputDir.resolve(base + "issue_management.gexf").toString(), labels);
        codeReviewGraph.exportToGEPHI(outputDir.resolve(base + "code_review.gexf").toString(), labels);
        consolidatedGraph.exportToGEPHI(outputDir.resolve(base + "consolidated.gexf").toString(), labels);
    }
}
