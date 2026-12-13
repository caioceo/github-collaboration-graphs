package br.pucminas.grafos.codeanalysis;

import br.pucminas.grafos.codeanalysis.ProjectConfig.PackageInfo;
import br.pucminas.grafos.codeanalysis.ProjectConfig.TsConfigInfo;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Transforma o texto de um import (por exemplo {@code ./util.js}, {@code @/runtime/x} ou
 * {@code @opencode/ui/button}) no arquivo do repositório para onde ele aponta.
 *
 * <p>Segue as regras do TypeScript com {@code moduleResolution: "bundler"}, a configuração usada
 * pelo projeto analisado:
 *
 * <ol>
 *   <li><b>Relativo</b> ({@code ./}, {@code ../}): a partir da pasta do arquivo que importa.
 *   <li><b>Subpath import</b> ({@code #x}): campo {@code imports} do {@code package.json} mais próximo.
 *   <li><b>Alias</b>: {@code paths} e {@code baseUrl} do {@code tsconfig.json} mais próximo.
 *   <li><b>Pacote do workspace</b>: campo {@code exports} do pacote (ou {@code main}/{@code types}).
 *   <li>Qualquer outro nome de pacote é <b>externo</b>.
 * </ol>
 *
 * <p>Candidatos para um caminho {@code X}: {@code X} se já terminar em {@code .ts}/{@code .tsx};
 * {@code X} com {@code .js} trocado por {@code .ts}/{@code .tsx}/{@code .d.ts}; ou, sem extensão
 * conhecida, {@code X.ts}, {@code X.tsx}, {@code X.d.ts}, {@code X/index.ts},
 * {@code X/index.tsx}, {@code X/index.d.ts}. Vence o primeiro que existir.
 *
 * <p><b>Condições</b> ({@code {"bun": ..., "node": ..., "default": ...}}): o projeto tem vários
 * produtos (CLI no Bun, desktop no Node, nuvem no Cloudflare), e cada um escolhe uma alternativa.
 * Para analisar o repositório inteiro, o import aponta para <b>todas</b> as alternativas, na ordem
 * do arquivo, até a primeira {@code default} (as que vêm depois dela nunca são escolhidas).
 * Alternativas fora do código-fonte (por exemplo {@code ./dist/index.js}) são ignoradas.
 */
public final class ImportResolver {

    /** Resultado da resolução de um import. */
    public enum Outcome {
        /** Aponta para um ou mais arquivos do grafo. */
        RESOLVED,
        /** Pacote externo (npm) ou módulo do Node. */
        EXTERNAL,
        /** Arquivo que não é código TypeScript ({@code .css}, {@code .json}, {@code .svg}...). */
        NON_CODE,
        /** Arquivo do repositório que está fora do grafo (teste ou {@code .d.ts}). */
        EXCLUDED_TARGET,
        /** Aponta para código compilado ({@code dist/}) que não está no repositório. */
        BUILD_OUTPUT,
        /** Casou alguma regra, mas nenhum arquivo candidato existe. */
        NOT_FOUND
    }

    /**
     * @param outcome resultado
     * @param targets arquivos do grafo ({@link Outcome#RESOLVED}) ou arquivos excluídos
     *                ({@link Outcome#EXCLUDED_TARGET}); vazio nos demais casos
     */
    public record Resolution(Outcome outcome, List<String> targets) {

        public Resolution {
            Objects.requireNonNull(outcome, "outcome");
            targets = List.copyOf(targets);
        }

        static Resolution of(Outcome outcome) {
            return new Resolution(outcome, List.of());
        }
    }

    private static final Set<String> NON_CODE_EXTENSIONS = Set.of(
            "css", "scss", "sass", "less", "json", "jsonc", "json5", "svg", "png", "jpg", "jpeg", "gif",
            "webp", "avif", "ico", "bmp", "md", "mdx", "txt", "wasm", "sql", "html", "htm", "wav", "mp3",
            "ogg", "mp4", "webm", "woff", "woff2", "ttf", "otf", "eot", "yaml", "yml", "toml", "wgsl",
            "glsl", "scm", "sh", "xml", "csv", "pdf", "zip", "gz", "node", "bin");

    private final ProjectConfig config;
    private final Predicate<String> fileExists;

    /**
     * @param config     configuração do repositório no momento analisado
     * @param fileExists diz se um arquivo {@code .ts}/{@code .tsx}/{@code .d.ts} existe naquele
     *                   momento (inclusive testes, para que apareçam como alvo excluído)
     */
    public ImportResolver(ProjectConfig config, Predicate<String> fileExists) {
        this.config = Objects.requireNonNull(config, "config");
        this.fileExists = Objects.requireNonNull(fileExists, "fileExists");
    }

    /**
     * Resolve um import.
     *
     * @param importer  caminho do arquivo que contém o import
     * @param specifier texto entre aspas do import
     */
    public Resolution resolve(String importer, String specifier) {
        Objects.requireNonNull(importer, "importer");
        Objects.requireNonNull(specifier, "specifier");
        String spec = stripQuery(specifier);
        if (spec.isEmpty()) {
            return Resolution.of(Outcome.NOT_FOUND);
        }
        String importerDir = ProjectConfig.parent(importer);

        if (isRelative(spec)) {
            return resolvePath(ProjectConfig.join(importerDir, spec));
        }
        if (spec.startsWith("/")) {
            return Resolution.of(Outcome.NOT_FOUND);
        }
        if (spec.startsWith("#")) {
            return resolveSubpathImport(importerDir, spec);
        }
        return resolveBare(importerDir, spec);
    }

    // ------------------------------------------------------------------ nomes de pacote e aliases

    private Resolution resolveBare(String importerDir, String spec) {
        if (spec.startsWith("node:") || spec.startsWith("bun:")) {
            return Resolution.of(Outcome.EXTERNAL);
        }
        boolean aliasMatched = false;
        Optional<TsConfigInfo> tsConfig = config.governingTsConfig(importerDir);
        if (tsConfig.isPresent()) {
            TsConfigInfo info = tsConfig.get();
            List<String> aliasTargets = matchPaths(info.paths(), spec);
            if (aliasTargets != null) {
                aliasMatched = true;
                for (String target : aliasTargets) {
                    Resolution resolution = resolvePath(ProjectConfig.join(info.pathsDir(), target));
                    if (resolution.outcome() != Outcome.NOT_FOUND) {
                        return resolution;
                    }
                }
            }
            if (info.baseUrl() != null) {
                Resolution resolution = resolvePath(ProjectConfig.join(info.baseUrl(), spec));
                if (resolution.outcome() != Outcome.NOT_FOUND) {
                    return resolution;
                }
            }
        }

        String[] parts = spec.split("/");
        int nameLength = spec.startsWith("@") ? 2 : 1;
        if (parts.length >= nameLength) {
            String packageName = String.join("/", List.of(parts).subList(0, nameLength));
            String subpath = String.join("/", List.of(parts).subList(nameLength, parts.length));
            Optional<PackageInfo> info = config.workspacePackage(packageName);
            if (info.isPresent()) {
                return resolvePackage(info.get(), subpath);
            }
        }
        // "@/x" e "~/x" não são nomes válidos de pacote npm: são aliases que não foram encontrados.
        if (aliasMatched || spec.startsWith("@/") || spec.startsWith("~/")) {
            return Resolution.of(Outcome.NOT_FOUND);
        }
        return Resolution.of(Outcome.EXTERNAL);
    }

    /**
     * Destinos do {@code paths} para o texto do import, ou {@code null} se nenhum padrão casar.
     * Padrão exato vence; entre padrões com {@code *}, vence o de prefixo mais longo.
     */
    private static List<String> matchPaths(Map<String, List<String>> paths, String spec) {
        if (paths.containsKey(spec)) {
            return paths.get(spec);
        }
        String bestPattern = null;
        String bestMatch = null;
        for (String pattern : paths.keySet()) {
            int star = pattern.indexOf('*');
            if (star < 0) {
                continue;
            }
            String prefix = pattern.substring(0, star);
            String suffix = pattern.substring(star + 1);
            if (spec.length() >= prefix.length() + suffix.length()
                    && spec.startsWith(prefix) && spec.endsWith(suffix)
                    && (bestPattern == null || prefix.length() > bestPattern.indexOf('*'))) {
                bestPattern = pattern;
                bestMatch = spec.substring(prefix.length(), spec.length() - suffix.length());
            }
        }
        if (bestPattern == null) {
            return null;
        }
        List<String> targets = new ArrayList<>();
        for (String target : paths.get(bestPattern)) {
            targets.add(target.replace("*", bestMatch));
        }
        return targets;
    }

    // ------------------------------------------------------------------ pacotes do workspace

    private Resolution resolvePackage(PackageInfo info, String subpath) {
        if (info.exports() != null) {
            List<String> targets = mapTargets(info.exports(), subpath.isEmpty() ? "." : "./" + subpath, true);
            if (targets == null) {
                return Resolution.of(Outcome.NOT_FOUND); // o pacote não exporta esse caminho
            }
            return resolveTargets(info, targets);
        }
        if (subpath.isEmpty()) {
            List<Resolution> found = new ArrayList<>();
            for (String entry : info.entries()) {
                found.add(resolveExportTarget(info, entry, true));
            }
            Resolution merged = merge(found);
            if (merged.outcome() == Outcome.RESOLVED || merged.outcome() == Outcome.EXCLUDED_TARGET) {
                return merged;
            }
            return resolvePath(ProjectConfig.join(info.dir(), "index"));
        }
        return resolvePath(ProjectConfig.join(info.dir(), subpath));
    }

    private Resolution resolveSubpathImport(String importerDir, String spec) {
        Optional<PackageInfo> info = config.nearestPackageWithImports(importerDir);
        if (info.isEmpty()) {
            return Resolution.of(Outcome.NOT_FOUND);
        }
        List<String> targets = mapTargets(info.get().imports(), spec, false);
        if (targets == null) {
            return Resolution.of(Outcome.NOT_FOUND);
        }
        List<Resolution> found = new ArrayList<>();
        for (String target : targets) {
            if (target.startsWith("./") || target.startsWith("../")) {
                found.add(resolveExportTarget(info.get(), target, false));
            } else {
                found.add(resolveBare(info.get().dir(), target)); // aponta para outro pacote
            }
        }
        return merge(found);
    }

    private Resolution resolveTargets(PackageInfo info, List<String> targets) {
        List<Resolution> found = new ArrayList<>();
        for (String target : targets) {
            found.add(resolveExportTarget(info, target, false));
        }
        return merge(found);
    }

    /**
     * Resolve um destino do {@code exports}/{@code imports}/{@code main}: caminho exato, com a troca
     * de {@code .js} por {@code .ts}. Em {@code main}/{@code types} ({@code probeExtensions}), também
     * tenta acrescentar extensões, como o TypeScript faz.
     */
    private Resolution resolveExportTarget(PackageInfo info, String target, boolean probeExtensions) {
        String path = ProjectConfig.join(info.dir(), target);
        if (path == null) {
            return Resolution.of(Outcome.NOT_FOUND);
        }
        String found = probeExactOrReplaced(path);
        if (found == null && probeExtensions) {
            found = probeWithoutExtension(path);
        }
        if (found != null) {
            return finish(found);
        }
        if (isNonCode(path)) {
            return Resolution.of(Outcome.NON_CODE);
        }
        return Resolution.of(looksLikeBuildOutput(path) ? Outcome.BUILD_OUTPUT : Outcome.NOT_FOUND);
    }

    /**
     * Aplica um mapa de {@code exports}/{@code imports} a uma chave ({@code .}, {@code ./x} ou {@code #x}).
     *
     * @return destinos, ou {@code null} se nenhuma chave casar
     */
    private static List<String> mapTargets(Object map, String key, boolean isExports) {
        Object value = map;
        boolean subpathMap = value instanceof Map<?, ?> object && !object.isEmpty()
                && object.keySet().stream().allMatch(k -> String.valueOf(k).startsWith(isExports ? "." : "#"));
        if (!subpathMap) {
            // "exports": "./x.ts" ou "exports": {"import": ...}: vale só para o próprio pacote
            if (!isExports || !key.equals(".")) {
                return null;
            }
            return conditionTargets(value, null);
        }
        Map<?, ?> object = (Map<?, ?>) value;
        if (object.containsKey(key) && !key.contains("*")) {
            return conditionTargets(object.get(key), null);
        }
        String bestKey = null;
        String bestMatch = null;
        for (Object rawKey : object.keySet()) {
            String pattern = String.valueOf(rawKey);
            int star = pattern.indexOf('*');
            String prefix;
            String suffix;
            if (star >= 0) {
                prefix = pattern.substring(0, star);
                suffix = pattern.substring(star + 1);
            } else if (pattern.endsWith("/")) {
                prefix = pattern; // mapeamento de pasta antigo: "./x/": "./src/x/"
                suffix = null;
            } else {
                continue;
            }
            boolean matches = key.startsWith(prefix) && key.length() > prefix.length()
                    && (suffix == null || (key.endsWith(suffix) && key.length() >= prefix.length() + suffix.length()));
            if (matches && (bestKey == null || prefix.length() > prefixLength(bestKey))) {
                bestKey = pattern;
                bestMatch = suffix == null ? key.substring(prefix.length())
                        : key.substring(prefix.length(), key.length() - suffix.length());
            }
        }
        if (bestKey == null) {
            return null;
        }
        if (bestKey.contains("*")) {
            return conditionTargets(object.get(bestKey), bestMatch);
        }
        List<String> targets = new ArrayList<>();
        for (String target : conditionTargets(object.get(bestKey), null)) {
            targets.add(target + bestMatch);
        }
        return targets;
    }

    private static int prefixLength(String pattern) {
        int star = pattern.indexOf('*');
        return star >= 0 ? star : pattern.length();
    }

    /**
     * Destinos de um valor do {@code exports}: texto, lista (alternativas em ordem: vale a primeira
     * que tiver destino) ou objeto de condições (todas até a primeira {@code default}).
     */
    private static List<String> conditionTargets(Object value, String starReplacement) {
        List<String> targets = new ArrayList<>();
        if (value instanceof String text) {
            targets.add(starReplacement == null ? text : text.replace("*", starReplacement));
        } else if (value instanceof List<?> list) {
            for (Object item : list) {
                List<String> itemTargets = conditionTargets(item, starReplacement);
                if (!itemTargets.isEmpty()) {
                    return itemTargets;
                }
            }
        } else if (value instanceof Map<?, ?> conditions) {
            for (Map.Entry<?, ?> entry : conditions.entrySet()) {
                targets.addAll(conditionTargets(entry.getValue(), starReplacement));
                if ("default".equals(entry.getKey())) {
                    break;
                }
            }
        }
        return targets;
    }

    // ------------------------------------------------------------------ arquivos

    /**
     * Resolve um caminho do repositório (relativo, alias ou subcaminho de pacote). Os candidatos de
     * código vêm antes: {@code ./resource.node} é {@code resource.node.ts}, embora {@code .node}
     * também seja a extensão de módulos nativos. Só se nenhum existir o caminho é classificado
     * como não-código.
     */
    private Resolution resolvePath(String path) {
        if (path == null) {
            return Resolution.of(Outcome.NOT_FOUND);
        }
        String found = probeExactOrReplaced(path);
        if (found == null) {
            found = probeWithoutExtension(path);
        }
        if (found != null) {
            return finish(found);
        }
        return Resolution.of(isNonCode(path) ? Outcome.NON_CODE : Outcome.NOT_FOUND);
    }

    /** {@code X.ts}/{@code X.tsx}/{@code X.d.ts} como estão, ou {@code .js}/{@code .jsx} trocados por TypeScript. */
    private String probeExactOrReplaced(String path) {
        if (path.endsWith(".ts") || path.endsWith(".tsx")) {
            return fileExists.test(path) ? path : null;
        }
        String base;
        List<String> extensions;
        if (path.endsWith(".js")) {
            base = path.substring(0, path.length() - 3);
            extensions = List.of(".ts", ".tsx", ".d.ts");
        } else if (path.endsWith(".jsx")) {
            base = path.substring(0, path.length() - 4);
            extensions = List.of(".tsx", ".d.ts");
        } else if (path.endsWith(".mjs") || path.endsWith(".cjs")) {
            return null; // .mts/.cts não fazem parte do universo analisado
        } else {
            return null;
        }
        for (String extension : extensions) {
            if (fileExists.test(base + extension)) {
                return base + extension;
            }
        }
        return null;
    }

    /** {@code X.ts}, {@code X.tsx}, {@code X.d.ts} e depois {@code X/index.*}. */
    private String probeWithoutExtension(String path) {
        if (path.endsWith(".ts") || path.endsWith(".tsx") || path.endsWith(".js") || path.endsWith(".jsx")) {
            return probeIndex(path);
        }
        for (String extension : List.of(".ts", ".tsx", ".d.ts")) {
            String candidate = path.isEmpty() ? null : path + extension;
            if (candidate != null && fileExists.test(candidate)) {
                return candidate;
            }
        }
        return probeIndex(path);
    }

    private String probeIndex(String path) {
        String prefix = path.isEmpty() ? "" : path + "/";
        for (String index : List.of("index.ts", "index.tsx", "index.d.ts")) {
            if (fileExists.test(prefix + index)) {
                return prefix + index;
            }
        }
        return null;
    }

    private static Resolution finish(String path) {
        return PathFilter.entersDependencyGraph(path)
                ? new Resolution(Outcome.RESOLVED, List.of(path))
                : new Resolution(Outcome.EXCLUDED_TARGET, List.of(path));
    }

    /** Junta resoluções de várias alternativas: arquivos do grafo valem mais que qualquer outro resultado. */
    private static Resolution merge(List<Resolution> resolutions) {
        Set<String> resolved = new LinkedHashSet<>();
        Set<String> excluded = new LinkedHashSet<>();
        for (Resolution resolution : resolutions) {
            if (resolution.outcome() == Outcome.RESOLVED) {
                resolved.addAll(resolution.targets());
            } else if (resolution.outcome() == Outcome.EXCLUDED_TARGET) {
                excluded.addAll(resolution.targets());
            }
        }
        if (!resolved.isEmpty()) {
            return new Resolution(Outcome.RESOLVED, new ArrayList<>(resolved));
        }
        if (!excluded.isEmpty()) {
            return new Resolution(Outcome.EXCLUDED_TARGET, new ArrayList<>(excluded));
        }
        for (Outcome outcome : List.of(Outcome.NON_CODE, Outcome.EXTERNAL, Outcome.BUILD_OUTPUT)) {
            if (resolutions.stream().anyMatch(r -> r.outcome() == outcome)) {
                return Resolution.of(outcome);
            }
        }
        return Resolution.of(Outcome.NOT_FOUND);
    }

    private static boolean isRelative(String spec) {
        return spec.equals(".") || spec.equals("..") || spec.startsWith("./") || spec.startsWith("../");
    }

    /** Remove sufixos do Vite e similares ({@code ./x.svg?raw}, {@code ./worker.ts?worker}). */
    private static String stripQuery(String spec) {
        int cut = spec.length();
        int query = spec.indexOf('?');
        int hash = spec.indexOf('#', 1); // "#x" no início é subpath import
        if (query >= 0) {
            cut = Math.min(cut, query);
        }
        if (hash > 0) {
            cut = Math.min(cut, hash);
        }
        return spec.substring(0, cut);
    }

    private static boolean isNonCode(String path) {
        String name = ProjectConfig.fileName(path);
        int dot = name.lastIndexOf('.');
        return dot > 0 && NON_CODE_EXTENSIONS.contains(name.substring(dot + 1).toLowerCase(java.util.Locale.ROOT));
    }

    /** Pastas de saída de build ou extensões que só existem depois de compilar. */
    private static boolean looksLikeBuildOutput(String path) {
        return path.matches("(^|.*/)(dist|build|out|\\.output)/.*")
                || path.endsWith(".mjs") || path.endsWith(".cjs");
    }
}
