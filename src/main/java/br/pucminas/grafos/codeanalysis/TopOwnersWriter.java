package br.pucminas.grafos.codeanalysis;

import br.pucminas.grafos.codeanalysis.HistoryAnalysis.Top;
import br.pucminas.grafos.codeanalysis.OwnershipReplayer.ReplayError;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * Grava {@code pagerank-owners.csv}: os donos das linhas dos arquivos do topo do PageRank, em cada
 * commit da linha principal que mudou o grafo.
 *
 * <p>Os donos vêm do {@link OwnershipReplayer}, com a regra combinada: commits dos autores de
 * automação (formatação, geração) não transferem a posse das linhas. O dono é identificado pelo
 * e-mail do autor do commit; a troca por login do GitHub é feita depois, com a API.
 *
 * <p>Arquivos que não contam para a autoria (gerados, {@code models-snapshot.ts}) aparecem com
 * {@code authorship = excluded} e sem donos.
 */
public final class TopOwnersWriter {

    private TopOwnersWriter() {
    }

    /**
     * @param repository clone do repositório
     * @param dir        pasta onde o CSV é gravado
     * @param tops       topo do PageRank por commit (de {@link HistoryAnalysis.Summary#topByCommit()})
     * @return erros do replay de autoria (vazio se tudo encaixou)
     */
    public static List<ReplayError> write(Path repository, Path dir, Map<String, Top> tops) throws IOException {
        GitHistoryReader reader = new GitHistoryReader(repository, List.of("*.ts", "*.tsx"));
        List<CommitInfo> commits = reader.readCommits("HEAD");
        OwnershipReplayer replayer = new OwnershipReplayer(
                OwnershipReplayer.automationDoesNotTransfer(OwnershipReplayer.DEFAULT_AUTOMATION_AUTHORS),
                CommitInfo::authorEmail);
        try (BufferedWriter out = Files.newBufferedWriter(dir.resolve("pagerank-owners.csv"), StandardCharsets.UTF_8)) {
            out.write(Csv.line("commit_index", "rank", "file_id", "path", "score", "authorship", "file_lines",
                    "owner_email", "owner_lines", "owner_share"));
            out.newLine();
            return replayer.replay(reader, commits, (commit, state) -> {
                Top top = tops.get(commit.sha());
                if (top == null) {
                    return;
                }
                try {
                    for (int i = 0; i < top.fileIds().length; i++) {
                        String path = top.paths()[i];
                        int total = state.lineCount(path);
                        if (!PathFilter.countsForAuthorship(path)) {
                            out.write(Csv.line(top.commitIndex(), i + 1, top.fileIds()[i], path, top.scores()[i],
                                    "excluded", total, "", "", ""));
                            out.newLine();
                            continue;
                        }
                        for (Map.Entry<String, Integer> owner : state.lineCountByOwner(path).entrySet()) {
                            out.write(Csv.line(top.commitIndex(), i + 1, top.fileIds()[i], path, top.scores()[i],
                                    "lines", total, owner.getKey(), owner.getValue(),
                                    String.format(java.util.Locale.ROOT, "%.4f", (double) owner.getValue() / total)));
                            out.newLine();
                        }
                    }
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            });
        }
    }
}
