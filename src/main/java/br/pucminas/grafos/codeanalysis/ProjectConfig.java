package br.pucminas.grafos.codeanalysis;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Configuração de um repositório JavaScript/TypeScript em um momento do histórico: os pacotes do
 * workspace ({@code package.json}) e os aliases de caminho ({@code tsconfig.json}).
 *
 * <p>É montada a partir do conteúdo dos arquivos de configuração, sem acessar o disco, para poder
 * ser reconstruída a cada commit que muda algum deles.
 *
 * <ul>
 *   <li><b>Pacotes do workspace:</b> as pastas listadas no campo {@code workspaces} do
 *       {@code package.json} da raiz (por exemplo {@code packages/*}). Só esses pacotes são
 *       "internos"; qualquer outro nome de pacote é externo (npm).
 *   <li><b>tsconfig:</b> para cada pasta, vale o {@code tsconfig.json} mais próximo subindo de pasta.
 *       {@code paths} e {@code baseUrl} são herdados pelo {@code extends} quando ele aponta para um
 *       arquivo do repositório.
 * </ul>
 *
 * <p>Arquivos que não puderem ser lidos são ignorados e aparecem em {@link #warnings()}.
 */
public final class ProjectConfig {

    /**
     * Um pacote do repositório.
     *
     * @param dir     pasta do pacote ({@code ""} na raiz)
     * @param name    campo {@code name}, ou {@code null}
     * @param exports campo {@code exports} como lido pelo {@link Jsonc}, ou {@code null}
     * @param imports campo {@code imports}, ou {@code null}
     * @param entries valores de {@code types}, {@code typings}, {@code module} e {@code main}, nessa ordem
     */
    public record PackageInfo(String dir, String name, Object exports, Object imports, List<String> entries) {
    }

    /**
     * Aliases de um {@code tsconfig.json}, já com a herança do {@code extends} aplicada.
     *
     * @param dir      pasta do {@code tsconfig.json}
     * @param paths    padrões do {@code paths}, na ordem do arquivo (vazio se não houver)
     * @param pathsDir pasta base dos destinos do {@code paths}
     * @param baseUrl  pasta do {@code baseUrl}, ou {@code null}
     */
    public record TsConfigInfo(String dir, Map<String, List<String>> paths, String pathsDir, String baseUrl) {
    }

    private final Map<String, PackageInfo> packagesByDir = new HashMap<>();
    private final Map<String, PackageInfo> workspacePackagesByName = new HashMap<>();
    private final Map<String, TsConfigInfo> tsConfigsByDir = new HashMap<>();
    private final List<String> warnings = new ArrayList<>();

    private ProjectConfig() {
    }

    /**
     * Monta a configuração a partir do conteúdo dos arquivos.
     *
     * @param files caminho relativo à raiz → conteúdo; os arquivos que interessam são
     *              {@code package.json} e {@code tsconfig*.json}, os demais são ignorados
     */
    public static ProjectConfig from(Map<String, String> files) {
        ProjectConfig config = new ProjectConfig();
        Map<String, Map<String, Object>> parsedTsConfigs = new HashMap<>();
        for (Map.Entry<String, String> file : files.entrySet()) {
            String path = file.getKey();
            String name = fileName(path);
            if (!name.equals("package.json") && !(name.startsWith("tsconfig") && name.endsWith(".json"))) {
                continue;
            }
            Object parsed;
            try {
                parsed = Jsonc.parse(file.getValue());
            } catch (IllegalArgumentException e) {
                config.warnings.add(path + ": " + e.getMessage());
                continue;
            }
            if (!(parsed instanceof Map<?, ?> map)) {
                config.warnings.add(path + ": não é um objeto JSON.");
                continue;
            }
            @SuppressWarnings("unchecked")
            Map<String, Object> object = (Map<String, Object>) map;
            if (name.equals("package.json")) {
                config.addPackage(parent(path), object);
            } else {
                parsedTsConfigs.put(path, object);
            }
        }
        config.collectWorkspacePackages();
        for (String path : parsedTsConfigs.keySet()) {
            if (fileName(path).equals("tsconfig.json")) {
                config.tsConfigsByDir.put(parent(path), config.effectiveTsConfig(path, parsedTsConfigs, new HashSet<>()));
            }
        }
        return config;
    }

    /** Indica se o caminho é de um arquivo que esta classe lê. */
    public static boolean isConfigFile(String path) {
        String name = fileName(path);
        return name.equals("package.json") || (name.startsWith("tsconfig") && name.endsWith(".json"));
    }

    /** Pacote do workspace com esse nome. */
    public Optional<PackageInfo> workspacePackage(String name) {
        return Optional.ofNullable(workspacePackagesByName.get(name));
    }

    /** Nomes dos pacotes do workspace. */
    public Set<String> workspacePackageNames() {
        return Collections.unmodifiableSet(workspacePackagesByName.keySet());
    }

    /** O {@code package.json} mais próximo de {@code dir} (inclusive) que tenha o campo {@code imports}. */
    public Optional<PackageInfo> nearestPackageWithImports(String dir) {
        String current = dir;
        while (current != null) {
            PackageInfo info = packagesByDir.get(current);
            if (info != null && info.imports() != null) {
                return Optional.of(info);
            }
            current = current.isEmpty() ? null : parent(current);
        }
        return Optional.empty();
    }

    /** O {@code tsconfig.json} mais próximo de {@code dir} (inclusive). */
    public Optional<TsConfigInfo> governingTsConfig(String dir) {
        String current = dir;
        while (current != null) {
            TsConfigInfo info = tsConfigsByDir.get(current);
            if (info != null) {
                return Optional.of(info);
            }
            current = current.isEmpty() ? null : parent(current);
        }
        return Optional.empty();
    }

    /** Problemas de leitura encontrados. */
    public List<String> warnings() {
        return Collections.unmodifiableList(warnings);
    }

    // ------------------------------------------------------------------ package.json

    private void addPackage(String dir, Map<String, Object> object) {
        List<String> entries = new ArrayList<>();
        for (String field : List.of("types", "typings", "module", "main")) {
            if (object.get(field) instanceof String value) {
                entries.add(value);
            }
        }
        String name = object.get("name") instanceof String value ? value : null;
        packagesByDir.put(dir, new PackageInfo(dir, name, object.get("exports"), object.get("imports"), entries));
        if (dir.isEmpty()) {
            workspacePatterns = readWorkspacePatterns(object.get("workspaces"));
        }
    }

    private List<String> workspacePatterns = List.of();

    private void collectWorkspacePackages() {
        List<String> patterns = workspacePatterns;
        for (PackageInfo info : packagesByDir.values()) {
            if (info.name() == null || info.dir().isEmpty()) {
                continue;
            }
            for (String pattern : patterns) {
                if (matchesGlob(pattern, info.dir())) {
                    PackageInfo previous = workspacePackagesByName.putIfAbsent(info.name(), info);
                    if (previous != null && !previous.dir().equals(info.dir())) {
                        warnings.add("Pacote " + info.name() + " repetido em " + previous.dir() + " e " + info.dir());
                    }
                    break;
                }
            }
        }
    }

    /** Lê {@code workspaces}, que pode ser uma lista ou um objeto com {@code packages}. */
    private static List<String> readWorkspacePatterns(Object workspaces) {
        Object value = workspaces;
        if (value instanceof Map<?, ?> map) {
            value = map.get("packages");
        }
        List<String> patterns = new ArrayList<>();
        if (value instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof String pattern && !pattern.startsWith("!")) {
                    patterns.add(normalizeDir(pattern));
                }
            }
        }
        return patterns;
    }

    /** Glob por pastas: {@code *} casa um nível, {@code **} casa qualquer quantidade de níveis. */
    static boolean matchesGlob(String pattern, String dir) {
        String[] patternParts = pattern.isEmpty() ? new String[0] : pattern.split("/");
        String[] dirParts = dir.isEmpty() ? new String[0] : dir.split("/");
        return matchParts(patternParts, 0, dirParts, 0);
    }

    private static boolean matchParts(String[] pattern, int p, String[] dir, int d) {
        if (p == pattern.length) {
            return d == dir.length;
        }
        if (pattern[p].equals("**")) {
            for (int skip = d; skip <= dir.length; skip++) {
                if (matchParts(pattern, p + 1, dir, skip)) {
                    return true;
                }
            }
            return false;
        }
        return d < dir.length && matchSegment(pattern[p], dir[d]) && matchParts(pattern, p + 1, dir, d + 1);
    }

    private static boolean matchSegment(String pattern, String segment) {
        String regex = ("\\Q" + pattern + "\\E").replace("*", "\\E[^/]*\\Q");
        return segment.matches(regex);
    }

    // ------------------------------------------------------------------ tsconfig

    private TsConfigInfo effectiveTsConfig(String path, Map<String, Map<String, Object>> parsed, Set<String> visiting) {
        String dir = parent(path);
        Map<String, Object> object = parsed.get(path);
        Map<String, List<String>> paths = null;
        String pathsDir = null;
        String baseUrl = null;
        if (object.get("compilerOptions") instanceof Map<?, ?> options) {
            if (options.get("baseUrl") instanceof String value) {
                baseUrl = join(dir, value);
            }
            if (options.get("paths") instanceof Map<?, ?> rawPaths) {
                paths = new LinkedHashMap<>();
                for (Map.Entry<?, ?> entry : rawPaths.entrySet()) {
                    List<String> targets = new ArrayList<>();
                    if (entry.getValue() instanceof List<?> list) {
                        for (Object target : list) {
                            if (target instanceof String text) {
                                targets.add(text);
                            }
                        }
                    }
                    paths.put(String.valueOf(entry.getKey()), targets);
                }
                pathsDir = baseUrl != null ? baseUrl : dir;
            }
        }
        if ((paths == null || baseUrl == null) && visiting.add(path)) {
            String parentConfig = extendsPath(dir, object.get("extends"));
            if (parentConfig != null && parsed.containsKey(parentConfig)) {
                TsConfigInfo inherited = effectiveTsConfig(parentConfig, parsed, visiting);
                if (baseUrl == null) {
                    baseUrl = inherited.baseUrl();
                }
                if (paths == null && !inherited.paths().isEmpty()) {
                    paths = inherited.paths();
                    pathsDir = inherited.pathsDir();
                }
            }
        }
        if (paths != null && pathsDir == null) {
            pathsDir = baseUrl != null ? baseUrl : dir;
        }
        return new TsConfigInfo(dir, paths == null ? Map.of() : Collections.unmodifiableMap(paths),
                pathsDir == null ? dir : pathsDir, baseUrl);
    }

    /** Caminho do arquivo do {@code extends}, só quando é relativo (arquivo do repositório). */
    private static String extendsPath(String dir, Object value) {
        if (!(value instanceof String text) || !(text.startsWith("./") || text.startsWith("../"))) {
            return null;
        }
        String path = join(dir, text);
        if (path == null) {
            return null;
        }
        return path.endsWith(".json") ? path : path + ".json";
    }

    // ------------------------------------------------------------------ caminhos

    static String fileName(String path) {
        return path.substring(path.lastIndexOf('/') + 1);
    }

    /** Pasta que contém o caminho ({@code ""} para a raiz). */
    static String parent(String path) {
        int slash = path.lastIndexOf('/');
        return slash < 0 ? "" : path.substring(0, slash);
    }

    /**
     * Junta uma pasta com um caminho relativo e normaliza {@code .} e {@code ..}.
     *
     * @return o caminho normalizado, ou {@code null} se ele sair da raiz do repositório
     */
    static String join(String dir, String relative) {
        List<String> parts = new ArrayList<>();
        if (!dir.isEmpty()) {
            parts.addAll(List.of(dir.split("/")));
        }
        for (String part : relative.split("/")) {
            if (part.isEmpty() || part.equals(".")) {
                continue;
            }
            if (part.equals("..")) {
                if (parts.isEmpty()) {
                    return null;
                }
                parts.remove(parts.size() - 1);
            } else {
                parts.add(part);
            }
        }
        return String.join("/", parts);
    }

    private static String normalizeDir(String pattern) {
        String normalized = pattern.replace('\\', '/');
        while (normalized.startsWith("./")) {
            normalized = normalized.substring(2);
        }
        while (normalized.endsWith("/")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        return normalized;
    }
}
