package br.pucminas.grafos.codeanalysis;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

public class PathFilterTest {

    @Test
    @DisplayName("Código de produção comum entra no grafo e na autoria")
    public void testProductionCodeCountsEverywhere() {
        String[] paths = {
            "packages/opencode/src/session/prompt.ts",
            "packages/app/src/pages/session.tsx",
            "script/release.ts",
            "packages/docs/examples/run.ts",
            "vite.config.ts",
            "index.ts"
        };
        for (String path : paths) {
            assertTrue(PathFilter.entersDependencyGraph(path), path);
            assertTrue(PathFilter.countsForAuthorship(path), path);
        }
    }

    @Test
    @DisplayName("Arquivos que não são .ts/.tsx ficam fora dos dois lados")
    public void testOtherExtensionsAreOut() {
        String[] paths = {
            "README.md",
            "packages/app/src/index.js",
            "packages/app/package.json",
            "packages/app/src/logo.svg",
            "packages/core/src/native.rs",
            "packages/app/src/pagets",
            "packages/app/src/foo.ts.bak"
        };
        for (String path : paths) {
            assertFalse(PathFilter.entersDependencyGraph(path), path);
            assertFalse(PathFilter.countsForAuthorship(path), path);
        }
    }

    @Test
    @DisplayName("Declarações de tipos (.d.ts) ficam fora dos dois lados")
    public void testDeclarationFilesAreOut() {
        String[] paths = {
            "packages/app/src/sst-env.d.ts",
            "services/site/src/global.d.ts",
            "packages/plugins/figma/skills/figma-use/references/plugin-api-standalone.d.ts"
        };
        for (String path : paths) {
            assertFalse(PathFilter.entersDependencyGraph(path), path);
            assertFalse(PathFilter.countsForAuthorship(path), path);
        }
    }

    @Test
    @DisplayName("Testes por sufixo ficam fora dos dois lados")
    public void testTestFilesBySuffixAreOut() {
        String[] paths = {
            "packages/core/src/session/runner.test.ts",
            "packages/app/src/pages/session.test.tsx",
            "packages/app/src/utils/format.spec.ts",
            "packages/app/src/utils/format.spec.tsx"
        };
        for (String path : paths) {
            assertFalse(PathFilter.entersDependencyGraph(path), path);
            assertFalse(PathFilter.countsForAuthorship(path), path);
        }
    }

    @Test
    @DisplayName("Arquivos dentro de pastas de teste ficam fora dos dois lados, em qualquer nível")
    public void testFilesInsideTestDirectoriesAreOut() {
        String[] paths = {
            "packages/core/test/session-runner.ts",
            "packages/core/tests/helpers.ts",
            "packages/app/src/__tests__/render.tsx",
            "packages/app/src/__mocks__/api.ts",
            "packages/app/test/fixture/data.ts",
            "packages/app/test/fixtures/data.ts",
            "packages/app/e2e/login.ts",
            "test/index.ts"
        };
        for (String path : paths) {
            assertFalse(PathFilter.entersDependencyGraph(path), path);
            assertFalse(PathFilter.countsForAuthorship(path), path);
        }
    }

    @Test
    @DisplayName("Pré-visualização de componentes (lab, stories, storybook) fica fora dos dois lados")
    public void testComponentPreviewsAreOut() {
        String[] paths = {
            "packages/lab/src/main.tsx",
            "packages/lab/mocks/app/context/local.ts",
            "packages/lab/playwright/run.ts",
            "packages/app/src/lab/catalog.ts",
            "packages/session-ui/src/timeline-next/lab/compare.lab.tsx",
            "packages/gui-plugins/src/ssh/dialog.lab.tsx",
            "packages/ui/src/button/button.stories.tsx",
            "packages/stories/src/index.ts",
            "packages/storybook/.storybook/preview.tsx",
            "packages/tui/src/feature-plugins/system/storybook/index.tsx",
            "packages/ui/src/spinner/one-cell-spinner.fixtures.ts",
            "packages/app/src/x.fixture.tsx",
            "packages/app/component-tests/dialog.ts",
            "packages/cli-rs/parity/lib/fake-server.ts",
            "packages/cli-rs/parity/scenarios/run/basic.ts"
        };
        for (String path : paths) {
            assertFalse(PathFilter.entersDependencyGraph(path), path);
            assertFalse(PathFilter.countsForAuthorship(path), path);
        }
    }

    @Test
    @DisplayName("Nome parecido com teste, mas que não é teste, continua valendo")
    public void testNamesThatOnlyLookLikeTestsAreKept() {
        String[] paths = {
            "packages/app/src/test.ts",
            "packages/app/src/tests.ts",
            "packages/app/src/testing/helpers.ts",
            "packages/app/src/test-utils/render.ts",
            "packages/app/src/contest/entry.ts",
            "packages/app/src/latest.ts",
            "packages/app/src/e2e-config.ts",
            "packages/app/src/labels.ts",
            "packages/app/src/laboratory/run.ts",
            "packages/app/src/lab.ts",
            "packages/app/src/storyboard/view.tsx",
            "packages/app/src/mock.ts",
            "packages/app/src/history.stories-loader.ts"
        };
        for (String path : paths) {
            assertTrue(PathFilter.entersDependencyGraph(path), path);
            assertTrue(PathFilter.countsForAuthorship(path), path);
        }
    }

    @Test
    @DisplayName("Arquivos gerados ficam no grafo de código, mas sem autoria")
    public void testGeneratedFilesAreInGraphButNotInAuthorship() {
        String[] paths = {
            "packages/sdk/js/src/v2/gen/types.gen.ts",
            "packages/sdk/js/src/v2/gen/sdk.gen.ts",
            "packages/client/src/promise/generated/types.ts",
            "packages/client/src/generated/deep/inner/file.tsx"
        };
        for (String path : paths) {
            assertTrue(PathFilter.entersDependencyGraph(path), path);
            assertFalse(PathFilter.countsForAuthorship(path), path);
        }
    }

    @Test
    @DisplayName("models-snapshot.ts fica no grafo de código, mas sem autoria")
    public void testModelsSnapshotIsInGraphButNotInAuthorship() {
        String path = "packages/opencode/src/provider/models-snapshot.ts";
        assertTrue(PathFilter.entersDependencyGraph(path));
        assertFalse(PathFilter.countsForAuthorship(path));

        assertTrue(PathFilter.countsForAuthorship("packages/opencode/src/provider/models.ts"));
        assertTrue(PathFilter.countsForAuthorship("packages/opencode/src/provider/models-snapshot-loader.ts"));
    }

    @Test
    @DisplayName("Teste gerado ou snapshot dentro de pasta de teste continua fora dos dois lados")
    public void testExclusionFromGraphWinsOverOtherRules() {
        String[] paths = {
            "packages/core/test/generated/types.ts",
            "packages/core/test/models-snapshot.ts",
            "packages/core/src/types.gen.test.ts"
        };
        for (String path : paths) {
            assertFalse(PathFilter.entersDependencyGraph(path), path);
            assertFalse(PathFilter.countsForAuthorship(path), path);
        }
    }

    @Test
    @DisplayName("Separadores do Windows e prefixos ./ e / são normalizados")
    public void testPathNormalization() {
        assertTrue(PathFilter.entersDependencyGraph("packages\\app\\src\\main.ts"));
        assertTrue(PathFilter.entersDependencyGraph("./packages/app/src/main.ts"));
        assertTrue(PathFilter.entersDependencyGraph("/packages/app/src/main.ts"));
        assertFalse(PathFilter.entersDependencyGraph("packages\\app\\test\\main.ts"));
        assertFalse(PathFilter.entersDependencyGraph("./packages/app/src/main.test.ts"));
        assertFalse(PathFilter.countsForAuthorship("packages\\sdk\\gen\\types.gen.ts"));
    }

    @Test
    @DisplayName("Caminho nulo, vazio ou em branco lança IllegalArgumentException")
    public void testInvalidPathThrows() {
        assertThrows(IllegalArgumentException.class, () -> PathFilter.entersDependencyGraph(null));
        assertThrows(IllegalArgumentException.class, () -> PathFilter.entersDependencyGraph(""));
        assertThrows(IllegalArgumentException.class, () -> PathFilter.entersDependencyGraph("   "));
        assertThrows(IllegalArgumentException.class, () -> PathFilter.countsForAuthorship(null));
        assertThrows(IllegalArgumentException.class, () -> PathFilter.countsForAuthorship(""));
    }
}