package br.pucminas.grafos.codeanalysis;

import br.pucminas.grafos.codeanalysis.LineOwnershipTracker.Hunk;
import java.util.List;

/**
 * Mudança em um arquivo entre duas versões, como o {@code git diff} a descreve.
 *
 * @param oldPath caminho na versão anterior, ou {@code null} se o arquivo foi criado
 * @param newPath caminho na versão nova, ou {@code null} se o arquivo foi apagado
 * @param hunks   trechos alterados, com posições no formato do {@code git diff -U0}
 * @param newBlob identificador do conteúdo novo no git, ou {@code null} se o conteúdo não mudou
 *                (renomeação pura, só troca de permissão) ou se o arquivo foi apagado
 */
public record FileChange(String oldPath, String newPath, List<Hunk> hunks, String newBlob) {

    public FileChange {
        if (oldPath == null && newPath == null) {
            throw new IllegalArgumentException("Uma mudança precisa de pelo menos um caminho.");
        }
        hunks = List.copyOf(hunks == null ? List.of() : hunks);
    }

    /** Mudança sem o identificador do conteúdo novo. */
    public FileChange(String oldPath, String newPath, List<Hunk> hunks) {
        this(oldPath, newPath, hunks, null);
    }

    /** O arquivo não existia na versão anterior. */
    public boolean isAdded() {
        return oldPath == null;
    }

    /** O arquivo não existe mais na versão nova. */
    public boolean isDeleted() {
        return newPath == null;
    }

    /** O arquivo mudou de caminho (pode ter mudado de conteúdo também). */
    public boolean isRenamed() {
        return oldPath != null && newPath != null && !oldPath.equals(newPath);
    }
}