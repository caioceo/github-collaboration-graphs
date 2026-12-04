package br.pucminas.grafos.controller.github;

import java.io.IOException;

/** Falha explícita: uma coleta incompleta nunca é apresentada como resultado completo. */
public class GitHubApiException extends IOException {
    private final int statusCode;

    public GitHubApiException(String message, int statusCode) {
        super(message);
        this.statusCode = statusCode;
    }

    public int getStatusCode() { return statusCode; }
}
