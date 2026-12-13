package br.pucminas.grafos.codeanalysis;

import java.util.Set;

/**
 * Regras que decidem quais arquivos de um repositório TypeScript participam da análise de
 * dependências e da análise de autoria.
 *
 * <p>Cada arquivo é avaliado apenas pelo seu caminho, sem ler o conteúdo. As regras são:
 *
 * <table>
 *   <caption>Regras de filtragem</caption>
 *   <tr><th>Tipo de arquivo</th><th>Grafo de código</th><th>Autoria</th></tr>
 *   <tr><td>Fora de {@code .ts}/{@code .tsx}</td><td>fora</td><td>fora</td></tr>
 *   <tr><td>{@code *.d.ts}</td><td>fora</td><td>fora</td></tr>
 *   <tr><td>Testes</td><td>fora</td><td>fora</td></tr>
 *   <tr><td>Gerados ({@code *.gen.ts}, pasta {@code generated})</td><td>dentro</td><td>fora</td></tr>
 *   <tr><td>{@code models-snapshot.ts}</td><td>dentro</td><td>fora</td></tr>
 *   <tr><td>Demais arquivos</td><td>dentro</td><td>dentro</td></tr>
 * </table>
 *
 * <p>São considerados testes, em qualquer nível do caminho:
 *
 * <ul>
 *   <li>arquivos terminados em {@code .test}, {@code .spec}, {@code .lab}, {@code .stories},
 *       {@code .fixture} ou {@code .fixtures} (seguidos de {@code .ts} ou {@code .tsx});
 *   <li>arquivos dentro de uma pasta chamada {@code test}, {@code tests}, {@code __tests__},
 *       {@code __mocks__}, {@code fixture}, {@code fixtures}, {@code e2e},
 *       {@code component-tests}, {@code lab}, {@code mocks}, {@code playwright}, {@code stories},
 *       {@code storybook}, {@code .storybook} ou {@code parity}.
 * </ul>
 *
 * <p>{@code lab}, {@code stories} e {@code storybook} são ambientes de pré-visualização e teste
 * visual de componentes, com dados falsos: não vão para o produto. {@code parity} são as suítes que
 * comparam a CLI em Rust com o cliente TypeScript, com um servidor falso.
 *
 * <p>A classe não guarda estado e não pode ser instanciada.
 */
public final class PathFilter {

    private static final Set<String> TEST_DIRECTORIES = Set.of(
            "test", "tests", "__tests__", "__mocks__", "fixture", "fixtures", "e2e",
            "component-tests", "lab", "mocks", "playwright", "stories", "storybook", ".storybook", "parity");

    private static final Set<String> TEST_SUFFIXES = Set.of(
            ".test.ts", ".test.tsx", ".spec.ts", ".spec.tsx",
            ".lab.ts", ".lab.tsx", ".stories.ts", ".stories.tsx",
            ".fixture.ts", ".fixture.tsx", ".fixtures.ts", ".fixtures.tsx");

    private static final Set<String> GENERATED_SUFFIXES = Set.of(".gen.ts", ".gen.tsx");

    private static final String GENERATED_DIRECTORY = "generated";

    private static final Set<String> DATA_SNAPSHOT_FILES = Set.of("models-snapshot.ts");

    private PathFilter() {
    }

    /**
     * Indica se o arquivo deve virar vértice no grafo de dependências de código.
     *
     * @param path caminho do arquivo relativo à raiz do repositório
     * @return {@code true} se for fonte TypeScript, não for declaração de tipos ({@code .d.ts})
     *         e não for teste
     * @throws IllegalArgumentException se o caminho for nulo ou vazio
     */
    public static boolean entersDependencyGraph(String path) {
        String normalized = normalize(path);
        return isTypeScriptSource(normalized)
                && !isDeclarationFile(normalized)
                && !isTest(normalized);
    }

    /**
     * Indica se as linhas do arquivo devem ser atribuídas a autores.
     *
     * <p>Todo arquivo que conta para a autoria também entra no grafo de código, mas o inverso
     * não vale: arquivos gerados e dados copiados ficam no grafo sem ter dono.
     *
     * @param path caminho do arquivo relativo à raiz do repositório
     * @return {@code true} se entrar no grafo de código e não for gerado nem um despejo de dados
     * @throws IllegalArgumentException se o caminho for nulo ou vazio
     */
    public static boolean countsForAuthorship(String path) {
        String normalized = normalize(path);
        return entersDependencyGraph(normalized)
                && !isGenerated(normalized)
                && !isDataSnapshot(normalized);
    }

    private static boolean isTypeScriptSource(String path) {
        return path.endsWith(".ts") || path.endsWith(".tsx");
    }

    private static boolean isDeclarationFile(String path) {
        return path.endsWith(".d.ts");
    }

    private static boolean isTest(String path) {
        if (endsWithAny(path, TEST_SUFFIXES)) {
            return true;
        }
        return hasDirectoryNamedAnyOf(path, TEST_DIRECTORIES);
    }

    private static boolean isGenerated(String path) {
        return endsWithAny(path, GENERATED_SUFFIXES)
                || hasDirectoryNamedAnyOf(path, Set.of(GENERATED_DIRECTORY));
    }

    private static boolean isDataSnapshot(String path) {
        return DATA_SNAPSHOT_FILES.contains(fileName(path));
    }

    private static boolean endsWithAny(String path, Set<String> suffixes) {
        for (String suffix : suffixes) {
            if (path.endsWith(suffix)) {
                return true;
            }
        }
        return false;
    }

    /** Verifica as pastas do caminho, sem considerar o último trecho (o nome do arquivo). */
    private static boolean hasDirectoryNamedAnyOf(String path, Set<String> names) {
        String[] parts = path.split("/");
        for (int i = 0; i < parts.length - 1; i++) {
            if (names.contains(parts[i])) {
                return true;
            }
        }
        return false;
    }

    private static String fileName(String path) {
        return path.substring(path.lastIndexOf('/') + 1);
    }

    /** Usa {@code /} como separador e remove {@code ./} ou {@code /} do início. */
    private static String normalize(String path) {
        if (path == null || path.isBlank()) {
            throw new IllegalArgumentException("O caminho do arquivo não pode ser nulo ou vazio.");
        }
        String normalized = path.replace('\\', '/');
        while (normalized.startsWith("./")) {
            normalized = normalized.substring(2);
        }
        while (normalized.startsWith("/")) {
            normalized = normalized.substring(1);
        }
        return normalized;
    }
}