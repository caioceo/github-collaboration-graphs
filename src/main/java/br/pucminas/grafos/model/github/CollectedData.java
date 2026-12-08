package br.pucminas.grafos.model.github;

import org.json.JSONArray;
import org.json.JSONObject;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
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

    public static CollectedData loadFromFile(Path path) throws IOException {
        Objects.requireNonNull(path, "Caminho do JSON não pode ser nulo");
        String content = Files.readString(path, StandardCharsets.UTF_8);
        return fromJson(new JSONObject(content));
    }

    public static CollectedData fromJson(JSONObject json) {
        Objects.requireNonNull(json, "JSON de coleta não pode ser nulo");
        if (!json.optBoolean("complete", false)) {
            throw new IllegalArgumentException("Arquivo de coleta incompleto (complete != true).");
        }
        CollectionRequest request = new CollectionRequest(
                json.getString("repository"),
                Instant.parse(json.getString("sinceInclusive")),
                Instant.parse(json.getString("untilExclusive")));

        List<User> users = new ArrayList<>();
        JSONArray usersArray = json.getJSONArray("users");
        for (int i = 0; i < usersArray.length(); i++) {
            User user = User.fromJson(usersArray.getJSONObject(i));
            if (user == null) {
                throw new IllegalArgumentException("Usuário inválido no índice " + i + " do JSON.");
            }
            users.add(user);
        }

        List<Opening> openings = new ArrayList<>();
        JSONArray openingsArray = json.optJSONArray("openings");
        if (openingsArray != null) {
            for (int i = 0; i < openingsArray.length(); i++) {
                openings.add(Opening.fromJson(openingsArray.getJSONObject(i)));
            }
        }

        List<Interaction> interactions = new ArrayList<>();
        JSONArray interactionsArray = json.getJSONArray("interactions");
        for (int i = 0; i < interactionsArray.length(); i++) {
            interactions.add(Interaction.fromJson(interactionsArray.getJSONObject(i)));
        }

        Map<String, Integer> exclusions = new LinkedHashMap<>();
        JSONObject exclusionsObj = json.optJSONObject("exclusions");
        if (exclusionsObj != null) {
            for (String key : exclusionsObj.keySet()) {
                exclusions.put(key, exclusionsObj.getInt(key));
            }
        }

        return new CollectedData(
                request,
                json.optString("repositoryUrl", ""),
                json.optLong("stars", 0L),
                users,
                openings,
                interactions,
                exclusions);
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
