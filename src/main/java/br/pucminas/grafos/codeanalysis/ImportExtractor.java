package br.pucminas.grafos.codeanalysis;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Extrai os imports de um arquivo TypeScript ({@code .ts}/{@code .tsx}) a partir do seu texto.
 *
 * <p>Formas reconhecidas:
 *
 * <ul>
 *   <li>{@code import x from 'a'}, {@code import { x } from 'a'}, {@code import * as x from 'a'};
 *   <li>{@code import 'a'} (import só pelo efeito colateral);
 *   <li>{@code export { x } from 'a'}, {@code export * from 'a'}, {@code export * as x from 'a'};
 *   <li>{@code import('a')} (import dinâmico) e {@code require('a')};
 *   <li>{@code import x = require('a')}.
 * </ul>
 *
 * <p>Cada import é marcado como <b>só de tipo</b> quando não existe em tempo de execução:
 *
 * <ul>
 *   <li>{@code import type ...} e {@code export type ... from};
 *   <li>{@code import { type A, type B } from 'a'}, quando todos os nomes são tipos e não há
 *       import padrão nem {@code * as}. Basta um nome sem {@code type} para contar como execução;
 *   <li>{@code typeof import('a')}, que só aparece em posição de tipo.
 * </ul>
 *
 * <p>O texto é primeiro dividido em tokens, para que comentários, strings, template literals e
 * expressões regulares não sejam confundidos com código. Só imports cujo caminho é uma string
 * literal são extraídos: {@code import(variavel)} é ignorado.
 *
 * <p>Limitações conhecidas: não há análise semântica, então um import sem a palavra {@code type}
 * que só é usado como tipo conta como execução. Texto solto dentro de JSX (por exemplo
 * {@code <p>Don't</p>}) é tratado de forma aproximada: o estrago de uma aspa solta fica limitado à
 * própria linha, porque strings com aspas simples ou duplas não atravessam linhas.
 *
 * <p>A classe não guarda estado e não pode ser instanciada.
 */
public final class ImportExtractor {

    /**
     * Um import encontrado no arquivo.
     *
     * @param specifier texto entre aspas do import, exatamente como escrito (por exemplo
     *                  {@code ./util} ou {@code @opencode-ai/sdk})
     * @param typeOnly  {@code true} se o import só existe em tempo de compilação
     */
    public record ImportReference(String specifier, boolean typeOnly) {
        public ImportReference {
            Objects.requireNonNull(specifier, "specifier");
        }
    }

    /** Limite de tokens percorridos em uma declaração, para não varrer o arquivo todo se ela estiver malformada. */
    private static final int MAX_STATEMENT_TOKENS = 2000;

    private ImportExtractor() {
    }

    /**
     * Devolve todos os imports do arquivo, na ordem em que aparecem, inclusive repetidos.
     *
     * @param source conteúdo do arquivo
     * @return lista de imports, vazia se não houver nenhum
     * @throws IllegalArgumentException se {@code source} for nulo
     */
    public static List<ImportReference> extract(String source) {
        if (source == null) {
            throw new IllegalArgumentException("O conteúdo do arquivo não pode ser nulo.");
        }
        List<Token> tokens = new Lexer(source).tokenize();
        List<ImportReference> result = new ArrayList<>();
        int i = 0;
        while (i < tokens.size()) {
            Token token = tokens.get(i);
            int next = i + 1;
            if (token.kind() == Kind.IDENT && !isMemberAccess(tokens, i)) {
                switch (token.text()) {
                    case "import" -> next = parseImport(tokens, i, result);
                    case "export" -> next = parseExport(tokens, i, result);
                    case "require" -> next = parseRequire(tokens, i, result);
                    default -> {
                    }
                }
            }
            i = Math.max(next, i + 1);
        }
        return result;
    }

    /**
     * Devolve um import por caminho, na ordem da primeira aparição.
     *
     * <p>Se o mesmo caminho for importado várias vezes, ele só é marcado como só de tipo se
     * <b>todas</b> as ocorrências forem só de tipo.
     *
     * @param source conteúdo do arquivo
     * @return lista sem caminhos repetidos
     * @throws IllegalArgumentException se {@code source} for nulo
     */
    public static List<ImportReference> extractDistinct(String source) {
        Map<String, Boolean> typeOnlyBySpecifier = new LinkedHashMap<>();
        for (ImportReference reference : extract(source)) {
            typeOnlyBySpecifier.merge(reference.specifier(), reference.typeOnly(), Boolean::logicalAnd);
        }
        List<ImportReference> result = new ArrayList<>(typeOnlyBySpecifier.size());
        typeOnlyBySpecifier.forEach((specifier, typeOnly) -> result.add(new ImportReference(specifier, typeOnly)));
        return result;
    }

    // ------------------------------------------------------------------ análise dos tokens

    /** {@code obj.import} ou {@code obj?.require} são propriedades, não imports. */
    private static boolean isMemberAccess(List<Token> tokens, int i) {
        Token previous = at(tokens, i - 1);
        return previous != null && (previous.isPunct(".") || previous.isPunct("?."));
    }

    private static int parseImport(List<Token> tokens, int i, List<ImportReference> out) {
        Token next = at(tokens, i + 1);
        if (next == null) {
            return i + 1;
        }
        if (next.isPunct("(")) {
            Token previous = at(tokens, i - 1);
            boolean typeOnly = previous != null && previous.isIdent("typeof");
            return parseCallArgument(tokens, i, typeOnly, out);
        }
        if (next.isPunct(".")) {
            return i + 1; // import.meta
        }
        if (next.isString()) {
            out.add(new ImportReference(next.text(), false));
            return i + 2;
        }

        int j = i + 1;
        boolean typeKeyword = false;
        if (next.isIdent("type") && startsImportClause(at(tokens, i + 2))) {
            typeKeyword = true;
            j = i + 2;
        }

        // import [type] X = require('a')
        Token name = at(tokens, j);
        Token equals = at(tokens, j + 1);
        if (name != null && name.kind() == Kind.IDENT && equals != null && equals.isPunct("=")) {
            Token require = at(tokens, j + 2);
            if (require != null && require.isIdent("require")) {
                return parseCallArgument(tokens, j + 2, typeKeyword, out);
            }
            return j + 2;
        }
        return parseImportClause(tokens, j, typeKeyword, out);
    }

    /** Depois de {@code import type}, o próximo token indica se {@code type} é a palavra-chave ou um nome. */
    private static boolean startsImportClause(Token token) {
        if (token == null) {
            return false;
        }
        if (token.isPunct("{") || token.isPunct("*")) {
            return true;
        }
        return token.kind() == Kind.IDENT && !token.text().equals("from");
    }

    /** Percorre {@code x, { a, type B } from 'mod'} até achar o {@code from} seguido de string. */
    private static int parseImportClause(List<Token> tokens, int start, boolean typeKeyword,
                                         List<ImportReference> out) {
        boolean hasValueBinding = false;
        int namedCount = 0;
        boolean allNamedAreTypes = true;
        int limit = Math.min(tokens.size(), start + MAX_STATEMENT_TOKENS);
        int k = start;
        while (k < limit) {
            Token token = tokens.get(k);
            Token following = at(tokens, k + 1);
            if (token.isIdent("from") && following != null && following.isString()) {
                boolean typeOnly = typeKeyword || (!hasValueBinding && namedCount > 0 && allNamedAreTypes);
                out.add(new ImportReference(following.text(), typeOnly));
                return k + 2;
            }
            if (token.isPunct("{")) {
                int close = findClosingBrace(tokens, k);
                if (close < 0) {
                    return k + 1;
                }
                NamedSpecifiers named = analyzeNamedSpecifiers(tokens, k + 1, close);
                namedCount += named.count();
                allNamedAreTypes &= named.allTypes();
                k = close + 1;
                continue;
            }
            if (token.isPunct("*") || token.kind() == Kind.IDENT) {
                hasValueBinding = true; // import padrão ou "* as nome"
            } else if (!token.isPunct(",")) {
                return k; // não é uma declaração de import válida
            }
            k++;
        }
        return k;
    }

    private static int parseExport(List<Token> tokens, int i, List<ImportReference> out) {
        int j = i + 1;
        boolean typeKeyword = false;
        Token token = at(tokens, j);
        Token following = at(tokens, j + 1);
        if (token != null && token.isIdent("type") && following != null
                && (following.isPunct("{") || following.isPunct("*"))) {
            typeKeyword = true;
            j++;
            token = following;
        }
        if (token == null) {
            return i + 1;
        }

        if (token.isPunct("*")) {
            int k = j + 1;
            Token as = at(tokens, k);
            if (as != null && as.isIdent("as")) {
                k += 2; // * as nome
            }
            Token from = at(tokens, k);
            Token specifier = at(tokens, k + 1);
            if (from != null && from.isIdent("from") && specifier != null && specifier.isString()) {
                out.add(new ImportReference(specifier.text(), typeKeyword));
                return k + 2;
            }
            return j + 1;
        }

        if (token.isPunct("{")) {
            int close = findClosingBrace(tokens, j);
            if (close < 0) {
                return j + 1;
            }
            Token from = at(tokens, close + 1);
            Token specifier = at(tokens, close + 2);
            if (from != null && from.isIdent("from") && specifier != null && specifier.isString()) {
                NamedSpecifiers named = analyzeNamedSpecifiers(tokens, j + 1, close);
                boolean typeOnly = typeKeyword || (named.count() > 0 && named.allTypes());
                out.add(new ImportReference(specifier.text(), typeOnly));
                return close + 3;
            }
            return close + 1; // export { a, b } local, sem from
        }
        return i + 1;
    }

    private static int parseRequire(List<Token> tokens, int i, List<ImportReference> out) {
        Token next = at(tokens, i + 1);
        if (next == null || !next.isPunct("(")) {
            return i + 1;
        }
        return parseCallArgument(tokens, i, false, out);
    }

    /** Lê {@code nome('caminho')} ou {@code nome('caminho', opções)}, com {@code nome} na posição {@code i}. */
    private static int parseCallArgument(List<Token> tokens, int i, boolean typeOnly, List<ImportReference> out) {
        Token open = at(tokens, i + 1);
        Token argument = at(tokens, i + 2);
        Token after = at(tokens, i + 3);
        if (open != null && open.isPunct("(") && argument != null && argument.isString()
                && after != null && (after.isPunct(")") || after.isPunct(","))) {
            out.add(new ImportReference(argument.text(), typeOnly));
            return i + 3;
        }
        return i + 1;
    }

    private record NamedSpecifiers(int count, boolean allTypes) {
    }

    /** Analisa os nomes entre {@code {}} (posições {@code from} até {@code to}, exclusive). */
    private static NamedSpecifiers analyzeNamedSpecifiers(List<Token> tokens, int from, int to) {
        int count = 0;
        boolean allTypes = true;
        List<Token> current = new ArrayList<>();
        for (int k = from; k <= to; k++) {
            boolean endOfSpecifier = k == to || tokens.get(k).isPunct(",");
            if (!endOfSpecifier) {
                current.add(tokens.get(k));
                continue;
            }
            if (!current.isEmpty()) {
                count++;
                allTypes &= isTypeSpecifier(current);
                current.clear();
            }
        }
        return new NamedSpecifiers(count, allTypes);
    }

    /**
     * {@code type A} e {@code type A as B} são tipos. {@code type} sozinho, ou {@code type as B},
     * importam algo chamado "type".
     */
    private static boolean isTypeSpecifier(List<Token> specifier) {
        if (specifier.size() < 2 || !specifier.get(0).isIdent("type")) {
            return false;
        }
        return !(specifier.size() == 3 && specifier.get(1).isIdent("as"));
    }

    private static int findClosingBrace(List<Token> tokens, int open) {
        int depth = 0;
        int limit = Math.min(tokens.size(), open + MAX_STATEMENT_TOKENS);
        for (int k = open; k < limit; k++) {
            Token token = tokens.get(k);
            if (token.isPunct("{")) {
                depth++;
            } else if (token.isPunct("}")) {
                depth--;
                if (depth == 0) {
                    return k;
                }
            }
        }
        return -1;
    }

    private static Token at(List<Token> tokens, int index) {
        return index >= 0 && index < tokens.size() ? tokens.get(index) : null;
    }

    // ------------------------------------------------------------------ divisão em tokens

    private enum Kind {
        IDENT, NUMBER, STRING, TEMPLATE, REGEX, PUNCT
    }

    /** Para {@link Kind#STRING}, {@code text} é o conteúdo sem as aspas. */
    private record Token(Kind kind, String text) {

        boolean isIdent(String value) {
            return kind == Kind.IDENT && text.equals(value);
        }

        boolean isPunct(String value) {
            return kind == Kind.PUNCT && text.equals(value);
        }

        boolean isString() {
            return kind == Kind.STRING;
        }
    }

    /**
     * Divide o texto em identificadores, números, strings e pontuação, descartando comentários,
     * expressões regulares e o conteúdo de template literals com {@code ${}}.
     */
    private static final class Lexer {

        /** Palavras depois das quais uma {@code /} começa uma expressão regular, e não uma divisão. */
        private static final Set<String> KEYWORDS_BEFORE_REGEX = Set.of(
                "return", "typeof", "case", "do", "else", "in", "of", "new", "delete",
                "void", "throw", "instanceof", "yield", "await");

        private final String source;
        private final List<Token> tokens = new ArrayList<>();
        /** Uma entrada por substituição "${" aberta: quantas chaves comuns estão abertas dentro dela. */
        private final Deque<Integer> templateDepths = new ArrayDeque<>();
        private int pos;

        Lexer(String source) {
            this.source = source;
        }

        List<Token> tokenize() {
            if (source.startsWith("#!")) {
                skipLine();
            }
            while (pos < source.length()) {
                char c = source.charAt(pos);
                if (Character.isWhitespace(c)) {
                    pos++;
                } else if (c == '/' && peek(1) == '/') {
                    skipLine();
                } else if (c == '/' && peek(1) == '*') {
                    skipBlockComment();
                } else if (c == '\'' || c == '"') {
                    readQuotedString(c);
                } else if (c == '`') {
                    pos++;
                    readTemplate(false);
                } else if (c == '/' && regexAllowed()) {
                    skipRegex();
                } else if (Character.isJavaIdentifierStart(c)) {
                    readIdentifier();
                } else if (Character.isDigit(c)) {
                    readNumber();
                } else {
                    readPunctuation(c);
                }
            }
            return tokens;
        }

        private char peek(int offset) {
            int index = pos + offset;
            return index < source.length() ? source.charAt(index) : '\0';
        }

        private void skipLine() {
            while (pos < source.length() && source.charAt(pos) != '\n') {
                pos++;
            }
        }

        private void skipBlockComment() {
            int end = source.indexOf("*/", pos + 2);
            pos = end < 0 ? source.length() : end + 2;
        }

        /** Strings com aspas simples ou duplas não atravessam linhas: se a linha acabar, a string é descartada. */
        private void readQuotedString(char quote) {
            pos++;
            StringBuilder value = new StringBuilder();
            while (pos < source.length()) {
                char c = source.charAt(pos);
                if (c == '\\') {
                    char escaped = peek(1);
                    if (escaped != '\n' && escaped != '\r' && escaped != '\0') {
                        value.append(escaped);
                    }
                    pos += 2;
                } else if (c == quote) {
                    pos++;
                    tokens.add(new Token(Kind.STRING, value.toString()));
                    return;
                } else if (c == '\n' || c == '\r') {
                    return;
                } else {
                    value.append(c);
                    pos++;
                }
            }
        }

        /**
         * Lê um template literal. Sem substituições "${...}", ele vira uma string comum (aceito em
         * {@code import(`./a`)}). Com substituições, o código de dentro é lido normalmente e o
         * template continua depois da chave que fecha a substituição ({@code resumed = true}).
         */
        private void readTemplate(boolean resumed) {
            StringBuilder value = new StringBuilder();
            while (pos < source.length()) {
                char c = source.charAt(pos);
                if (c == '\\') {
                    value.append(peek(1));
                    pos += 2;
                } else if (c == '`') {
                    pos++;
                    tokens.add(resumed
                            ? new Token(Kind.TEMPLATE, "")
                            : new Token(Kind.STRING, value.toString()));
                    return;
                } else if (c == '$' && peek(1) == '{') {
                    pos += 2;
                    templateDepths.push(0);
                    tokens.add(new Token(Kind.PUNCT, "${"));
                    return;
                } else {
                    value.append(c);
                    pos++;
                }
            }
        }

        /** Decide, pelo token anterior, se uma {@code /} abre uma expressão regular. */
        private boolean regexAllowed() {
            if (tokens.isEmpty()) {
                return true;
            }
            Token previous = tokens.get(tokens.size() - 1);
            return switch (previous.kind()) {
                case NUMBER, STRING, TEMPLATE, REGEX -> false;
                case IDENT -> KEYWORDS_BEFORE_REGEX.contains(previous.text());
                case PUNCT -> !(previous.text().equals(")") || previous.text().equals("]")
                        || previous.text().equals("}")
                        || previous.text().equals("<")); // "</" fecha uma tag JSX
            };
        }

        /** Expressões regulares não atravessam linhas: se a linha acabar, o trecho é descartado. */
        private void skipRegex() {
            pos++;
            boolean insideClass = false;
            while (pos < source.length()) {
                char c = source.charAt(pos);
                if (c == '\\') {
                    pos += 2;
                    continue;
                }
                if (c == '\n' || c == '\r') {
                    return;
                }
                if (c == '[') {
                    insideClass = true;
                } else if (c == ']') {
                    insideClass = false;
                } else if (c == '/' && !insideClass) {
                    pos++;
                    while (pos < source.length() && Character.isLetter(source.charAt(pos))) {
                        pos++; // flags, como g, i, m
                    }
                    tokens.add(new Token(Kind.REGEX, ""));
                    return;
                }
                pos++;
            }
        }

        private void readIdentifier() {
            int start = pos;
            while (pos < source.length() && Character.isJavaIdentifierPart(source.charAt(pos))) {
                pos++;
            }
            tokens.add(new Token(Kind.IDENT, source.substring(start, pos)));
        }

        private void readNumber() {
            int start = pos;
            while (pos < source.length()) {
                char c = source.charAt(pos);
                if (!Character.isLetterOrDigit(c) && c != '.' && c != '_') {
                    break;
                }
                pos++;
            }
            tokens.add(new Token(Kind.NUMBER, source.substring(start, pos)));
        }

        private void readPunctuation(char c) {
            if (c == '?' && peek(1) == '.' && !Character.isDigit(peek(2))) {
                addPunct("?.", 2);
            } else if (c == '.' && peek(1) == '.' && peek(2) == '.') {
                addPunct("...", 3);
            } else if (c == '{') {
                if (!templateDepths.isEmpty()) {
                    templateDepths.push(templateDepths.pop() + 1);
                }
                addPunct("{", 1);
            } else if (c == '}') {
                if (!templateDepths.isEmpty() && templateDepths.peek() == 0) {
                    templateDepths.pop(); // fim do ${...}: volta para dentro do template
                    pos++;
                    readTemplate(true);
                    return;
                }
                if (!templateDepths.isEmpty()) {
                    templateDepths.push(templateDepths.pop() - 1);
                }
                addPunct("}", 1);
            } else {
                addPunct(String.valueOf(c), 1);
            }
        }

        private void addPunct(String text, int length) {
            tokens.add(new Token(Kind.PUNCT, text));
            pos += length;
        }
    }
}
