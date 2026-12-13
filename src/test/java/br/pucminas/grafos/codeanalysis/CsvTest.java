package br.pucminas.grafos.codeanalysis;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

public class CsvTest {

    @Test
    @DisplayName("Campos simples ficam sem aspas; nulos viram vazio")
    public void testSimpleLine() {
        assertEquals("a,1,true,,x.ts", Csv.line("a", 1, true, null, "x.ts"));
    }

    @Test
    @DisplayName("Vírgula, aspas e quebra de linha ficam entre aspas")
    public void testQuoting() {
        assertEquals("\"Silva, João\",\"diz \"\"oi\"\"\",\"a\nb\"", Csv.line("Silva, João", "diz \"oi\"", "a\nb"));
    }

    @Test
    @DisplayName("parse desfaz o que line faz")
    public void testRoundTrip() {
        List<String> values = List.of("Silva, João", "diz \"oi\"", "", "café.ts", "x");
        assertEquals(values, Csv.parse(Csv.line(values.toArray())));
        assertEquals(List.of(""), Csv.parse(""));
        assertEquals(List.of("", ""), Csv.parse(","));
    }

    @Test
    @DisplayName("Aspas sem fechamento são erro")
    public void testUnclosedQuote() {
        assertThrows(IllegalArgumentException.class, () -> Csv.parse("\"abc,d"));
    }
}
