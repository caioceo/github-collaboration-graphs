package br.pucminas.grafos.controller;

import br.pucminas.grafos.controller.github.GitHubApiClient;
import br.pucminas.grafos.model.github.*;
import org.json.JSONObject;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;

/** T3.1/T3.2/T3.3: coleta completa do recorte e normalização sem dependência dos grafos. */
public final class GitHubCollectorController {
    private final GitHubApiClient api;

    public GitHubCollectorController(GitHubApiClient api) { this.api = Objects.requireNonNull(api); }

    public CollectedData collect(CollectionRequest request) throws IOException, InterruptedException {
        Accumulator data = new Accumulator(request);
        String prefix = "/repos/" + request.repository();
        JSONObject repository = api.getObject(prefix);
        if (repository.optBoolean("private", false)) throw new IOException("O enunciado exige um repositório público");
        String canonical = repository.optString("full_name", "");
        if (!request.repository().equalsIgnoreCase(canonical))
            throw new IOException("O nome canônico difere do solicitado: " + canonical + ". Inicie outra coleta com esse nome.");
        String since = URLEncoder.encode(request.since().toString(), StandardCharsets.UTF_8);
        // since filtra updated_at, não created_at. Não excluir issues antigas que receberam interações no período.
        List<JSONObject> resources = api.getAll(prefix + "/issues?state=all&sort=created&direction=asc&per_page=100&since=" + since);
        Set<Integer> processed = new HashSet<>();
        for (JSONObject issue : resources) {
            int number = issue.getInt("number");
            if (!processed.add(number)) { data.count("duplicate_resource"); continue; }
            Instant created = data.date(issue, "created_at");
            if (created != null && !created.isBefore(request.until())) continue;
            boolean pullRequest = issue.has("pull_request");
            User author = User.fromJson(issue.optJSONObject("user"));
            String resourceUrl = issue.optString("html_url", "");
            data.opening(author, pullRequest, number, created, resourceUrl);
            String issuePath = prefix + "/issues/" + number;
            for (JSONObject comment : api.getAll(issuePath + "/comments?per_page=100")) {
                data.interaction("issue_comment", comment.optLong("id", 0), comment.optJSONObject("user"), author,
                        pullRequest ? InteractionType.PULL_REQUEST_COMMENT : InteractionType.ISSUE_COMMENT,
                        data.date(comment, "created_at"), number, comment.optString("html_url", ""));
            }
            if (!pullRequest) {
                // Cada fechamento possui id próprio, preservando fechar -> reabrir -> fechar.
                for (JSONObject event : api.getAll(issuePath + "/timeline?per_page=100")) {
                    if ("closed".equals(event.optString("event"))) {
                        data.interaction("issue_closed", event.optLong("id", 0), event.optJSONObject("actor"), author,
                                InteractionType.ISSUE_CLOSED, data.date(event, "created_at"), number, resourceUrl);
                    }
                }
            } else {
                String pullPath = prefix + "/pulls/" + number;
                for (JSONObject comment : api.getAll(pullPath + "/comments?per_page=100")) {
                    data.interaction("review_comment", comment.optLong("id", 0), comment.optJSONObject("user"), author,
                            InteractionType.REVIEW_COMMENT, data.date(comment, "created_at"), number,
                            comment.optString("html_url", ""));
                }
                for (JSONObject review : api.getAll(pullPath + "/reviews?per_page=100")) {
                    String state = review.optString("state", "").toUpperCase(Locale.ROOT);
                    if (!Set.of("APPROVED", "CHANGES_REQUESTED", "COMMENTED").contains(state)) {
                        data.count("review_state_" + state.toLowerCase(Locale.ROOT));
                        continue;
                    }
                    // Aprovação já é uma revisão: entra uma vez, com peso 4 (não 4 + 4).
                    data.interaction("review", review.optLong("id", 0), review.optJSONObject("user"), author,
                            state.equals("APPROVED") ? InteractionType.PULL_REQUEST_APPROVAL : InteractionType.PULL_REQUEST_REVIEW,
                            data.date(review, "submitted_at"), number, review.optString("html_url", ""));
                }
                JSONObject pull = api.getObject(pullPath);
                if (!pull.isNull("merged_at")) {
                    data.interaction("merge", number, pull.optJSONObject("merged_by"), author,
                            InteractionType.PULL_REQUEST_MERGE, data.date(pull, "merged_at"), number, resourceUrl);
                }
            }
        }
        List<User> users = data.users.values().stream().sorted(Comparator.comparingLong(User::id)).toList();
        List<Opening> openings = data.openings.values().stream()
                .sorted(Comparator.comparing(Opening::occurredAt).thenComparing(Opening::eventId)).toList();
        List<Interaction> interactions = data.interactions.values().stream()
                .sorted(Comparator.comparing(Interaction::occurredAt).thenComparing(Interaction::eventId)).toList();
        return new CollectedData(request, repository.optString("html_url", ""), repository.optLong("stargazers_count", 0),
                users, openings, interactions, data.exclusions);
    }

    private static final class Accumulator {
        private final CollectionRequest request;
        private final Map<Long, User> users = new HashMap<>();
        private final Map<String, Opening> openings = new HashMap<>();
        private final Map<String, Interaction> interactions = new HashMap<>();
        private final Map<String, Integer> exclusions = new TreeMap<>();
        private final Set<String> seen = new HashSet<>();
        Accumulator(CollectionRequest request) { this.request = request; }
        void count(String reason) { exclusions.merge(reason, 1, Integer::sum); }

        Instant date(JSONObject json, String key) {
            if (json.isNull(key)) { count("missing_timestamp"); return null; }
            try { return Instant.parse(json.getString(key)); }
            catch (RuntimeException e) { count("invalid_timestamp"); return null; }
        }

        void opening(User author, boolean pull, int number, Instant date, String url) {
            if (!request.includes(date)) return;
            if (author == null) { count("missing_user"); return; }
            if (author.excluded()) { count("automated_or_deleted_user"); return; }
            users.putIfAbsent(author.id(), author);
            String kind = pull ? "PULL_REQUEST_OPENED" : "ISSUE_OPENED";
            String id = request.repository() + ":" + kind + ":" + number;
            openings.putIfAbsent(id, new Opening(id, kind, number, author.id(), date, url));
        }

        void interaction(String category, long id, JSONObject actorJson, User target, InteractionType type,
                         Instant date, int number, String url) {
            if (!request.includes(date)) { if (date != null) count("outside_window"); return; }
            if (id <= 0) { count("missing_event_id"); return; }
            String key = request.repository() + ":" + category + ":" + id;
            if (!seen.add(key)) { count("duplicate_event"); return; }
            User actor = User.fromJson(actorJson);
            if (actor == null || target == null) { count("missing_user"); return; }
            if (actor.excluded() || target.excluded()) { count("automated_or_deleted_user"); return; }
            users.putIfAbsent(actor.id(), actor);
            users.putIfAbsent(target.id(), target);
            if (actor.id() == target.id() || actor.login().equalsIgnoreCase(target.login())) { count("self_interaction"); return; }
            interactions.put(key, new Interaction(key, actor.id(), target.id(), type, date, number, url));
        }
    }
}
