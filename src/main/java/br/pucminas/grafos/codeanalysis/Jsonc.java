package br.pucminas.grafos.codeanalysis;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Leitor de JSON tolerante, no formato dos arquivos {@code tsconfig.json} e {@code package.json}.
 *
 * <p>Diferenças em relação a um leitor de JSON comum:
 *
 * <ul>
 *   <li>aceita comentários {@code //} e {@code /* *\/} e vírgula sobrando no fim de listas e objetos,
 *       como o TypeScript aceita nos {@code tsconfig};
 *   <li>preserva a <b>ordem das chaves</b> ({@link LinkedHashMap}), que define a prioridade das
 *       condições no campo {@code exports}.
 * </ul>
 *
 * <p>Valores: objeto → {@code Map<String, Object>}, lista → {@code List<Object>}, texto →
 * {@code String}, número → {@code Double}, {@code true}/{@code false} → {@code Boolean},
 * {@code null} → {@code null}.
 */
public final class Jsonc {

    private final String text;
    private int pos;

    private Jsonc(String text) {
        this.text = text;
    }

    /**
     * Lê um documento inteiro.
     *
     * @throws IllegalArgumentException se o texto não for um JSON válido
     */
    public static Object parse(String text) {
        if (text == null) {
            throw new IllegalArgumentException("O texto não pode ser nulo.");
        }
        Jsonc parser = new Jsonc(text.startsWith("﻿") ? text.substring(1) : text);
        parser.skipIgnored();
        Object value = parser.readValue();
        parser.skipIgnored();
        if (parser.pos != parser.text.length()) {
            throw parser.error("Conteúdo depois do fim do documento");
        }
        return value;
    }

    private Object readValue() {
        if (pos >= text.length()) {
            throw error("Fim inesperado");
        }
        char c = text.charAt(pos);
        return switch (c) {
            case '{' -> readObject();
            case '[' -> readArray();
            case '"' -> readString();
            default -> readLiteral();
        };
    }

    private Map<String, Object> readObject() {
        Map<String, Object> object = new LinkedHashMap<>();
        pos++;
        skipIgnored();
        while (!consume('}')) {
            if (pos >= text.length() || text.charAt(pos) != '"') {
                throw error("Esperava uma chave entre aspas");
            }
            String key = readString();
            skipIgnored();
            if (!consume(':')) {
                throw error("Esperava ':'");
            }
            skipIgnored();
            object.put(key, readValue());
            skipIgnored();
            if (consume(',')) {
                skipIgnored();
            } else if (pos >= text.length() || text.charAt(pos) != '}') {
                throw error("Esperava ',' ou '}'");
            }
        }
        return object;
    }

    private List<Object> readArray() {
        List<Object> array = new ArrayList<>();
        pos++;
        skipIgnored();
        while (!consume(']')) {
            array.add(readValue());
            skipIgnored();
            if (consume(',')) {
                skipIgnored();
            } else if (pos >= text.length() || text.charAt(pos) != ']') {
                throw error("Esperava ',' ou ']'");
            }
        }
        return array;
    }

    private String readString() {
        StringBuilder value = new StringBuilder();
        pos++;
        while (pos < text.length()) {
            char c = text.charAt(pos++);
            if (c == '"') {
                return value.toString();
            }
            if (c != '\\') {
                value.append(c);
                continue;
            }
            if (pos >= text.length()) {
                break;
            }
            char escaped = text.charAt(pos++);
            switch (escaped) {
                case 'n' -> value.append('\n');
                case 't' -> value.append('\t');
                case 'r' -> value.append('\r');
                case 'b' -> value.append('\b');
                case 'f' -> value.append('\f');
                case 'u' -> {
                    if (pos + 4 > text.length()) {
                        throw error("Escape \\u incompleto");
                    }
                    value.append((char) Integer.parseInt(text.substring(pos, pos + 4), 16));
                    pos += 4;
                }
                default -> value.append(escaped);
            }
        }
        throw error("Texto sem aspas de fechamento");
    }

    private Object readLiteral() {
        int start = pos;
        while (pos < text.length() && "{}[],:\"/ \t\r\n".indexOf(text.charAt(pos)) < 0) {
            pos++;
        }
        String token = text.substring(start, pos);
        switch (token) {
            case "true":
                return Boolean.TRUE;
            case "false":
                return Boolean.FALSE;
            case "null":
                return null;
            default:
                try {
                    return Double.parseDouble(token);
                } catch (NumberFormatException e) {
                    pos = start;
                    throw error("Valor inválido '" + token + "'");
                }
        }
    }

    /** Pula espaços e comentários. */
    private void skipIgnored() {
        while (pos < text.length()) {
            char c = text.charAt(pos);
            if (Character.isWhitespace(c)) {
                pos++;
            } else if (text.startsWith("//", pos)) {
                int end = text.indexOf('\n', pos);
                pos = end < 0 ? text.length() : end + 1;
            } else if (text.startsWith("/*", pos)) {
                int end = text.indexOf("*/", pos + 2);
                pos = end < 0 ? text.length() : end + 2;
            } else {
                return;
            }
        }
    }

    private boolean consume(char expected) {
        if (pos < text.length() && text.charAt(pos) == expected) {
            pos++;
            return true;
        }
        return false;
    }

    private IllegalArgumentException error(String message) {
        return new IllegalArgumentException(message + " na posição " + pos + ".");
    }
}
