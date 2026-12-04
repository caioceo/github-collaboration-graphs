package br.pucminas.grafos.model.github;

/** Pesos sugeridos na seção 3.3 do enunciado. */
public enum InteractionType {
    ISSUE_COMMENT(2, Network.DISCUSSIONS),
    PULL_REQUEST_COMMENT(2, Network.DISCUSSIONS),
    REVIEW_COMMENT(2, Network.DISCUSSIONS),
    ISSUE_CLOSED(3, Network.ISSUE_MANAGEMENT),
    PULL_REQUEST_REVIEW(4, Network.CODE_REVIEW),
    PULL_REQUEST_APPROVAL(4, Network.CODE_REVIEW),
    PULL_REQUEST_MERGE(5, Network.CODE_REVIEW);

    public enum Network { DISCUSSIONS, ISSUE_MANAGEMENT, CODE_REVIEW }
    private final int weight;
    private final Network network;
    InteractionType(int weight, Network network) { this.weight = weight; this.network = network; }
    public int weight() { return weight; }
    public Network network() { return network; }
}
