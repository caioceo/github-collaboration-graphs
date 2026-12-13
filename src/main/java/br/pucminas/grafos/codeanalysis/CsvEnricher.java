package br.pucminas.grafos.codeanalysis;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Acrescenta colunas a um CSV com cabeçalho, sem mexer nas existentes.
 *
 * <p>Se a coluna já existir (por exemplo, numa segunda execução), os valores são substituídos em
 * vez de a coluna ser duplicada. O arquivo é escrito em um temporário e só então substitui o
 * original, para não ficar pela metade se algo falhar.
 */
public final class CsvEnricher {

    private CsvEnricher() {
    }

    /**
     * @param file    CSV a alterar
     * @param columns nomes das colunas novas
     * @param values  recebe a linha (coluna → valor) e devolve os valores das colunas novas, na ordem
     * @return quantidade de linhas de dados processadas
     */
    public static long enrich(Path file, List<String> columns, Function<Map<String, String>, List<String>> values)
            throws IOException {
        Path temporary = file.resolveSibling(file.getFileName() + ".tmp");
        long rows = 0;
        try (BufferedReader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8);
             BufferedWriter writer = Files.newBufferedWriter(temporary, StandardCharsets.UTF_8)) {
            String headerLine = reader.readLine();
            if (headerLine == null) {
                throw new IOException("Arquivo vazio: " + file);
            }
            List<String> header = new ArrayList<>(Csv.parse(headerLine));
            int originalSize = header.size();
            int[] positions = new int[columns.size()];
            for (int i = 0; i < columns.size(); i++) {
                int existing = header.indexOf(columns.get(i));
                if (existing < 0) {
                    header.add(columns.get(i));
                    existing = header.size() - 1;
                }
                positions[i] = existing;
            }
            writer.write(Csv.line(header.toArray()));
            writer.newLine();

            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isEmpty()) {
                    continue;
                }
                List<String> fields = new ArrayList<>(Csv.parse(line));
                while (fields.size() < header.size()) {
                    fields.add("");
                }
                Map<String, String> row = new HashMap<>();
                for (int i = 0; i < originalSize; i++) {
                    row.put(header.get(i), fields.get(i));
                }
                List<String> newValues = values.apply(row);
                if (newValues.size() != columns.size()) {
                    throw new IllegalStateException("Esperava " + columns.size() + " valores, veio " + newValues.size());
                }
                for (int i = 0; i < positions.length; i++) {
                    String value = newValues.get(i);
                    fields.set(positions[i], value == null ? "" : value);
                }
                writer.write(Csv.line(fields.toArray()));
                writer.newLine();
                rows++;
            }
        }
        Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        return rows;
    }
}
