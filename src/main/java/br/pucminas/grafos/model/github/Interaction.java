package br.pucminas.grafos.model.github;

import org.json.JSONObject;
import java.time.Instant;
import java.util.Objects;

/** Evento individual, ainda sem agregação em arestas. Direção: ator -> autor do recurso. */
public record Interaction(String eventId, long sourceUserId, long targetUserId, InteractionType type,
                          Instant occurredAt, int resourceNumber, String url) {
    public Interaction {
        if (eventId == null || eventId.isBlank() || sourceUserId <= 0 || targetUserId <= 0
                || sourceUserId == targetUserId || resourceNumber <= 0)
            throw new IllegalArgumentException("Interação inválida");
        Objects.requireNonNull(type);
        Objects.requireNonNull(occurredAt);
        url = url == null ? "" : url;
    }
    public static Interaction fromJson(JSONObject json) {
        return new Interaction(
                json.getString("eventId"),
                json.getLong("sourceUserId"),
                json.getLong("targetUserId"),
                InteractionType.valueOf(json.getString("type")),
                Instant.parse(json.getString("occurredAt")),
                json.getInt("resourceNumber"),
                json.optString("url", ""));
    }

    public JSONObject toJson() {
        return new JSONObject().put("eventId", eventId).put("sourceUserId", sourceUserId)
                .put("targetUserId", targetUserId).put("type", type.name()).put("weight", type.weight())
                .put("network", type.network().name()).put("occurredAt", occurredAt.toString())
                .put("resourceNumber", resourceNumber).put("url", url);
    }
}
