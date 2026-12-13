package br.pucminas.grafos.codeanalysis;

import br.pucminas.grafos.codeanalysis.LineOwnershipTracker.Hunk;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

public class LineOwnershipTrackerTest {

    private static final String FILE = "src/a.ts";

    private static List<Hunk> hunks(String... headers) {
        return Arrays.stream(headers).map(Hunk::parse).toList();
    }

    /** Cria o arquivo com uma linha por dono informado. */
    private static LineOwnershipTracker trackerWith(String... lineOwners) {
        LineOwnershipTracker tracker = new LineOwnershipTracker();
        for (int i = 0; i < lineOwners.length; i++) {
            tracker.apply(FILE, hunks("@@ -" + i + ",0 +" + (i + 1) + ",1 @@"), lineOwners[i], true);
        }
        return tracker;
    }

    @Test
    @DisplayName("Arquivo novo: todas as linhas são do autor")
    public void testNewFile() {
        LineOwnershipTracker tracker = new LineOwnershipTracker();
        tracker.apply(FILE, hunks("@@ -0,0 +1,3 @@"), "alice", true);
        assertTrue(tracker.contains(FILE));
        assertEquals(List.of("alice", "alice", "alice"), tracker.owners(FILE));
    }

    @Test
    @DisplayName("Substituir uma linha no meio passa a posse só dela")
    public void testReplaceMiddleLine() {
        LineOwnershipTracker tracker = trackerWith("alice", "alice", "alice");
        tracker.apply(FILE, hunks("@@ -2 +2 @@"), "bob", true);
        assertEquals(List.of("alice", "bob", "alice"), tracker.owners(FILE));
    }

    @Test
    @DisplayName("Inserir no topo, no meio e no fim")
    public void testInsertions() {
        LineOwnershipTracker tracker = trackerWith("a", "a");
        tracker.apply(FILE, hunks("@@ -0,0 +1 @@"), "top", true);
        assertEquals(List.of("top", "a", "a"), tracker.owners(FILE));
        tracker.apply(FILE, hunks("@@ -2,0 +3,2 @@"), "mid", true);
        assertEquals(List.of("top", "a", "mid", "mid", "a"), tracker.owners(FILE));
        tracker.apply(FILE, hunks("@@ -5,0 +6 @@"), "end", true);
        assertEquals(List.of("top", "a", "mid", "mid", "a", "end"), tracker.owners(FILE));
    }

    @Test
    @DisplayName("Remover linhas sem colocar nada no lugar")
    public void testPureDeletion() {
        LineOwnershipTracker tracker = trackerWith("a", "b", "c", "d");
        tracker.apply(FILE, hunks("@@ -2,2 +1,0 @@"), "x", true);
        assertEquals(List.of("a", "d"), tracker.owners(FILE));
        tracker.apply(FILE, hunks("@@ -1 +0,0 @@"), "x", true);
        assertEquals(List.of("d"), tracker.owners(FILE));
    }

    @Test
    @DisplayName("Vários trechos no mesmo commit usam as posições da versão anterior")
    public void testSeveralHunksInOneCommit() {
        LineOwnershipTracker tracker = trackerWith("1", "2", "3", "4", "5", "6");
        // insere 2 linhas depois da 1, troca a 3 por 1 linha e apaga a 5 e a 6
        tracker.apply(FILE, hunks("@@ -1,0 +2,2 @@", "@@ -3 +5 @@", "@@ -5,2 +6,0 @@"), "bob", true);
        assertEquals(List.of("1", "bob", "bob", "2", "bob", "4"), tracker.owners(FILE));
    }

    @Test
    @DisplayName("Sem transferir posse: linhas novas herdam proporcionalmente as substituídas")
    public void testNoTransferInheritsProportionally() {
        LineOwnershipTracker tracker = trackerWith("a", "b", "c", "d");
        // 2 linhas (b, c) viram 4 linhas: b, b, c, c
        tracker.apply(FILE, hunks("@@ -2,2 +2,4 @@"), "formatter", false);
        assertEquals(List.of("a", "b", "b", "c", "c", "d"), tracker.owners(FILE));
        // 4 linhas (b, b, c, c) viram 1 linha: fica com o dono da primeira
        tracker.apply(FILE, hunks("@@ -2,4 +2 @@"), "formatter", false);
        assertEquals(List.of("a", "b", "d"), tracker.owners(FILE));
    }

    @Test
    @DisplayName("Sem transferir posse: inserção pura herda a linha de cima, ou a de baixo no topo")
    public void testNoTransferPureInsertion() {
        LineOwnershipTracker tracker = trackerWith("a", "b");
        tracker.apply(FILE, hunks("@@ -1,0 +2 @@"), "formatter", false);
        assertEquals(List.of("a", "a", "b"), tracker.owners(FILE));
        tracker.apply(FILE, hunks("@@ -0,0 +1 @@"), "formatter", false);
        assertEquals(List.of("a", "a", "a", "b"), tracker.owners(FILE));

        LineOwnershipTracker empty = new LineOwnershipTracker();
        empty.apply(FILE, hunks("@@ -0,0 +1,2 @@"), null, false);
        assertEquals(Arrays.asList(null, null), empty.owners(FILE));
        assertTrue(empty.lineCountByOwner(FILE).isEmpty());
    }

    @Test
    @DisplayName("Renomear mantém os donos e as próximas alterações usam o caminho novo")
    public void testRename() {
        LineOwnershipTracker tracker = trackerWith("a", "b");
        tracker.rename(FILE, "src/b.ts");
        assertFalse(tracker.contains(FILE));
        assertEquals(List.of("a", "b"), tracker.owners("src/b.ts"));
        tracker.apply("src/b.ts", hunks("@@ -1 +1 @@"), "c", true);
        assertEquals(List.of("c", "b"), tracker.owners("src/b.ts"));
        tracker.rename("src/b.ts", "src/b.ts");
        assertTrue(tracker.contains("src/b.ts"));
    }

    @Test
    @DisplayName("Apagar remove o arquivo; apagar o que não existe não faz nada")
    public void testDelete() {
        LineOwnershipTracker tracker = trackerWith("a");
        tracker.delete(FILE);
        assertFalse(tracker.contains(FILE));
        assertEquals(0, tracker.lineCount(FILE));
        assertEquals(List.of(), tracker.owners(FILE));
        assertDoesNotThrow(() -> tracker.delete("nao/existe.ts"));
        assertTrue(tracker.paths().isEmpty());
    }

    @Test
    @DisplayName("Contagem por dono vem ordenada da maior para a menor")
    public void testLineCountByOwner() {
        LineOwnershipTracker tracker = trackerWith("bob", "alice", "bob", "carol", "alice", "bob");
        Map<String, Integer> expected = new LinkedHashMap<>();
        expected.put("bob", 3);
        expected.put("alice", 2);
        expected.put("carol", 1);
        assertEquals(expected, tracker.lineCountByOwner(FILE));
        assertEquals(List.of("bob", "alice", "carol"), List.copyOf(tracker.lineCountByOwner(FILE).keySet()));
        assertEquals(6, tracker.lineCount(FILE));
    }

    @Test
    @DisplayName("Trecho incompatível lança exceção e não altera o arquivo")
    public void testInvalidHunksDoNotChangeState() {
        LineOwnershipTracker tracker = trackerWith("a", "b");
        // remove além do fim
        assertThrows(IllegalStateException.class,
                () -> tracker.apply(FILE, hunks("@@ -2,5 +2 @@"), "x", true));
        // posição nova inconsistente com a antiga
        assertThrows(IllegalStateException.class,
                () -> tracker.apply(FILE, hunks("@@ -1 +2 @@"), "x", true));
        // trechos fora de ordem
        assertThrows(IllegalStateException.class,
                () -> tracker.apply(FILE, hunks("@@ -2 +2 @@", "@@ -1 +1 @@"), "x", true));
        // o primeiro trecho válido não pode ter sido aplicado
        assertEquals(List.of("a", "b"), tracker.owners(FILE));
        // arquivo desconhecido com linhas a remover
        assertThrows(IllegalStateException.class,
                () -> tracker.apply("outro.ts", hunks("@@ -1 +1 @@"), "x", true));
        assertFalse(tracker.contains("outro.ts"));
    }

    @Test
    @DisplayName("Parâmetros inválidos lançam IllegalArgumentException ou IllegalStateException")
    public void testInvalidArguments() {
        LineOwnershipTracker tracker = trackerWith("a");
        assertThrows(IllegalArgumentException.class, () -> tracker.apply(null, List.of(), "x", true));
        assertThrows(IllegalArgumentException.class, () -> tracker.apply(" ", List.of(), "x", true));
        assertThrows(IllegalArgumentException.class, () -> tracker.apply(FILE, null, "x", true));
        assertThrows(IllegalArgumentException.class, () -> tracker.apply(FILE, List.of(), null, true));
        assertThrows(IllegalStateException.class, () -> tracker.rename("nao/existe.ts", "b.ts"));
        assertThrows(IllegalArgumentException.class, () -> tracker.rename(FILE, null));
        assertThrows(IllegalArgumentException.class, () -> new Hunk(-1, 0, 0, 0));
    }

    @Test
    @DisplayName("Merge: linhas iguais ao 1º pai ficam, vindas do 2º pai mantêm o dono, novas são do autor")
    public void testApplyMerge() {
        // 1º pai: a1 a2 a3 | 2º pai: a1 B a3 X (bob trocou a linha 2 e adicionou X)
        LineOwnershipTracker tracker = trackerWith("ana", "ana", "ana");
        List<String> secondOwners = List.of("ana", "bob", "ana", "bob");
        // merge: a1 B a3 X M  (M é resolução do merge)
        // do 1º pai para o merge: troca a linha 2 e adiciona 2 linhas no fim
        // do 2º pai para o merge: adiciona 1 linha no fim
        tracker.applyMerge(FILE, hunks("@@ -2 +2 @@", "@@ -3,0 +4,2 @@"), secondOwners,
                hunks("@@ -4,0 +5 @@"), "eva");
        assertEquals(List.of("ana", "bob", "ana", "bob", "eva"), tracker.owners(FILE));
    }

    @Test
    @DisplayName("Merge: arquivo que só existia no 2º pai mantém os donos de lá")
    public void testApplyMergeFileFromSecondParent() {
        LineOwnershipTracker tracker = new LineOwnershipTracker();
        tracker.applyMerge(FILE, hunks("@@ -0,0 +1,3 @@"), List.of("bob", "carol", "bob"), List.of(), "eva");
        assertEquals(List.of("bob", "carol", "bob"), tracker.owners(FILE));
    }

    @Test
    @DisplayName("Merge: posição fora do arquivo do 2º pai lança exceção sem alterar o estado")
    public void testApplyMergeInconsistentSecondParent() {
        LineOwnershipTracker tracker = trackerWith("ana");
        assertThrows(IllegalStateException.class, () ->
                tracker.applyMerge(FILE, hunks("@@ -1,0 +2,2 @@"), List.of("bob"), List.of(), "eva"));
        assertEquals(List.of("ana"), tracker.owners(FILE));
        assertThrows(IllegalArgumentException.class, () ->
                tracker.applyMerge(FILE, List.of(), null, List.of(), "eva"));
    }

    @Test
    @DisplayName("copy cria um estado independente")
    public void testCopyIsIndependent() {
        LineOwnershipTracker original = trackerWith("ana", "ana");
        LineOwnershipTracker copy = original.copy();
        copy.apply(FILE, hunks("@@ -1 +1 @@"), "bob", true);
        copy.apply("outro.ts", hunks("@@ -0,0 +1 @@"), "bob", true);
        assertEquals(List.of("ana", "ana"), original.owners(FILE));
        assertFalse(original.contains("outro.ts"));
        assertEquals(List.of("bob", "ana"), copy.owners(FILE));
    }

    @Test
    @DisplayName("setOwners substitui todas as linhas ou cria o arquivo")
    public void testSetOwners() {
        LineOwnershipTracker tracker = trackerWith("ana", "ana", "ana");
        tracker.setOwners(FILE, List.of("bob", "carol"));
        assertEquals(List.of("bob", "carol"), tracker.owners(FILE));
        tracker.setOwners("novo.ts", List.of());
        assertTrue(tracker.contains("novo.ts"));
        assertEquals(0, tracker.lineCount("novo.ts"));
        assertThrows(IllegalArgumentException.class, () -> tracker.setOwners(FILE, null));
    }

    @Test
    @DisplayName("Leitura do cabeçalho de trecho do git")
    public void testHunkParse() {
        assertEquals(new Hunk(12, 3, 12, 0), Hunk.parse("@@ -12,3 +12,0 @@"));
        assertEquals(new Hunk(5, 1, 5, 1), Hunk.parse("@@ -5 +5 @@"));
        assertEquals(new Hunk(0, 0, 1, 10), Hunk.parse("@@ -0,0 +1,10 @@ export function main() {"));
        assertThrows(IllegalArgumentException.class, () -> Hunk.parse("diff --git a/x b/x"));
        assertThrows(IllegalArgumentException.class, () -> Hunk.parse("@@ -a +b @@"));
        assertThrows(IllegalArgumentException.class, () -> Hunk.parse(null));
    }
}