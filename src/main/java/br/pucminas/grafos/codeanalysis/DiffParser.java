package br.pucminas.grafos.codeanalysis;

import br.pucminas.grafos.codeanalysis.LineOwnershipTracker.Hunk;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Lê a saída de {@code git diff-tree --stdin -r -M -p -U0 --pretty=tformat:#DIFF}.
 *
 * <p>Cada pedido feito ao {@code diff-tree} gera um <b>bloco</b> que começa com a linha
 * {@value #BLOCK_MARKER} e contém as mudanças de vários arquivos. Cada bloco vira uma lista de
 * {@link FileChange}, entregue na mesma ordem dos pedidos.
 *
 * <p>Os caminhos vêm do cabeçalho {@code diff --git a/X b/X} e, em renomeações, das linhas
 * {@code rename from}/{@code rename to}. As linhas {@code ---}/{@code +++} não são usadas, porque
 * uma linha removida cujo texto comece com {@code "-- a/"} seria confundida com elas. O conteúdo das
 * linhas alteradas é ignorado: só interessam as posições dos trechos.
 */
public final class DiffParser {

    /** Linha que abre cada bloco (passada ao git em {@code --pretty=tformat:}). */
    public static final String BLOCK_MARKER = "#DIFF";

    private DiffParser() {
    }

    /**
     * Lê todos os blocos da entrada.
     *
     * @param input   saída do {@code git diff-tree}
     * @param onBlock recebe as mudanças de cada bloco, na ordem
     * @return quantidade de blocos lidos
     * @throws IOException           se a leitura falhar
     * @throws IllegalStateException se houver conteúdo antes do primeiro bloco
     */
    public static int parse(BufferedReader input, Consumer<List<FileChange>> onBlock) throws IOException {
        int blocks = 0;
        List<FileChange> changes = null;
        Entry entry = null;
        String line;
        while ((line = input.readLine()) != null) {
            if (line.equals(BLOCK_MARKER)) {
                if (changes != null) {
                    finish(entry, changes);
                    onBlock.accept(changes);
                }
                changes = new ArrayList<>();
                entry = null;
                blocks++;
                continue;
            }
            if (changes == null) {
                if (line.isEmpty()) {
                    continue;
                }
                throw new IllegalStateException("Conteúdo antes do primeiro bloco: " + line);
            }
            if (line.startsWith("diff --git ")) {
                finish(entry, changes);
                entry = new Entry(pathFromHeader(line.substring("diff --git ".length())));
            } else if (entry == null) {
                continue; // linha em branco entre o marcador e o primeiro arquivo
            } else if (line.startsWith("@@ ")) {
                entry.inHunks = true;
                entry.hunks.add(Hunk.parse(line));
            } else if (entry.inHunks) {
                continue; // conteúdo das linhas (+, -, \)
            } else if (line.startsWith("new file mode")) {
                entry.added = true;
            } else if (line.startsWith("deleted file mode")) {
                entry.deleted = true;
            } else if (line.startsWith("rename from ")) {
                entry.oldPath = unquote(line.substring("rename from ".length()));
            } else if (line.startsWith("rename to ")) {
                entry.newPath = unquote(line.substring("rename to ".length()));
            } else if (line.startsWith("index ")) {
                entry.newBlob = blobFromIndexLine(line);
            }
        }
        if (changes != null) {
            finish(entry, changes);
            onBlock.accept(changes);
        }
        return blocks;
    }

    private static final class Entry {
        String oldPath;
        String newPath;
        String newBlob;
        boolean added;
        boolean deleted;
        boolean inHunks;
        final List<Hunk> hunks = new ArrayList<>();

        Entry(String path) {
            this.oldPath = path;
            this.newPath = path;
        }
    }

    private static void finish(Entry entry, List<FileChange> changes) {
        if (entry == null) {
            return;
        }
        changes.add(new FileChange(
                entry.added ? null : entry.oldPath,
                entry.deleted ? null : entry.newPath,
                entry.hunks,
                entry.deleted ? null : entry.newBlob));
    }

    /** {@code index 1a2b..3c4d 100644} → {@code 3c4d}; {@code null} se o novo for só zeros (apagado). */
    static String blobFromIndexLine(String line) {
        String[] parts = line.substring("index ".length()).split("[ .]+");
        if (parts.length < 2 || parts[1].chars().allMatch(c -> c == '0')) {
            return null;
        }
        return parts[1];
    }

    /**
     * Extrai o caminho de {@code a/X b/X}. Sem renomeação, os dois lados são iguais, então o caminho
     * é a metade do texto, mesmo que tenha espaços. Em renomeações o valor é substituído pelas
     * linhas {@code rename from}/{@code rename to}.
     */
    static String pathFromHeader(String header) {
        if (header.startsWith("\"")) {
            int end = closingQuote(header);
            return stripSidePrefix(unquote(header.substring(0, end + 1)));
        }
        int half = (header.length() - 1) / 2;
        if (header.length() % 2 == 1 && header.charAt(half) == ' ') {
            return stripSidePrefix(header.substring(0, half));
        }
        int separator = header.indexOf(" b/");
        return stripSidePrefix(separator < 0 ? header : header.substring(0, separator));
    }

    private static String stripSidePrefix(String path) {
        return path.startsWith("a/") || path.startsWith("b/") ? path.substring(2) : path;
    }

    private static int closingQuote(String text) {
        for (int i = 1; i < text.length(); i++) {
            if (text.charAt(i) == '\\') {
                i++;
            } else if (text.charAt(i) == '"') {
                return i;
            }
        }
        throw new IllegalStateException("Caminho entre aspas sem fechamento: " + text);
    }

    /**
     * Desfaz as aspas que o git coloca em caminhos com caracteres especiais
     * ({@code "a\tb"}, {@code "caf\303\251.ts"}). Caminhos sem aspas voltam como estão.
     */
    static String unquote(String text) {
        if (text.length() < 2 || !text.startsWith("\"") || !text.endsWith("\"")) {
            return text;
        }
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        StringBuilder plain = new StringBuilder();
        for (int i = 1; i < text.length() - 1; i++) {
            char c = text.charAt(i);
            if (c != '\\') {
                plain.append(c);
                continue;
            }
            byte[] encoded = plain.toString().getBytes(StandardCharsets.UTF_8);
            bytes.write(encoded, 0, encoded.length);
            plain.setLength(0);
            char next = text.charAt(++i);
            if (next >= '0' && next <= '7') {
                int value = next - '0';
                for (int k = 0; k < 2 && i + 1 < text.length() - 1
                        && text.charAt(i + 1) >= '0' && text.charAt(i + 1) <= '7'; k++) {
                    value = value * 8 + (text.charAt(++i) - '0');
                }
                bytes.write(value);
            } else {
                bytes.write(switch (next) {
                    case 'n' -> '\n';
                    case 't' -> '\t';
                    case 'r' -> '\r';
                    case 'a' -> 7;
                    case 'b' -> '\b';
                    case 'f' -> '\f';
                    case 'v' -> 11;
                    default -> next; // \" e \\
                });
            }
        }
        byte[] encoded = plain.toString().getBytes(StandardCharsets.UTF_8);
        bytes.write(encoded, 0, encoded.length);
        return bytes.toString(StandardCharsets.UTF_8);
    }
}