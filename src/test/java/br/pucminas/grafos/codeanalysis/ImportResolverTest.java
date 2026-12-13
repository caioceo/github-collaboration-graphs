package br.pucminas.grafos.codeanalysis;

import br.pucminas.grafos.codeanalysis.ImportResolver.Outcome;
import br.pucminas.grafos.codeanalysis.ImportResolver.Resolution;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Cada teste monta um repositório pequeno na memória: a configuração (package.json e tsconfig) e a
 * lista de arquivos .ts/.tsx que existem.
 */
public class ImportResolverTest {

    private static final String ROOT_PACKAGE = """
            { "name": "raiz", "workspaces": ["packages/*", "packages/plugins/*"] }
            """;

    private static ImportResolver resolver(Map<String, String> configFiles, String... files) {
        Map<String, String> all = new HashMap<>(configFiles);
        all.putIfAbsent("package.json", ROOT_PACKAGE);
        Set<String> existing = Set.of(files);
        return new ImportResolver(ProjectConfig.from(all), existing::contains);
    }

    private static void assertResolved(Resolution resolution, String... targets) {
        assertEquals(new Resolution(Outcome.RESOLVED, List.of(targets)), resolution);
    }

    @Test
    @DisplayName("Relativo: sem extensão, .ts, .tsx e index")
    public void testRelativeCandidates() {
        ImportResolver r = resolver(Map.of(), "src/index.ts",
                "src/a.ts", "src/b.tsx", "src/c/index.ts", "src/d/index.tsx", "src/e.ts", "src/e/index.ts");
        assertResolved(r.resolve("src/main.ts", "./a"), "src/a.ts");
        assertResolved(r.resolve("src/main.ts", "./b"), "src/b.tsx");
        assertResolved(r.resolve("src/main.ts", "./c"), "src/c/index.ts");
        assertResolved(r.resolve("src/main.ts", "./d"), "src/d/index.tsx");
        assertResolved(r.resolve("src/main.ts", "./e"), "src/e.ts"); // arquivo vence a pasta
        assertResolved(r.resolve("src/sub/x.ts", "../a.ts"), "src/a.ts");
        assertResolved(r.resolve("src/c/x.ts", "."), "src/c/index.ts");
        assertResolved(r.resolve("src/c/x.ts", ".."), "src/index.ts");
    }

    @Test
    @DisplayName("Relativo com .js aponta para o .ts (convenção do ESM)")
    public void testJsExtensionMapsToTypeScript() {
        ImportResolver r = resolver(Map.of(), "src/a.ts", "src/b.tsx", "src/c.tsx");
        assertResolved(r.resolve("src/main.ts", "./a.js"), "src/a.ts");
        assertResolved(r.resolve("src/main.ts", "./b.js"), "src/b.tsx");
        assertResolved(r.resolve("src/main.ts", "./c.jsx"), "src/c.tsx");
        assertEquals(Outcome.NOT_FOUND, r.resolve("src/main.ts", "./x.js").outcome());
    }

    @Test
    @DisplayName("Não-código só quando nenhum arquivo de código existe")
    public void testNonCode() {
        ImportResolver r = resolver(Map.of(), "src/resource.node.ts");
        assertEquals(Outcome.NON_CODE, r.resolve("src/main.ts", "./style.css").outcome());
        assertEquals(Outcome.NON_CODE, r.resolve("src/main.ts", "./data.json").outcome());
        assertEquals(Outcome.NON_CODE, r.resolve("src/main.ts", "./icon.svg?raw").outcome());
        assertResolved(r.resolve("src/main.ts", "./resource.node"), "src/resource.node.ts");
    }

    @Test
    @DisplayName("Sufixos do Vite (?worker, ?url) são removidos")
    public void testViteQuery() {
        ImportResolver r = resolver(Map.of(), "src/markdown.worker.ts");
        assertResolved(r.resolve("src/main.ts", "./markdown.worker.ts?worker&url"), "src/markdown.worker.ts");
    }

    @Test
    @DisplayName("Alvo fora do grafo (teste, .d.ts) aparece como excluído")
    public void testExcludedTarget() {
        ImportResolver r = resolver(Map.of(), "src/helpers.test.ts", "src/env.d.ts");
        assertEquals(new Resolution(Outcome.EXCLUDED_TARGET, List.of("src/helpers.test.ts")),
                r.resolve("src/main.ts", "./helpers.test"));
        assertEquals(new Resolution(Outcome.EXCLUDED_TARGET, List.of("src/env.d.ts")),
                r.resolve("src/main.ts", "./env"));
    }

    @Test
    @DisplayName("Caminho que sai da raiz não é encontrado")
    public void testOutsideRoot() {
        ImportResolver r = resolver(Map.of(), "a.ts");
        assertEquals(Outcome.NOT_FOUND, r.resolve("src/main.ts", "../../a").outcome());
        assertEquals(Outcome.NOT_FOUND, r.resolve("src/main.ts", "/abs/a").outcome());
    }

    @Test
    @DisplayName("Alias do tsconfig mais próximo, com herança pelo extends")
    public void testTsconfigPaths() {
        Map<String, String> configs = Map.of(
                "packages/app/tsconfig.json", """
                        { // aliases do app
                          "compilerOptions": { "paths": { "@/*": ["./src/*"], "@tui/*": ["./src/cli/tui/*"], "exato": ["./src/exato.ts"] } }
                        }
                        """,
                "packages/app/sub/tsconfig.json", """
                        { "extends": "../tsconfig.json", "compilerOptions": { "strict": true } }
                        """,
                "packages/other/tsconfig.json", """
                        { "compilerOptions": { "baseUrl": "./src" } }
                        """);
        ImportResolver r = resolver(configs,
                "packages/app/src/runtime/x.ts", "packages/app/src/cli/tui/view.tsx", "packages/app/src/exato.ts",
                "packages/other/src/util/y.ts");
        assertResolved(r.resolve("packages/app/src/main.ts", "@/runtime/x"), "packages/app/src/runtime/x.ts");
        assertResolved(r.resolve("packages/app/src/main.ts", "@tui/view"), "packages/app/src/cli/tui/view.tsx");
        assertResolved(r.resolve("packages/app/src/main.ts", "exato"), "packages/app/src/exato.ts");
        // herdado pelo extends: os destinos continuam relativos ao tsconfig que define o paths
        assertResolved(r.resolve("packages/app/sub/z.ts", "@/runtime/x"), "packages/app/src/runtime/x.ts");
        // baseUrl
        assertResolved(r.resolve("packages/other/src/main.ts", "util/y"), "packages/other/src/util/y.ts");
        // alias que casa mas não existe; e "@/" sem alias definido
        assertEquals(Outcome.NOT_FOUND, r.resolve("packages/app/src/main.ts", "@/nao/existe").outcome());
        assertEquals(Outcome.NOT_FOUND, r.resolve("packages/other/src/main.ts", "@/x").outcome());
    }

    @Test
    @DisplayName("Pacote do workspace: exports com subcaminhos, curinga e .js trocado por .ts")
    public void testWorkspacePackageExports() {
        Map<String, String> configs = Map.of(
                "packages/ui/package.json", """
                        { "name": "@opencode/ui",
                          "exports": { ".": "./src/index.ts", "./button": "./src/button/button.tsx",
                                       "./icons/*": "./src/icons/*.tsx", "./*": "./src/*.js" } }
                        """);
        ImportResolver r = resolver(configs, "packages/ui/src/index.ts", "packages/ui/src/button/button.tsx",
                "packages/ui/src/icons/close.tsx", "packages/ui/src/theme.ts");
        assertResolved(r.resolve("packages/app/src/a.ts", "@opencode/ui"), "packages/ui/src/index.ts");
        assertResolved(r.resolve("packages/app/src/a.ts", "@opencode/ui/button"), "packages/ui/src/button/button.tsx");
        // o curinga de prefixo mais longo vence
        assertResolved(r.resolve("packages/app/src/a.ts", "@opencode/ui/icons/close"), "packages/ui/src/icons/close.tsx");
        assertResolved(r.resolve("packages/app/src/a.ts", "@opencode/ui/theme"), "packages/ui/src/theme.ts");
        assertEquals(Outcome.NOT_FOUND, r.resolve("packages/app/src/a.ts", "@opencode/ui/nada").outcome());
    }

    @Test
    @DisplayName("Condições: todas as alternativas até a primeira default, ignorando dist")
    public void testConditionsUnion() {
        Map<String, String> configs = Map.of(
                "packages/core/package.json", """
                        { "name": "@opencode/core",
                          "exports": {
                            "./db": { "workerd": "./src/db.workerd.ts", "bun": "./src/db.bun.ts",
                                      "node": "./src/db.node.ts", "default": "./src/db.ts", "nunca": "./src/never.ts" },
                            "./plugin": { "development": "./src/plugin.ts", "import": "./dist/plugin.js" },
                            "./built": { "import": "./dist/built.js", "require": "./dist/built.cjs" }
                          } }
                        """);
        ImportResolver r = resolver(configs, "packages/core/src/db.workerd.ts", "packages/core/src/db.bun.ts",
                "packages/core/src/db.node.ts", "packages/core/src/db.ts", "packages/core/src/never.ts",
                "packages/core/src/plugin.ts");
        assertResolved(r.resolve("packages/app/src/a.ts", "@opencode/core/db"),
                "packages/core/src/db.workerd.ts", "packages/core/src/db.bun.ts",
                "packages/core/src/db.node.ts", "packages/core/src/db.ts");
        assertResolved(r.resolve("packages/app/src/a.ts", "@opencode/core/plugin"), "packages/core/src/plugin.ts");
        assertEquals(Outcome.BUILD_OUTPUT, r.resolve("packages/app/src/a.ts", "@opencode/core/built").outcome());
    }

    @Test
    @DisplayName("Pacote sem exports: main/types, index e subcaminho direto")
    public void testPackageWithoutExports() {
        Map<String, String> configs = Map.of(
                "packages/util/package.json", "{ \"name\": \"@opencode/util\", \"main\": \"./src/main.ts\" }",
                "packages/plugins/figma/package.json", "{ \"name\": \"figma-plugin\" }");
        ImportResolver r = resolver(configs, "packages/util/src/main.ts", "packages/util/src/extra.ts",
                "packages/plugins/figma/index.ts");
        assertResolved(r.resolve("packages/app/src/a.ts", "@opencode/util"), "packages/util/src/main.ts");
        assertResolved(r.resolve("packages/app/src/a.ts", "@opencode/util/src/extra"), "packages/util/src/extra.ts");
        assertResolved(r.resolve("packages/app/src/a.ts", "figma-plugin"), "packages/plugins/figma/index.ts");
    }

    @Test
    @DisplayName("Só pacotes do workspace são internos; o resto é externo")
    public void testExternal() {
        Map<String, String> configs = Map.of(
                "tools/x/package.json", "{ \"name\": \"fora-do-workspace\", \"main\": \"index.ts\" }");
        ImportResolver r = resolver(configs, "tools/x/index.ts");
        assertEquals(Outcome.EXTERNAL, r.resolve("src/a.ts", "solid-js").outcome());
        assertEquals(Outcome.EXTERNAL, r.resolve("src/a.ts", "@effect/platform-node/x").outcome());
        assertEquals(Outcome.EXTERNAL, r.resolve("src/a.ts", "node:fs").outcome());
        assertEquals(Outcome.EXTERNAL, r.resolve("src/a.ts", "bun:sqlite").outcome());
        assertEquals(Outcome.EXTERNAL, r.resolve("src/a.ts", "fora-do-workspace").outcome());
    }

    @Test
    @DisplayName("Subpath imports (#x) com condições e com destino em outro pacote")
    public void testSubpathImports() {
        Map<String, String> configs = Map.of(
                "packages/core/package.json", """
                        { "name": "@opencode/core",
                          "imports": { "#sqlite": { "bun": "./src/sqlite.bun.ts", "default": "./src/sqlite.ts" },
                                       "#ui": "@opencode/ui", "#lib/*": "./src/lib/*.ts" } }
                        """,
                "packages/ui/package.json", "{ \"name\": \"@opencode/ui\", \"exports\": \"./src/index.ts\" }");
        ImportResolver r = resolver(configs, "packages/core/src/sqlite.bun.ts", "packages/core/src/sqlite.ts",
                "packages/ui/src/index.ts", "packages/core/src/lib/log.ts");
        assertResolved(r.resolve("packages/core/src/db/x.ts", "#sqlite"),
                "packages/core/src/sqlite.bun.ts", "packages/core/src/sqlite.ts");
        assertResolved(r.resolve("packages/core/src/db/x.ts", "#ui"), "packages/ui/src/index.ts");
        assertResolved(r.resolve("packages/core/src/db/x.ts", "#lib/log"), "packages/core/src/lib/log.ts");
        assertEquals(Outcome.NOT_FOUND, r.resolve("packages/core/src/db/x.ts", "#nada").outcome());
        assertEquals(Outcome.NOT_FOUND, r.resolve("packages/app/src/x.ts", "#sqlite").outcome());
    }

    @Test
    @DisplayName("Mapeamento de pasta antigo e exports em forma de lista")
    public void testLegacyFolderAndArrays() {
        Map<String, String> configs = Map.of(
                "packages/a/package.json", """
                        { "name": "a", "exports": { "./lib/": "./src/lib/", ".": ["./dist/x.js", "./src/index.ts"] } }
                        """);
        ImportResolver r = resolver(configs, "packages/a/src/lib/z.ts", "packages/a/src/index.ts");
        assertResolved(r.resolve("src/x.ts", "a/lib/z.ts"), "packages/a/src/lib/z.ts");
        // lista: vale a primeira alternativa que tem destino
        assertEquals(Outcome.BUILD_OUTPUT, r.resolve("src/x.ts", "a").outcome());
    }
}
