package br.pucminas.grafos.cli;

import br.pucminas.grafos.codeanalysis.AuthorshipExport;
import br.pucminas.grafos.codeanalysis.GephiExport;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Exporta o grafo de dependências entre arquivos para o Gephi (GEXF 1.3).
 *
 * <p>Lê os CSV de {@code --data} e grava em {@code --output}:
 *
 * <ul>
 *   <li>{@code code-graph-head.gexf}: o grafo do último commit, com PageRank, componentes, ciclos e
 *       dono principal de cada arquivo;
 *   <li>{@code code-graph-dynamic.gexf}: o histórico inteiro, com linha do tempo no Gephi.
 * </ul>
 *
 * <p>Com {@code --repo}, calcula o dono principal de cada arquivo no último commit (cerca de 30 s).
 *
 * <p>Uso: {@code --data data/processed --output data/gephi [--repo caminho/do/clone]}
 */
public final class GephiExportMain {

    private GephiExportMain() {
    }

    public static void main(String[] args) {
        try {
            if (args.length == 0 || List.of(args).contains("--help")) {
                System.out.println("Exportação para o Gephi (Java 21).");
                System.out.println("--data data/processed --output data/gephi [--repo caminho/do/clone]");
                System.out.println("--repo inclui o dono principal de cada arquivo (login do GitHub) e gera o grafo");
                System.out.println("      de autoria ao longo do histórico (authorship-dynamic.gexf).");
                return;
            }
            Map<String, String> options = parse(args);
            Path data = Path.of(required(options, "data"));
            Path output = Path.of(required(options, "output"));
            long start = System.nanoTime();
            Map<String, GephiExport.Owner> owners = Map.of();
            if (options.containsKey("repo")) {
                owners = GephiExport.headOwners(Path.of(options.get("repo")), data);
                System.out.printf("Donos calculados para %d arquivos.%n", owners.size());
            }
            GephiExport.Result result = GephiExport.run(data, output, owners);
            System.out.printf("Último commit: %s%n", result.headCommit());
            System.out.printf("code-graph-head.gexf: %d arquivos, %d dependências%n", result.headNodes(), result.headEdges());
            System.out.printf("code-graph-dynamic.gexf: %d arquivos, %d dependências ao longo do histórico%n",
                    result.dynamicNodes(), result.dynamicEdges());
            if (options.containsKey("repo")) {
                AuthorshipExport.Result authorship = AuthorshipExport.run(Path.of(options.get("repo")), data, output);
                System.out.printf("authorship-dynamic.gexf: %d arquivos, %d usuários, %d arestas arquivo → usuário, "
                                + "%d mudanças de peso em %d commits da linha principal%n",
                        authorship.files(), authorship.users(), authorship.edges(), authorship.changes(),
                        authorship.mainCommits());
                if (authorship.unmatchedPaths() > 0 || !authorship.errors().isEmpty()) {
                    System.out.printf("ATENÇÃO: %d caminhos sem arquivo no grafo de código, %d erros de autoria%n",
                            authorship.unmatchedPaths(), authorship.errors().size());
                }
            }
            System.out.printf("Tempo: %.1f s | Saída: %s%n", (System.nanoTime() - start) / 1e9, output.toAbsolutePath());
        } catch (Exception e) {
            System.err.println("Exportação não concluída: " + e.getMessage());
            System.exit(1);
        }
    }

    private static Map<String, String> parse(String[] args) {
        Set<String> allowed = Set.of("data", "output", "repo");
        Map<String, String> options = new HashMap<>();
        for (int i = 0; i < args.length; i++) {
            if (!args[i].startsWith("--")) {
                throw new IllegalArgumentException("Use opções --nome valor");
            }
            String key = args[i].substring(2);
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
}