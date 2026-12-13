package br.pucminas.grafos.codeanalysis;

import br.pucminas.grafos.controller.github.GitHubApiClient;
import br.pucminas.grafos.controller.github.GitHubApiException;
import java.io.IOException;
import java.util.List;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONObject;

/**
 * Liga os e-mails dos commits a logins do GitHub e descobre quem integrou cada PR.
 *
 * <p>Para cada e-mail, nesta ordem:
 *
 * <ol>
 *   <li><b>noreply:</b> e-mails como {@code 12345+login@users.noreply.github.com} já trazem o login;
 *   <li><b>commit:</b> {@code GET /repos/{repo}/commits/{sha}} de um commit daquele e-mail devolve a
 *       conta do GitHub ligada a ele ({@code author.login} ou {@code committer.login});
 *   <li><b>PR:</b> se o e-mail não está ligado a nenhuma conta,
 *       {@code GET /repos/{repo}/commits/{sha}/pulls} informa o PR que integrou o commit, e o autor
 *       desse PR é usado (marcado como {@link Source#PULL_REQUEST});
 *   <li>se nada funcionar, a pessoa fica identificada só pelo e-mail ({@link Source#NONE}).
 * </ol>
 *
 * <p>As respostas ficam no cache do {@link GitHubApiClient}: executar de novo não repete consultas.
 */
public final class IdentityResolver {

    /** Como o login foi descoberto. */
    public enum Source {
        NOREPLY, COMMIT, PULL_REQUEST, NONE
    }

    /**
     * @param email  e-mail usado nos commits
     * @param names  nomes usados com esse e-mail, separados por {@code ;}
     * @param login  login do GitHub, ou {@code null} se não foi encontrado
     * @param source como o login foi descoberto
     * @param commit commit consultado, ou {@code null} se não houve consulta
     */
    public record Identity(String email, String names, String login, Source source, String commit) {
    }

    /**
     * @param mergedBy quem integrou o PR, ou {@code null}
     * @param author   quem abriu o PR, ou {@code null}
     * @param mergedAt data do merge (ISO-8601), ou {@code null}
     */
    public record PullInfo(int number, String mergedBy, String author, String mergedAt) {
    }

    /** Papel do e-mail no commit consultado. */
    public enum Role {
        AUTHOR, COMMITTER
    }

    private static final Pattern NOREPLY =
            Pattern.compile("^(?:\\d+\\+)?([A-Za-z0-9](?:[A-Za-z0-9-]*[A-Za-z0-9])?(?:\\[bot\\])?)@users\\.noreply\\.github\\.com$",
                    Pattern.CASE_INSENSITIVE);

    private final GitHubApiClient api;
    private final String repository;

    /** @param repository {@code owner/nome}, por exemplo {@code anomalyco/opencode} */
    public IdentityResolver(GitHubApiClient api, String repository) {
        this.api = Objects.requireNonNull(api, "api");
        if (repository == null || !repository.matches("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+")) {
            throw new IllegalArgumentException("Repositório deve ser owner/nome: " + repository);
        }
        this.repository = repository;
    }

    /** Login contido em um e-mail noreply do GitHub, ou {@code null}. */
    public static String loginFromNoreply(String email) {
        if (email == null) {
            return null;
        }
        Matcher matcher = NOREPLY.matcher(email.strip());
        return matcher.matches() ? matcher.group(1) : null;
    }

    /**
     * Descobre o login de um e-mail.
     *
     * @param email  e-mail
     * @param names  nomes usados com ele
     * @param commit um commit em que o e-mail aparece, ou {@code null}
     * @param role   se o e-mail é de autor ou de committer nesse commit
     * @throws IOException se a API falhar (exceto "não encontrado", que vira {@link Source#NONE})
     */
    public Identity resolve(String email, String names, String commit, Role role)
            throws IOException, InterruptedException {
        String noreply = loginFromNoreply(email);
        if (noreply != null) {
            return new Identity(email, names, noreply, Source.NOREPLY, null);
        }
        if (commit == null) {
            return new Identity(email, names, null, Source.NONE, null);
        }
        JSONObject data = getObjectOrNull("repos/" + repository + "/commits/" + commit);
        if (data != null) {
            String login = login(data.optJSONObject(role == Role.AUTHOR ? "author" : "committer"));
            if (login != null) {
                return new Identity(email, names, login, Source.COMMIT, commit);
            }
        }
        if (role == Role.AUTHOR) {
            List<JSONObject> pulls = getAllOrEmpty("repos/" + repository + "/commits/" + commit + "/pulls");
            for (JSONObject pull : pulls) {
                if (!pull.isNull("merged_at")) {
                    String login = login(pull.optJSONObject("user"));
                    if (login != null) {
                        return new Identity(email, names, login, Source.PULL_REQUEST, commit);
                    }
                }
            }
        }
        return new Identity(email, names, null, Source.NONE, commit);
    }

    /** Quem abriu e quem integrou um PR. Um PR inexistente devolve campos {@code null}. */
    public PullInfo pull(int number) throws IOException, InterruptedException {
        JSONObject data = getObjectOrNull("repos/" + repository + "/pulls/" + number);
        if (data == null) {
            return new PullInfo(number, null, null, null);
        }
        String mergedAt = data.isNull("merged_at") ? null : data.optString("merged_at", null);
        return new PullInfo(number, login(data.optJSONObject("merged_by")), login(data.optJSONObject("user")), mergedAt);
    }

    private static String login(JSONObject user) {
        if (user == null) {
            return null;
        }
        String login = user.optString("login", "");
        return login.isBlank() ? null : login;
    }

    /** 404 e 422 (commit ou PR que o GitHub não conhece) viram {@code null}; o resto é erro. */
    private JSONObject getObjectOrNull(String path) throws IOException, InterruptedException {
        try {
            return api.getObject(path);
        } catch (GitHubApiException e) {
            if (e.getStatusCode() == 404 || e.getStatusCode() == 422) {
                return null;
            }
            throw e;
        }
    }

    private List<JSONObject> getAllOrEmpty(String path) throws IOException, InterruptedException {
        try {
            return api.getAll(path);
        } catch (GitHubApiException e) {
            if (e.getStatusCode() == 404 || e.getStatusCode() == 422) {
                return List.of();
            }
            throw e;
        }
    }
}
