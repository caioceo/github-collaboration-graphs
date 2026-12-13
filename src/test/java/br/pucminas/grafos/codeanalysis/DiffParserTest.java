package br.pucminas.grafos.codeanalysis;

import br.pucminas.grafos.codeanalysis.LineOwnershipTracker.Hunk;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

public class DiffParserTest {

    private static List<List<FileChange>> parse(String text) throws IOException {
        List<List<FileChange>> blocks = new ArrayList<>();
        int count = DiffParser.parse(new BufferedReader(new StringReader(text)), blocks::add);
        assertEquals(count, blocks.size());
        return blocks;
    }

    @Test
    @DisplayName("Modificação, criação, remoção e renomeação em um bloco")
    public void testAllChangeKinds() throws IOException {
        String text = """
                #DIFF

                diff --git a/src/a.ts b/src/a.ts
                index 111..222 100644
                --- a/src/a.ts
                +++ b/src/a.ts
                @@ -2 +2 @@ export function a() {
                -  return 1
                +  return 2
                @@ -10,0 +11,2 @@
                +linha nova
                +outra
                diff --git a/src/new.ts b/src/new.ts
                new file mode 100644
                index 000..333
                --- /dev/null
                +++ b/src/new.ts
                @@ -0,0 +1,3 @@
                +a
                +b
                +c
                diff --git a/src/old.ts b/src/old.ts
                deleted file mode 100644
                index 444..000
                --- a/src/old.ts
                +++ /dev/null
                @@ -1,2 +0,0 @@
                -x
                -y
                diff --git a/src/from.ts b/src/to.ts
                similarity index 90%
                rename from src/from.ts
                rename to src/to.ts
                index 555..666 100644
                --- a/src/from.ts
                +++ b/src/to.ts
                @@ -5 +5 @@
                -velha
                +nova
                """;
        List<List<FileChange>> blocks = parse(text);
        assertEquals(1, blocks.size());
        List<FileChange> changes = blocks.get(0);
        assertEquals(4, changes.size());

        assertEquals(new FileChange("src/a.ts", "src/a.ts",
                List.of(new Hunk(2, 1, 2, 1), new Hunk(10, 0, 11, 2)), "222"), changes.get(0));
        assertFalse(changes.get(0).isAdded() || changes.get(0).isDeleted() || changes.get(0).isRenamed());

        assertTrue(changes.get(1).isAdded());
        assertEquals("src/new.ts", changes.get(1).newPath());
        assertEquals(List.of(new Hunk(0, 0, 1, 3)), changes.get(1).hunks());
        assertEquals("333", changes.get(1).newBlob());

        assertTrue(changes.get(2).isDeleted());
        assertEquals("src/old.ts", changes.get(2).oldPath());
        assertEquals(null, changes.get(2).newBlob());

        assertTrue(changes.get(3).isRenamed());
        assertEquals("src/from.ts", changes.get(3).oldPath());
        assertEquals("src/to.ts", changes.get(3).newPath());
        assertEquals(List.of(new Hunk(5, 1, 5, 1)), changes.get(3).hunks());
        assertEquals("666", changes.get(3).newBlob());
    }

    @Test
    @DisplayName("Identificador do conteúdo novo vem da linha index")
    public void testBlobFromIndexLine() {
        assertEquals("3c4d", DiffParser.blobFromIndexLine("index 1a2b..3c4d 100644"));
        assertEquals("3c4d", DiffParser.blobFromIndexLine("index 1a2b..3c4d"));
        assertEquals(null, DiffParser.blobFromIndexLine("index 1a2b..0000000"));
    }

    @Test
    @DisplayName("Blocos vazios são mantidos, um por pedido")
    public void testEmptyBlocks() throws IOException {
        String text = """
                #DIFF
                #DIFF

                diff --git a/x.ts b/x.ts
                @@ -1 +1 @@
                -a
                +b
                #DIFF
                """;
        List<List<FileChange>> blocks = parse(text);
        assertEquals(3, blocks.size());
        assertTrue(blocks.get(0).isEmpty());
        assertEquals(1, blocks.get(1).size());
        assertTrue(blocks.get(2).isEmpty());
    }

    @Test
    @DisplayName("Renomeação sem mudança de conteúdo não tem trechos")
    public void testPureRename() throws IOException {
        String text = """
                #DIFF
                diff --git a/a b.ts b/c d.ts
                similarity index 100%
                rename from a b.ts
                rename to c d.ts
                """;
        FileChange change = parse(text).get(0).get(0);
        assertEquals(new FileChange("a b.ts", "c d.ts", List.of()), change);
    }

    @Test
    @DisplayName("Linhas de conteúdo que parecem cabeçalho não confundem o leitor")
    public void testContentLinesThatLookLikeHeaders() throws IOException {
        String text = """
                #DIFF
                diff --git a/x.ts b/x.ts
                @@ -1,3 +1,3 @@
                --- a/fake.ts
                -rename from y
                -deleted file mode 100644
                +++ b/fake.ts
                +new file mode 100644
                +rename to z
                """;
        FileChange change = parse(text).get(0).get(0);
        assertEquals(new FileChange("x.ts", "x.ts", List.of(new Hunk(1, 3, 1, 3))), change);
    }

    @Test
    @DisplayName("Caminhos com espaço, aspas e acentos")
    public void testSpecialPaths() throws IOException {
        String text = """
                #DIFF
                diff --git a/minha pasta/arquivo b/x.ts b/minha pasta/arquivo b/x.ts
                @@ -1 +1 @@
                -a
                +b
                diff --git "a/caf\\303\\251 \\"x\\".ts" "b/caf\\303\\251 \\"x\\".ts"
                new file mode 100644
                @@ -0,0 +1 @@
                +a
                """;
        List<FileChange> changes = parse(text).get(0);
        assertEquals("minha pasta/arquivo b/x.ts", changes.get(0).newPath());
        assertEquals("café \"x\".ts", changes.get(1).newPath());
        assertTrue(changes.get(1).isAdded());
    }

    @Test
    @DisplayName("unquote decodifica escapes do git e mantém texto sem aspas")
    public void testUnquote() {
        assertEquals("a.ts", DiffParser.unquote("a.ts"));
        assertEquals("tab\there.ts", DiffParser.unquote("\"tab\\there.ts\""));
        assertEquals("ação.ts", DiffParser.unquote("\"a\\303\\247\\303\\243o.ts\""));
        assertEquals("barra\\.ts", DiffParser.unquote("\"barra\\\\.ts\""));
    }

    @Test
    @DisplayName("Conteúdo antes do primeiro bloco é erro; entrada vazia não tem blocos")
    public void testInvalidAndEmptyInput() throws IOException {
        assertThrows(IllegalStateException.class, () -> parse("diff --git a/x b/x\n#DIFF\n"));
        assertEquals(0, parse("").size());
        assertEquals(0, parse("\n\n").size());
    }
}