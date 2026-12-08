package br.pucminas.grafos.controller;

import br.pucminas.grafos.model.github.User;
import java.util.List;
import java.util.OptionalInt;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

public class UserIndexerTest {

    @Test
    @DisplayName("Indexador cria mapeamento biunívoco contínuo 0..n-1 ordenado determinísticamente por id")
    public void testDeterministicBijectiveMapping() {
        User carol = new User(300L, "Carol", "User");
        User alice = new User(100L, "Alice", "User");
        User bob = new User(200L, "Bob", "User");
        User aliceDuplicate = new User(100L, "Alice", "User");

        UserIndexer indexer = UserIndexer.fromUsers(List.of(carol, alice, bob, aliceDuplicate));

        assertEquals(3, indexer.size());
        assertEquals(0, indexer.indexOfUserId(100L));
        assertEquals(1, indexer.indexOfUserId(200L));
        assertEquals(2, indexer.indexOfUserId(300L));

        assertEquals(alice, indexer.userAt(0));
        assertEquals(bob, indexer.userAt(1));
        assertEquals(carol, indexer.userAt(2));

        assertEquals(100L, indexer.userIdAt(0));
        assertEquals("Bob", indexer.loginAt(1));
        assertTrue(indexer.containsUserId(300L));
        assertFalse(indexer.containsUserId(999L));

        assertEquals(OptionalInt.of(0), indexer.indexOfLogin("alice"));
        assertEquals(OptionalInt.of(2), indexer.indexOfLogin("CAROL"));
        assertEquals(OptionalInt.empty(), indexer.indexOfLogin("desconhecido"));

        assertEquals("Alice", indexer.vertexLabels().get(0));
        assertEquals("Bob", indexer.vertexLabels().get(1));
        assertEquals("Carol", indexer.vertexLabels().get(2));
    }

    @Test
    @DisplayName("Consultas inválidas lançam exceções claras")
    public void testInvalidLookupsThrow() {
        UserIndexer indexer = UserIndexer.fromUsers(List.of(new User(10L, "dev1", "User")));

        assertThrows(IllegalArgumentException.class, () -> indexer.indexOfUserId(999L));
        assertThrows(IndexOutOfBoundsException.class, () -> indexer.userAt(-1));
        assertThrows(IndexOutOfBoundsException.class, () -> indexer.userAt(1));
        assertThrows(NullPointerException.class, () -> UserIndexer.fromUsers(null));
    }
}
