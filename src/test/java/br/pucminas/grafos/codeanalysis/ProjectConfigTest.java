package br.pucminas.grafos.codeanalysis;

import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

public class ProjectConfigTest {

    @Test
    @DisplayName("Glob de workspaces: * casa um nível, ** casa vários")
    public void testGlob() {
        assertTrue(ProjectConfig.matchesGlob("packages/*", "packages/ui"));
        assertFalse(ProjectConfig.matchesGlob("packages/*", "packages/plugins/figma"));
        assertTrue(ProjectConfig.matchesGlob("packages/plugins/*", "packages/plugins/figma"));
        assertTrue(ProjectConfig.matchesGlob("packages/**", "packages/a/b/c"));
        assertTrue(ProjectConfig.matchesGlob("packages/sdk/js", "packages/sdk/js"));
        assertFalse(ProjectConfig.matchesGlob("packages/sdk/js", "packages/sdk"));
        assertTrue(ProjectConfig.matchesGlob("packages/ui-*", "packages/ui-kit"));
        assertFalse(ProjectConfig.matchesGlob("packages/ui-*", "packages/core"));
    }

    @Test
    @DisplayName("Só pacotes nas pastas de workspaces são internos; workspaces pode ser objeto")
    public void testWorkspacePackages() {
        ProjectConfig config = ProjectConfig.from(Map.of(
                "package.json", "{ \"workspaces\": { \"packages\": [\"packages/*\", \"!packages/ignorado\"] } }",
                "packages/ui/package.json", "{ \"name\": \"@opencode/ui\" }",
                "packages/sem-nome/package.json", "{ }",
                "tools/x/package.json", "{ \"name\": \"x\" }"));
        assertEquals(Set.of("@opencode/ui"), config.workspacePackageNames());
        assertEquals("packages/ui", config.workspacePackage("@opencode/ui").orElseThrow().dir());
        assertTrue(config.workspacePackage("x").isEmpty());
    }

    @Test
    @DisplayName("tsconfig mais próximo e package.json com imports mais próximo")
    public void testNearest() {
        ProjectConfig config = ProjectConfig.from(Map.of(
                "tsconfig.json", "{}",
                "packages/app/tsconfig.json", "{ \"compilerOptions\": { \"paths\": { \"@/*\": [\"./src/*\"] } } }",
                "packages/app/tsconfig.build.json", "{ \"compilerOptions\": { \"paths\": { \"x\": [\"y\"] } } }",
                "packages/app/package.json", "{ \"name\": \"app\", \"imports\": { \"#a\": \"./a.ts\" } }"));
        assertEquals("packages/app", config.governingTsConfig("packages/app/src/deep").orElseThrow().dir());
        assertEquals(Map.of("@/*", java.util.List.of("./src/*")),
                config.governingTsConfig("packages/app/src").orElseThrow().paths());
        assertEquals("", config.governingTsConfig("packages/other").orElseThrow().dir());
        assertEquals("packages/app", config.nearestPackageWithImports("packages/app/src/x").orElseThrow().dir());
        assertTrue(config.nearestPackageWithImports("packages/other").isEmpty());
    }

    @Test
    @DisplayName("Arquivo inválido vira aviso e não interrompe a leitura")
    public void testWarnings() {
        ProjectConfig config = ProjectConfig.from(Map.of(
                "package.json", "{ \"workspaces\": [\"packages/*\"] }",
                "packages/a/package.json", "{ quebrado",
                "packages/b/package.json", "{ \"name\": \"b\" }",
                "README.md", "# não é configuração"));
        assertEquals(1, config.warnings().size());
        assertTrue(config.warnings().get(0).startsWith("packages/a/package.json"));
        assertTrue(config.workspacePackage("b").isPresent());
        assertTrue(ProjectConfig.isConfigFile("packages/a/tsconfig.build.json"));
        assertFalse(ProjectConfig.isConfigFile("packages/a/tsconfig.ts"));
    }

    @Test
    @DisplayName("join normaliza . e .. e recusa sair da raiz")
    public void testJoin() {
        assertEquals("a/c", ProjectConfig.join("a/b", "../c"));
        assertEquals("a/b/c", ProjectConfig.join("a/b", "./c"));
        assertEquals("c", ProjectConfig.join("", "c"));
        assertEquals(null, ProjectConfig.join("a", "../../c"));
    }
}
