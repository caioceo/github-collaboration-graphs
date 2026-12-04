package br.pucminas.grafos.model.github;

import org.json.JSONObject;
import java.util.Locale;

/** O id numérico identifica a conta mesmo se o login mudar. */
public record User(long id, String login, String type) {
    public User {
        if (id <= 0 || login == null || login.isBlank()) throw new IllegalArgumentException("Conta sem id/login");
        type = type == null ? "User" : type;
    }

    public boolean excluded() {
        String normalized = login.toLowerCase(Locale.ROOT);
        return !"User".equalsIgnoreCase(type) || normalized.endsWith("[bot]")
                || normalized.equals("ghost") || normalized.equals("deleted-user");
    }

    public static User fromJson(JSONObject json) {
        if (json == null || json.isNull("id") || json.optLong("id", 0) <= 0
                || json.optString("login", "").isBlank()) return null;
        return new User(json.getLong("id"), json.getString("login"), json.optString("type", "User"));
    }

    public JSONObject toJson() { return new JSONObject().put("id", id).put("login", login).put("type", type); }
}
