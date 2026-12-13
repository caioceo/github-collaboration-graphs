package br.pucminas.grafos.cli;

import br.pucminas.grafos.codeanalysis.IdentityEnrichment;
import br.pucminas.grafos.codeanalysis.IdentityResolver;
import br.pucminas.grafos.controller.github.Environment;
import br.pucminas.grafos.controller.github.GitHubApiClient;
import br.pucminas.grafos.controller.github.RawResponseStore;
import java.io.IOException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Liga os e-mails dos CSV da análise de código a logins do GitHub e completa quem integrou cada PR.
 *
 * <p>Usa a API do GitHub com o token do {@code .env} (como a coleta da Etapa 2). As respostas ficam
 * em cache na pasta {@code --raw}: se a execução parar (por exemplo, no limite de requisições por
 * hora), basta rodar de novo, e ela continua de onde parou. Os CSV só são alterados quando todas as
 * consultas terminam.
 *
 * <p>Uso: {@code --repo caminho/do/clone --data data/processed --github anomalyco/opencode
 * --raw data/raw/identidades [--env .env] [--offline]}
 */
public final class IdentityMain {

    private IdentityMain() {
    }

    public static void main(String[] args) {
        try {
            if (args.length == 0 || List.of(args).contains("--help")) {
                help();
                return;
            }
            Map<String, String> options = parse(args);
            Path repository = Path.of(required(options, "repo"));
            Path data = Path.of(required(options, "data"));
            String github = required(options, "github");
            Path raw = Path.of(required(options, "raw"));
            boolean offline = options.containsKey("offline");
            String token = offline ? "" : Environment.githubToken(Path.of(options.getOrDefault("env", ".env")), System.getenv());
            if (!offline && token.isBlank()) {
                System.err.println("Sem GITHUB_TOKEN: o limite sem token é bem menor; a execução vai precisar ser retomada várias vezes.");
            }
            GitHubApiClient api = new GitHubApiClient(token, new RawResponseStore(raw),
                    offline ? GitHubApiClient.Mode.OFFLINE : GitHubApiClient.Mode.ONLINE);
            IdentityResolver resolver = new IdentityResolver(api, github);

            long start = System.nanoTime();
            Map<String, IdentityEnrichment.CommitRef> commits = IdentityEnrichment.sampleCommits(repository);
            IdentityEnrichment.Summary summary = IdentityEnrichment.run(data, resolver, commits, System.out::println);
            System.out.printf("E-mails: %d | origem do login: %s%n", summary.emails(), summary.bySource());
            System.out.printf("PRs consultados: %d | com integrador: %d%n", summary.pulls(), summary.pullsWithMerger());
            System.out.println("Linhas atualizadas: " + summary.enrichedRows());
            System.out.printf("Requisições: %d | reaproveitadas do cache: %d | tempo: %.1f s%n",
                    api.networkRequests(), api.cacheHits(), (System.nanoTime() - start) / 1e9);
            System.out.println("Saída: " + data.toAbsolutePath());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            System.err.println("Interrompido. As respostas já baixadas estão no cache; rode de novo para continuar.");
            System.exit(130);
        } catch (IllegalArgumentException | IOException e) {
            System.err.println("Identidades não concluídas: " + e.getMessage());
            System.err.println("Nenhum CSV foi alterado. As respostas já baixadas estão no cache; rode de novo para continuar.");
            System.exit(1);
        }
    }

    private static Map<String, String> parse(String[] args) {
        Set<String> allowed = Set.of("repo", "data", "github", "raw", "env");
        Map<String, String> options = new HashMap<>();
        for (int i = 0; i < args.length; i++) {
            if (!args[i].startsWith("--")) {
                throw new IllegalArgumentException("Use opções --nome valor");
            }
            String key = args[i].substring(2);
            if (key.equals("offline")) {
                options.put(key, "true");
                continue;
            }
            if (!allowed.contains(key) || i + 1 == args.length || args[i + 1].startsWith("--")) {
                throw new IllegalArgumentException("Opção inválida ou sem valor: --" + key);
            }
            if (options.put(key, args[++i]) != null) {
                throw new IllegalArgumentException("Opção repetida: --" + key);
            }
        }
        return options;
    }

    private static String required(Map<String, String> options, String key) {
        String value = options.get(key);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Informe --" + key);
        }
        return value;
    }

    private static void help() {
        System.out.println("Logins do GitHub para os CSV da análise de código (Java 21).");
        System.out.println("--repo caminho/do/clone --data data/processed --github anomalyco/opencode --raw data/raw/identidades");
        System.out.println("Opcionais: --env caminho/.env, --offline (só cache)");
        System.out.println("Se parar no limite da API, rode de novo: o cache continua de onde parou.");
    }
}
