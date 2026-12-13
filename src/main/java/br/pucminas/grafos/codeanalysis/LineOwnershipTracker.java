package br.pucminas.grafos.codeanalysis;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Mantém, para cada arquivo, quem é o dono de cada linha, aplicando as alterações dos commits em
 * ordem cronológica. É um {@code git blame} calculado de forma incremental: a qualquer momento do
 * histórico dá para saber quantas linhas de cada arquivo pertencem a cada autor.
 *
 * <p>As alterações chegam como trechos ({@link Hunk}) no formato do {@code git diff -U0}: o trecho
 * {@code @@ -10,2 +10,3 @@} remove as linhas 10 e 11 da versão anterior e coloca 3 linhas novas no
 * lugar delas.
 *
 * <p>Regra de posse:
 *
 * <ul>
 *   <li>Com {@code transferOwnership = true} (caso normal), toda linha adicionada passa a ser do
 *       autor do commit, e as linhas removidas somem.
 *   <li>Com {@code transferOwnership = false} (commits de formatação automática), as linhas novas
 *       herdam o dono das linhas que substituíram, distribuídas proporcionalmente. Uma linha inserida
 *       sem substituir nada herda o dono da linha de cima (ou da de baixo, se estiver no topo).
 * </ul>
 *
 * <p>O rastreador não decide quais arquivos contam para a autoria: isso é papel de
 * {@link PathFilter}. Ele deve receber todos os arquivos cujas linhas se quer acompanhar, e o filtro
 * é aplicado na hora de ler o resultado.
 *
 * <p>Commits de merge usam {@link #applyMerge}, e {@link #copy()} permite manter um estado
 * separado para cada branch (veja {@link OwnershipReplayer}).
 *
 * <p>Um dono {@code null} significa "sem dono conhecido" e é ignorado nas contagens.
 */
public final class LineOwnershipTracker {

    /**
     * Um trecho de alteração do {@code git diff -U0}.
     *
     * @param oldStart linha inicial na versão anterior (quando {@code oldCount == 0}, é a linha
     *                 depois da qual as novas linhas entram; 0 significa o topo do arquivo)
     * @param oldCount quantidade de linhas removidas
     * @param newStart linha inicial na versão nova (mesma convenção de {@code oldStart})
     * @param newCount quantidade de linhas adicionadas
     */
    public record Hunk(int oldStart, int oldCount, int newStart, int newCount) {

        private static final Pattern HEADER =
                Pattern.compile("^@@ -(\\d+)(?:,(\\d+))? \\+(\\d+)(?:,(\\d+))? @@");

        public Hunk {
            if (oldStart < 0 || oldCount < 0 || newStart < 0 || newCount < 0) {
                throw new IllegalArgumentException("Os valores de um trecho não podem ser negativos.");
            }
        }

        /**
         * Lê o cabeçalho de um trecho, como {@code @@ -12,3 +12,0 @@}. Quando a quantidade é omitida
         * ({@code @@ -5 +5 @@}), ela vale 1, como no git.
         *
         * @param header linha que começa com {@code @@}
         * @return o trecho correspondente
         * @throws IllegalArgumentException se a linha não for um cabeçalho válido
         */
        public static Hunk parse(String header) {
            if (header == null) {
                throw new IllegalArgumentException("O cabeçalho do trecho não pode ser nulo.");
            }
            Matcher matcher = HEADER.matcher(header);
            if (!matcher.find()) {
                throw new IllegalArgumentException("Cabeçalho de trecho inválido: " + header);
            }
            return new Hunk(
                    Integer.parseInt(matcher.group(1)),
                    matcher.group(2) == null ? 1 : Integer.parseInt(matcher.group(2)),
                    Integer.parseInt(matcher.group(3)),
                    matcher.group(4) == null ? 1 : Integer.parseInt(matcher.group(4)));
        }
    }

    /** Para cada caminho atual, o dono de cada linha (índice 0 = linha 1). */
    private final Map<String, List<String>> owners = new HashMap<>();

    /**
     * Aplica as alterações de um commit em um arquivo. Se o arquivo ainda não existir, ele é criado
     * vazio antes (o primeiro trecho de um arquivo novo é {@code @@ -0,0 +1,n @@}).
     *
     * <p>Os trechos devem vir na ordem em que o git os mostra (de cima para baixo), com as
     * posições da versão anterior. Se algo não bater, nada é alterado e uma exceção é lançada.
     *
     * @param path              caminho atual do arquivo
     * @param hunks             trechos do commit para esse arquivo
     * @param author            autor do commit; pode ser nulo só se {@code transferOwnership} for falso
     * @param transferOwnership se as linhas novas passam a ser do autor
     * @throws IllegalArgumentException se algum parâmetro for inválido
     * @throws IllegalStateException    se os trechos não forem compatíveis com o estado do arquivo
     */
    public void apply(String path, List<Hunk> hunks, String author, boolean transferOwnership) {
        requirePath(path);
        requireHunks(hunks);
        if (transferOwnership && author == null) {
            throw new IllegalArgumentException("O autor é obrigatório quando a posse é transferida.");
        }
        applyHunks(path, hunks, (removed, k, newCount, lines, index, newIndex) -> transferOwnership
                ? author
                : inheritedOwner(removed, k, newCount, lines, index));
    }

    /**
     * Aplica as alterações de um commit de merge em um arquivo.
     *
     * <p>O estado atual do arquivo deve ser o do primeiro pai, e {@code hunksFromFirstParent} leva
     * do primeiro pai ao merge. Cada linha que o merge adiciona em relação ao primeiro pai recebe o
     * dono que ela tinha no segundo pai, se veio de lá sem alteração. Se ela é nova em relação aos
     * dois pais (resolução de conflito), fica com {@code mergeAuthor}.
     *
     * @param path                 caminho do arquivo no merge
     * @param hunksFromFirstParent trechos do primeiro pai para o merge
     * @param secondParentOwners   donos das linhas do arquivo no segundo pai (vazio se não existia lá)
     * @param hunksFromSecondParent trechos do segundo pai para o merge (vazio se o arquivo é igual)
     * @param mergeAuthor          dono das linhas novas em relação aos dois pais; pode ser nulo
     * @throws IllegalArgumentException se algum parâmetro for nulo
     * @throws IllegalStateException    se os trechos não forem compatíveis com os estados
     */
    public void applyMerge(String path, List<Hunk> hunksFromFirstParent, List<String> secondParentOwners,
                           List<Hunk> hunksFromSecondParent, String mergeAuthor) {
        requirePath(path);
        requireHunks(hunksFromFirstParent);
        requireHunks(hunksFromSecondParent);
        if (secondParentOwners == null) {
            throw new IllegalArgumentException("Os donos do segundo pai não podem ser nulos.");
        }
        List<String> second = new ArrayList<>(secondParentOwners);
        applyHunks(path, hunksFromFirstParent, (removed, k, newCount, lines, index, newIndex) -> {
            int secondIndex = indexInOldVersion(hunksFromSecondParent, newIndex);
            if (secondIndex < 0) {
                return mergeAuthor;
            }
            if (secondIndex >= second.size()) {
                throw new IllegalStateException("Linha " + (newIndex + 1) + " de " + path
                        + " aponta para fora do arquivo no segundo pai.");
            }
            return second.get(secondIndex);
        });
    }

    /**
     * Substitui os donos de todas as linhas do arquivo (criando-o, se não existir). Usado em merges
     * quando o arquivo é idêntico ao de um dos pais e herda os donos dele inteiros.
     *
     * @throws IllegalArgumentException se {@code lineOwners} for nulo
     */
    public void setOwners(String path, List<String> lineOwners) {
        requirePath(path);
        if (lineOwners == null) {
            throw new IllegalArgumentException("A lista de donos não pode ser nula.");
        }
        owners.put(path, new ArrayList<>(lineOwners));
    }

    /** Cópia independente de todo o estado, usada quando a história se divide em duas branches. */
    public LineOwnershipTracker copy() {
        LineOwnershipTracker copy = new LineOwnershipTracker();
        owners.forEach((path, lines) -> copy.owners.put(path, new ArrayList<>(lines)));
        return copy;
    }

    /** Decide o dono de uma linha nova. */
    @FunctionalInterface
    private interface NewLineOwner {
        /**
         * @param removed  linhas que o trecho removeu
         * @param k        posição da linha nova dentro do trecho (0 = primeira)
         * @param newCount quantidade de linhas novas do trecho
         * @param lines    estado do arquivo, já sem as removidas e ainda sem as novas
         * @param index    onde as novas serão inseridas em {@code lines}
         * @param newIndex posição da linha nova na versão nova do arquivo (0 = linha 1)
         */
        String ownerOf(List<String> removed, int k, int newCount, List<String> lines, int index, int newIndex);
    }

    private void applyHunks(String path, List<Hunk> hunks, NewLineOwner newLineOwner) {
        List<String> current = owners.get(path);
        if (current == null && !hunks.isEmpty() && hunks.get(0).oldCount() > 0) {
            throw new IllegalStateException("Arquivo desconhecido: " + path);
        }
        List<String> lines = current == null ? new ArrayList<>() : new ArrayList<>(current);
        int delta = 0;
        int previousEnd = 0;
        for (Hunk hunk : hunks) {
            int index = (hunk.oldCount() == 0 ? hunk.oldStart() : hunk.oldStart() - 1) + delta;
            int expectedNewIndex = hunk.newCount() == 0 ? hunk.newStart() : hunk.newStart() - 1;
            if (index < previousEnd || index + hunk.oldCount() > lines.size()) {
                throw new IllegalStateException("Trecho " + hunk + " fora do arquivo " + path
                        + " (" + lines.size() + " linhas).");
            }
            if (index != expectedNewIndex) {
                throw new IllegalStateException("Trecho " + hunk + " inconsistente em " + path + ".");
            }

            List<String> removedRange = lines.subList(index, index + hunk.oldCount());
            List<String> removed = new ArrayList<>(removedRange);
            removedRange.clear();

            List<String> added = new ArrayList<>(hunk.newCount());
            for (int k = 0; k < hunk.newCount(); k++) {
                added.add(newLineOwner.ownerOf(removed, k, hunk.newCount(), lines, index, index + k));
            }
            lines.addAll(index, added);

            delta += hunk.newCount() - hunk.oldCount();
            previousEnd = index + hunk.newCount();
        }
        owners.put(path, lines);
    }

    /**
     * Dada uma linha da versão nova (índice a partir de 0), devolve o índice correspondente na versão
     * anterior, ou -1 se a linha foi adicionada por algum dos trechos.
     */
    private static int indexInOldVersion(List<Hunk> hunks, int newIndex) {
        int delta = 0;
        for (Hunk hunk : hunks) {
            int newBegin = hunk.newCount() == 0 ? hunk.newStart() : hunk.newStart() - 1;
            if (newIndex < newBegin) {
                break;
            }
            if (newIndex < newBegin + hunk.newCount()) {
                return -1;
            }
            delta += hunk.newCount() - hunk.oldCount();
        }
        return newIndex - delta;
    }

    private static void requireHunks(List<Hunk> hunks) {
        if (hunks == null) {
            throw new IllegalArgumentException("A lista de trechos não pode ser nula.");
        }
    }

    /** Dono herdado pela k-ésima linha nova de um trecho, quando a posse não é transferida. */
    private static String inheritedOwner(List<String> removed, int k, int newCount,
                                         List<String> lines, int index) {
        if (!removed.isEmpty()) {
            return removed.get((int) ((long) k * removed.size() / newCount));
        }
        if (index > 0) {
            return lines.get(index - 1);
        }
        return index < lines.size() ? lines.get(index) : null;
    }

    /**
     * Muda o caminho de um arquivo, mantendo os donos das linhas. Se já existir um arquivo no
     * destino, ele é substituído, como acontece no git.
     *
     * @throws IllegalStateException se a origem não existir
     */
    public void rename(String from, String to) {
        requirePath(from);
        requirePath(to);
        if (from.equals(to)) {
            return;
        }
        List<String> lines = owners.remove(from);
        if (lines == null) {
            throw new IllegalStateException("Arquivo desconhecido: " + from);
        }
        owners.put(to, lines);
    }

    /** Remove o arquivo. Não faz nada se ele não existir. */
    public void delete(String path) {
        requirePath(path);
        owners.remove(path);
    }

    /** Indica se o arquivo está sendo acompanhado. */
    public boolean contains(String path) {
        requirePath(path);
        return owners.containsKey(path);
    }

    /** Caminhos acompanhados no momento. */
    public Set<String> paths() {
        return Collections.unmodifiableSet(owners.keySet());
    }

    /** Quantidade de linhas do arquivo, ou 0 se ele não existir. */
    public int lineCount(String path) {
        requirePath(path);
        List<String> lines = owners.get(path);
        return lines == null ? 0 : lines.size();
    }

    /** Cópia do dono de cada linha (índice 0 = linha 1); vazia se o arquivo não existir. */
    public List<String> owners(String path) {
        requirePath(path);
        List<String> lines = owners.get(path);
        return lines == null ? List.of() : Collections.unmodifiableList(new ArrayList<>(lines));
    }

    /**
     * Quantas linhas do arquivo pertencem a cada autor, do maior para o menor (empate por nome).
     * Linhas sem dono não entram.
     */
    public Map<String, Integer> lineCountByOwner(String path) {
        requirePath(path);
        Map<String, Integer> counts = new HashMap<>();
        for (String owner : owners.getOrDefault(path, List.of())) {
            if (owner != null) {
                counts.merge(owner, 1, Integer::sum);
            }
        }
        Map<String, Integer> sorted = new LinkedHashMap<>();
        counts.entrySet().stream()
                .sorted(Map.Entry.<String, Integer>comparingByValue(Comparator.reverseOrder())
                        .thenComparing(Map.Entry.comparingByKey()))
                .forEach(entry -> sorted.put(entry.getKey(), entry.getValue()));
        return sorted;
    }

    private static void requirePath(String path) {
        if (path == null || path.isBlank()) {
            throw new IllegalArgumentException("O caminho do arquivo não pode ser nulo ou vazio.");
        }
    }
}