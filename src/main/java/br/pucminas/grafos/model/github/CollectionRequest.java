package br.pucminas.grafos.model.github;

import java.time.Instant;
import java.util.Locale;
import java.util.Objects;

/** Intervalo UTC semiaberto: since <= data do evento < until. */
public record CollectionRequest(String repository, Instant since, Instant until) {
    public CollectionRequest {
        Objects.requireNonNull(repository);
        Objects.requireNonNull(since);
        Objects.requireNonNull(until);
        if (!repository.matches("[A-Za-z0-9][A-Za-z0-9-]{0,38}/[A-Za-z0-9_.-]+")
                || repository.endsWith("/.") || repository.endsWith("/.."))
            throw new IllegalArgumentException("Repositório deve ter formato owner/repo");
        if (!since.isBefore(until)) throw new IllegalArgumentException("since deve ser anterior a until");
        repository = repository.toLowerCase(Locale.ROOT);
    }
    public boolean includes(Instant date) { return date != null && !date.isBefore(since) && date.isBefore(until); }
}
