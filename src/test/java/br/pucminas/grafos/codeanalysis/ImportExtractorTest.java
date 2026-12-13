package br.pucminas.grafos.codeanalysis;

import br.pucminas.grafos.codeanalysis.ImportExtractor.ImportReference;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

public class ImportExtractorTest {

    private static ImportReference value(String specifier) {
        return new ImportReference(specifier, false);
    }

    private static ImportReference type(String specifier) {
        return new ImportReference(specifier, true);
    }

    private static void assertImports(String source, ImportReference... expected) {
        assertEquals(List.of(expected), ImportExtractor.extract(source), source);
    }

    @Test
    @DisplayName("Imports estáticos comuns são extraídos como execução")
    public void testStaticImports() {
        assertImports("""
                import a from './a'
                import { b, c as d } from "./b";
                import * as ns from '@opencode-ai/sdk';
                import e, { f } from "./e";
                import e2, * as ns2 from './e2';
                import './side-effect';
                """,
                value("./a"), value("./b"), value("@opencode-ai/sdk"),
                value("./e"), value("./e2"), value("./side-effect"));
    }

    @Test
    @DisplayName("Import em várias linhas é extraído")
    public void testMultilineImport() {
        assertImports("""
                import {
                  alpha,
                  beta, // comentário no meio
                  gamma,
                } from
                  "./greek";
                """,
                value("./greek"));
    }

    @Test
    @DisplayName("import type é só de tipo")
    public void testImportTypeKeyword() {
        assertImports("""
                import type { A } from './a';
                import type B from './b';
                import type * as C from './c';
                """,
                type("./a"), type("./b"), type("./c"));
    }

    @Test
    @DisplayName("Nomes com type dentro das chaves: só de tipo apenas se todos forem tipos")
    public void testInlineTypeSpecifiers() {
        assertImports("""
                import { type A, type B as C } from './all-types';
                import { type A, b } from './mixed';
                import d, { type E } from './default-and-type';
                import { type } from './named-type';
                import { type as t } from './renamed-type';
                import {} from './empty';
                """,
                type("./all-types"), value("./mixed"), value("./default-and-type"),
                value("./named-type"), value("./renamed-type"), value("./empty"));
    }

    @Test
    @DisplayName("Import padrão chamado type não é confundido com import type")
    public void testDefaultImportNamedType() {
        assertImports("""
                import type from './x';
                import type, { y } from './y';
                """,
                value("./x"), value("./y"));
    }

    @Test
    @DisplayName("Reexportações com from são extraídas")
    public void testReExports() {
        assertImports("""
                export * from './all';
                export * as ns from './namespaced';
                export { a, b as c } from './named';
                export type { T } from './types';
                export type * from './all-types';
                export { type U, type V } from './inline-types';
                export { type W, x } from './mixed';
                """,
                value("./all"), value("./namespaced"), value("./named"),
                type("./types"), type("./all-types"), type("./inline-types"), value("./mixed"));
    }

    @Test
    @DisplayName("Exportações locais, sem from, são ignoradas")
    public void testLocalExportsAreIgnored() {
        assertImports("""
                const a = 1, b = 2;
                export { a, b };
                export type Foo = { from: string };
                export const from = "./not-an-import";
                export default function main() {}
                export interface Bar { x: number }
                """);
    }

    @Test
    @DisplayName("import() dinâmico é execução, typeof import() é só de tipo")
    public void testDynamicImports() {
        assertImports("""
                const m = await import('./lazy');
                const n = import(`./template-literal`);
                const o = import('./with-options', { with: { type: 'json' } });
                type P = typeof import('./type-position');
                const q = import(variable);
                const r = import(`./${name}.ts`);
                const url = import.meta.url;
                """,
                value("./lazy"), value("./template-literal"), value("./with-options"),
                type("./type-position"));
    }

    @Test
    @DisplayName("require e import = require são extraídos, require.resolve não")
    public void testRequire() {
        assertImports("""
                const fs = require('node:fs');
                import path = require("path");
                import type T = require('./types');
                const p = require.resolve('./not-a-dependency');
                const require2 = require;
                const x = obj.require('./not-a-dependency');
                """,
                value("node:fs"), value("path"), type("./types"));
    }

    @Test
    @DisplayName("Propriedades e métodos chamados import não são imports")
    public void testMemberAccessIsIgnored() {
        assertImports("""
                const config = { import: './not-a-dependency' };
                loader.import('./not-a-dependency');
                loader?.import('./not-a-dependency');
                class Loader { import(path: string) { return path } }
                """);
    }

    @Test
    @DisplayName("Comentários e strings com a palavra import são ignorados")
    public void testCommentsAndStringsAreIgnored() {
        assertImports("""
                // import a from './comment';
                /* import b from './block';
                   export * from './block2'; */
                /**
                 * import c from './jsdoc'
                 */
                const s = "import d from './string'";
                const t = 'export * from "./string2"';
                const u = `import e from './template'`;
                import real from './real';
                """,
                value("./real"));
    }

    @Test
    @DisplayName("Código dentro de ${} de um template é lido normalmente")
    public void testTemplateSubstitution() {
        assertImports("""
                const s = `antes ${ (await import('./inside')).default } depois { import x from './fake' }`;
                const t = `a ${ `b ${ require('./nested') }` } c`;
                import after from './after';
                """,
                value("./inside"), value("./nested"), value("./after"));
    }

    @Test
    @DisplayName("Expressão regular com aspas não atrapalha o resto do arquivo")
    public void testRegexWithQuotes() {
        assertImports("""
                const quotes = /['"`]/g;
                const slash = /[/]import x from '.\\/fake'/;
                const ratio = total / count / 2;
                import after from './after';
                """,
                value("./after"));
    }

    @Test
    @DisplayName("JSX com apóstrofo e tag de fechamento não atrapalha o resto do arquivo")
    public void testJsxText() {
        assertImports("""
                import { Show } from 'solid-js';
                const A = () => <p>Don't stop, it's fine</p>;
                const B = () => <div class="x"><span>ok</span></div>;
                const C = () => <Show when={x}>{y}</Show>;
                import after from './after';
                """,
                value("solid-js"), value("./after"));
    }

    @Test
    @DisplayName("Shebang na primeira linha é ignorado")
    public void testShebang() {
        assertImports("""
                #!/usr/bin/env bun
                import main from './main';
                """,
                value("./main"));
    }

    @Test
    @DisplayName("Import com atributos (with) é extraído")
    public void testImportAttributes() {
        assertImports("""
                import data from './data.json' with { type: 'json' };
                """,
                value("./data.json"));
    }

    @Test
    @DisplayName("extract mantém repetidos; extractDistinct junta por caminho")
    public void testDistinct() {
        String source = """
                import type { A } from './a';
                import { b } from './a';
                import type { C } from './c';
                import type { D } from './c';
                import './e';
                """;
        assertEquals(5, ImportExtractor.extract(source).size());
        assertEquals(List.of(value("./a"), type("./c"), value("./e")),
                ImportExtractor.extractDistinct(source));
    }

    @Test
    @DisplayName("Arquivo vazio ou sem imports devolve lista vazia")
    public void testNoImports() {
        assertImports("");
        assertImports("const x = 1;\nexport default x;\n");
    }

    @Test
    @DisplayName("Arquivo malformado não lança exceção")
    public void testMalformedSourceDoesNotThrow() {
        assertDoesNotThrow(() -> ImportExtractor.extract("import { a, b from './x'"));
        assertDoesNotThrow(() -> ImportExtractor.extract("export {"));
        assertDoesNotThrow(() -> ImportExtractor.extract("const s = `abc ${ x "));
        assertDoesNotThrow(() -> ImportExtractor.extract("/* sem fim"));
        assertDoesNotThrow(() -> ImportExtractor.extract("import"));
        assertDoesNotThrow(() -> ImportExtractor.extract("'\\"));
    }

    @Test
    @DisplayName("Conteúdo nulo lança IllegalArgumentException")
    public void testNullSourceThrows() {
        assertThrows(IllegalArgumentException.class, () -> ImportExtractor.extract(null));
        assertThrows(IllegalArgumentException.class, () -> ImportExtractor.extractDistinct(null));
    }
}
