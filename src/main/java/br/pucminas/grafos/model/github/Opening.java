package br.pucminas.grafos.model.github;

import org.json.JSONObject;
import java.time.Instant;

/** Abertura coletada sem inventar destinatário ou produzir laço no próprio autor. */
public record Opening(String eventId, String kind, int resourceNumber, long authorId,
                      Instant occurredAt, String url) {
    public JSONObject toJson() {
        return new JSONObject().put("eventId", eventId).put("kind", kind).put("resourceNumber", resourceNumber)
                .put("authorId", authorId).put("occurredAt", occurredAt.toString()).put("url", url);
    }
}
