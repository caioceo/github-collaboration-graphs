package br.pucminas.grafos.controller;

import org.junit.jupiter.api.Test;

class GitHubApiTest {
    @Test void paginationAndOffline() throws Exception { GitHubApiChecks.paginationAndOffline(); }
    @Test void rejectsExternalPagination() throws Exception { GitHubApiChecks.rejectsExternalPagination(); }
    @Test void rejectsPaginationCycles() throws Exception { GitHubApiChecks.rejectsPaginationCycles(); }
    @Test void retriesTransientErrors() throws Exception { GitHubApiChecks.retriesTransientErrors(); }
    @Test void connectionFailures() throws Exception { GitHubApiChecks.connectionFailures(); }
    @Test void rateLimits() throws Exception { GitHubApiChecks.rateLimits(); }
    @Test void waitBudget() throws Exception { GitHubApiChecks.waitBudget(); }
    @Test void permanentErrors() throws Exception { GitHubApiChecks.permanentErrors(); }
    @Test void retryLimit() throws Exception { GitHubApiChecks.retryLimit(); }
    @Test void missingAndCorruptCache() throws Exception { GitHubApiChecks.missingAndCorruptCache(); }
    @Test void invalidJson() throws Exception { GitHubApiChecks.invalidJson(); }
    @Test void environment() throws Exception { GitHubApiChecks.environment(); }
    @Test void collectionAndReplay() throws Exception { GitHubApiChecks.collectionAndReplay(); }
    @Test void interruption() throws Exception { GitHubApiChecks.interruption(); }
    @Test void validation() throws Exception { GitHubApiChecks.validation(); }
}
