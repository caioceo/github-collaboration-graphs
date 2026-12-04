package br.pucminas.grafos.model.github;

import org.json.JSONArray;
import org.json.JSONObject;
import java.util.*;

/** Contrato imutável para o indexador e a construção dos quatro grafos (T3.4/T3.5). */
public record CollectedData(CollectionRequest request, String repositoryUrl, long stars,
                            List<User> users, List<Opening> openings, List<Interaction> interactions,
                            Map<String, Integer> exclusions) {
    public CollectedData {
        users = List.copyOf(users);
        openings = List.copyOf(openings);
        interactions = List.copyOf(interactions);
        exclusions = Map.copyOf(exclusions);
    }
    public JSONObject toJson() {
        JSONArray userJson = new JSONArray();
        users.forEach(user -> userJson.put(user.toJson()));
        JSONArray openingJson = new JSONArray();
        openings.forEach(opening -> openingJson.put(opening.toJson()));
        JSONArray interactionJson = new JSONArray();
        interactions.forEach(interaction -> interactionJson.put(interaction.toJson()));
        return new JSONObject().put("schemaVersion", 1).put("complete", true)
                .put("repository", request.repository()).put("repositoryUrl", repositoryUrl).put("stars", stars)
                .put("sinceInclusive", request.since().toString()).put("untilExclusive", request.until().toString())
                .put("users", userJson).put("openings", openingJson).put("interactions", interactionJson)
                .put("exclusions", new TreeMap<>(exclusions));
    }
}
