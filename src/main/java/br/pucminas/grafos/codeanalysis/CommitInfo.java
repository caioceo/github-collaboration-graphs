package br.pucminas.grafos.codeanalysis;

import java.util.List;
import java.util.Objects;

/**
 * Dados de um commit do git.
 *
 * @param sha                identificador completo do commit
 * @param parents            identificadores dos pais, na ordem do git (vazio na raiz, dois em um merge)
 * @param authorName         nome do autor (quem escreveu a mudança)
 * @param authorEmail        e-mail do autor
 * @param timestamp          data do autor (quando a mudança foi escrita), em segundos desde 1970 (UTC)
 * @param subject            primeira linha da mensagem
 * @param committerName      nome de quem gravou o commit ({@code GitHub} nos merges feitos pelo site)
 * @param committerEmail     e-mail de quem gravou o commit
 * @param committerTimestamp data em que o commit foi gravado (em segundos desde 1970, UTC)
 */
public record CommitInfo(String sha, List<String> parents, String authorName, String authorEmail,
                         long timestamp, String subject, String committerName, String committerEmail,
                         long committerTimestamp) {

    public CommitInfo {
        Objects.requireNonNull(sha, "sha");
        parents = List.copyOf(Objects.requireNonNull(parents, "parents"));
        Objects.requireNonNull(authorName, "authorName");
        Objects.requireNonNull(authorEmail, "authorEmail");
        Objects.requireNonNull(subject, "subject");
        committerName = committerName == null ? authorName : committerName;
        committerEmail = committerEmail == null ? authorEmail : committerEmail;
    }

    /** Commit em que o committer é o próprio autor, na mesma data. */
    public CommitInfo(String sha, List<String> parents, String authorName, String authorEmail,
                      long timestamp, String subject) {
        this(sha, parents, authorName, authorEmail, timestamp, subject, authorName, authorEmail, timestamp);
    }

    /** Indica se o commit junta duas ou mais branches. */
    public boolean isMerge() {
        return parents.size() > 1;
    }
}