package br.pucminas.grafos.cli;

import br.pucminas.grafos.codeanalysis.ImportExtractor;
import br.pucminas.grafos.codeanalysis.ImportExtractor.ImportReference;
import br.pucminas.grafos.codeanalysis.ImportResolver;
import br.pucminas.grafos.codeanalysis.ImportResolver.Outcome;
import br.pucminas.grafos.codeanalysis.ImportResolver.Resolution;
import br.pucminas.grafos.codeanalysis.PathFilter;
import br.pucminas.grafos.codeanalysis.ProjectConfig;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Resolve todos os imports de uma pasta com o código de um repositório (um checkout) e grava o
 * resultado em um arquivo TSV, uma linha por import:
 *
 * <pre>
 * arquivo que importa	texto do import	resultado	arquivos de destino (separados por vírgula)
 * </pre>
 *
 * <p>O arquivo serve para conferir a resolução contra o TypeScript
 * ({@code tools/ts-reference/check.js}).
 *
 * <p>Uso: {@code --repo caminho/do/checkout --output resolucoes.tsv}
 */
public final class ImportResolutionDumpMain {

    private ImportResolutionDumpMain() {
    }

    public static void main(String[] args) {
        try {
            if (args.length != 4 || !args[0].equals("--repo") || !args[2].equals("--output")) {
                System.out.println("Uso: --repo caminho/do/checkout --output resolucoes.tsv");
                System.exit(args.length == 0 ? 0 : 1);
                return;
            }
            run(Path.of(args[1]), Path.of(args[3]));
        } catch (IOException | UncheckedIOException e) {
            System.err.println("Não foi possível resolver os imports: " + e.getMessage());
            System.exit(1);
        }
    }

    static void run(Path repository, Path output) throws IOException {
        List<String> files = listFiles(repository);
        Set<String> typeScriptFiles = new HashSet<>();
        Map<String, String> configFiles = new HashMap<>();
        for (String path : files) {
            if (path.endsWith(".ts") || path.endsWith(".tsx")) {
                typeScriptFiles.add(path);
            }
            if (ProjectConfig.isConfigFile(path)) {
                configFiles.put(path, Files.readString(repository.resolve(path), StandardCharsets.UTF_8));
            }
        }
        ProjectConfig config = ProjectConfig.from(configFiles);
        config.warnings().forEach(warning -> System.err.println("Aviso: " + warning));
        ImportResolver resolver = new ImportResolver(config, typeScriptFiles::contains);

        Map<Outcome, Integer> counts = new EnumMap<>(Outcome.class);
        try (BufferedWriter writer = Files.newBufferedWriter(output, StandardCharsets.UTF_8)) {
            for (String path : files) {
                if (!PathFilter.entersDependencyGraph(path)) {
                    continue;
                }
                String source = Files.readString(repository.resolve(path), StandardCharsets.UTF_8);
                for (ImportReference reference : ImportExtractor.extractDistinct(source)) {
                    Resolution resolution = resolver.resolve(path, reference.specifier());
                    counts.merge(resolution.outcome(), 1, Integer::sum);
                    writer.write(String.join("\t", path, reference.specifier(),
                            resolution.outcome().name(), String.join(",", resolution.targets())));
                    writer.write('\n');
                }
            }
        }
        System.out.println("Pacotes do workspace: " + config.workspacePackageNames().size());
        System.out.println("Imports por resultado: " + counts);
        System.out.println("Saída: " + output.toAbsolutePath());
    }

    /** Arquivos da pasta, com caminho relativo e "/", sem .git e node_modules, em ordem. */
    private static List<String> listFiles(Path repository) throws IOException {
        List<String> files = new ArrayList<>();
        Files.walkFileTree(repository, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attributes) {
                String name = dir.getFileName() == null ? "" : dir.getFileName().toString();
                boolean skip = !dir.equals(repository) && (name.equals(".git") || name.equals("node_modules"));
                return skip ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) {
                if (attributes.isRegularFile()) {
                    files.add(repository.relativize(file).toString().replace('\\', '/'));
                }
                return FileVisitResult.CONTINUE;
            }
        });
        files.sort(null);
        return files;
    }
}
