package br.pucminas.grafos.codeanalysis;

import java.util.ArrayList;
import java.util.List;

/**
 * Escrita e leitura de linhas CSV no padrão RFC 4180: campos separados por vírgula; campos com
 * vírgula, aspas ou quebra de linha ficam entre aspas, e as aspas internas viram {@code ""}.
 */
public final class Csv {

    private Csv() {
    }

    /** Monta uma linha (sem a quebra de linha no fim). Valores nulos viram campo vazio. */
    public static String line(Object... values) {
        StringBuilder line = new StringBuilder();
        for (int i = 0; i < values.length; i++) {
            if (i > 0) {
                line.append(',');
            }
            line.append(field(values[i] == null ? "" : String.valueOf(values[i])));
        }
        return line.toString();
    }

    /** Um campo, com aspas se precisar. */
    public static String field(String value) {
        boolean quote = value.indexOf(',') >= 0 || value.indexOf('"') >= 0
                || value.indexOf('\n') >= 0 || value.indexOf('\r') >= 0;
        return quote ? '"' + value.replace("\"", "\"\"") + '"' : value;
    }

    /**
     * Separa uma linha em campos.
     *
     * @throws IllegalArgumentException se houver aspas sem fechamento
     */
    public static List<String> parse(String line) {
        List<String> fields = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (quoted) {
                if (c == '"' && i + 1 < line.length() && line.charAt(i + 1) == '"') {
                    current.append('"');
                    i++;
                } else if (c == '"') {
                    quoted = false;
                } else {
                    current.append(c);
                }
            } else if (c == '"') {
                quoted = true;
            } else if (c == ',') {
                fields.add(current.toString());
                current.setLength(0);
            } else {
                current.append(c);
            }
        }
        if (quoted) {
            throw new IllegalArgumentException("Aspas sem fechamento na linha CSV: " + line);
        }
        fields.add(current.toString());
        return fields;
    }
}
