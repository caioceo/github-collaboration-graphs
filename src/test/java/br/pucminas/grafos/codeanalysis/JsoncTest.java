package br.pucminas.grafos.codeanalysis;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

public class JsoncTest {

    @Test
    @DisplayName("Lê objetos, listas, textos, números, booleanos e null")
    public void testValues() {
        Object value = Jsonc.parse("{\"a\": [1, 2.5, -3e2], \"b\": true, \"c\": false, \"d\": null, \"e\": \"x\\ty\\u0041\"}");
        Map<?, ?> map = (Map<?, ?>) value;
        assertEquals(List.of(1.0, 2.5, -300.0), map.get("a"));
        assertEquals(Boolean.TRUE, map.get("b"));
        assertEquals(Boolean.FALSE, map.get("c"));
        assertTrue(map.containsKey("d"));
        assertEquals(null, map.get("d"));
        assertEquals("x\tyA", map.get("e"));
    }

    @Test
    @DisplayName("Preserva a ordem das chaves")
    public void testKeyOrder() {
        Map<?, ?> map = (Map<?, ?>) Jsonc.parse("{\"workerd\": 1, \"bun\": 2, \"node\": 3, \"default\": 4}");
        assertEquals(List.of("workerd", "bun", "node", "default"), List.copyOf(map.keySet()));
    }

    @Test
    @DisplayName("Aceita comentários, vírgula sobrando e BOM, como nos tsconfig")
    public void testTsconfigSyntax() {
        String text = "﻿{\n"
                + "  // comentário de linha\n"
                + "  \"$schema\": \"https://json.schemastore.org/tsconfig\", /* bloco */\n"
                + "  \"compilerOptions\": {\n"
                + "    \"paths\": { \"@/*\": [\"./src/*\",], },\n"
                + "  },\n"
                + "}\n";
        Map<?, ?> map = (Map<?, ?>) Jsonc.parse(text);
        assertEquals("https://json.schemastore.org/tsconfig", map.get("$schema"));
        Map<?, ?> paths = (Map<?, ?>) ((Map<?, ?>) map.get("compilerOptions")).get("paths");
        assertEquals(List.of("./src/*"), paths.get("@/*"));
    }

    @Test
    @DisplayName("Texto inválido lança IllegalArgumentException")
    public void testInvalid() {
        for (String text : Arrays.asList("{", "{\"a\" 1}", "[1 2]", "{a: 1}", "\"sem fim", "tru", "{} x")) {
            assertThrows(IllegalArgumentException.class, () -> Jsonc.parse(text), text);
        }
        assertThrows(IllegalArgumentException.class, () -> Jsonc.parse(null));
    }
}
