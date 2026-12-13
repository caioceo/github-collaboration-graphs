package br.pucminas.grafos.codeanalysis;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Reproduz a autoria das linhas ao longo de todo o histórico, respeitando branches e merges.
 *
 * <p>Cada commit parte do estado do seu primeiro pai e recebe as mudanças em relação a ele. Quando
 * um commit tem mais de um filho (o início de uma branch), cada filho recebe uma <b>cópia</b> do
 * estado, para que as mudanças de uma branch não apareçam na outra.
 *
 * <p>Em um merge, cada arquivo segue a mesma regra do {@code git blame}: se ele é idêntico à versão
 * de um dos pais (olhando os pais em ordem), herda todos os donos desse pai. Caso contrário, as
 * linhas iguais ao primeiro pai ficam com os donos dele, as que vieram do segundo pai mantêm os donos
 * de lá, e as novas em relação aos dois ficam com o autor do merge (veja
 * {@link LineOwnershipTracker#applyMerge}).
 *
 * <p>Os estados só ficam guardados enquanto algum filho ainda não foi processado, então a memória
 * usada acompanha o número de branches abertas ao mesmo tempo, e não o tamanho do histórico.
 *
 * <p>Se as mudanças de um arquivo não encaixarem no estado (o que não deve acontecer), o erro é
 * registrado em {@link ReplayError}, o arquivo é descartado daquele estado e o processamento
 * continua. Uma execução correta termina sem erros.
 */
public final class OwnershipReplayer {

    /** Autores de automação cujos commits (formatação, geração) não transferem a posse das linhas. */
    public static final Set<String> DEFAULT_AUTOMATION_AUTHORS =
            Set.of("GitHub Action", "Github Action", "github-actions[bot]");

    /** Recebe o estado logo depois de cada commit. O estado não deve ser alterado. */
    @FunctionalInterface
    public interface Listener {
        void afterCommit(CommitInfo commit, LineOwnershipTracker state);

        /**
         * Igual a {@link #afterCommit(CommitInfo, LineOwnershipTracker)}, recebendo também as mudanças em
         * relação ao primeiro pai: só os arquivos nelas podem ter mudado de donos nesse passo.
         */
        default void afterCommit(CommitInfo commit, LineOwnershipTracker state, List<FileChange> changesFromFirstParent) {
            afterCommit(commit, state);
        }
    }

    /** Mudança que não encaixou no estado do arquivo. */
    public record ReplayError(String sha, String path, String message) {
    }

    private final Predicate<CommitInfo> transfersOwnership;
    private final Function<CommitInfo, String> ownerOf;

    /**
     * @param transfersOwnership decide se as linhas de um commit passam a ser do autor
     * @param ownerOf            identificação do dono a partir do commit (por exemplo, o e-mail)
     */
    public OwnershipReplayer(Predicate<CommitInfo> transfersOwnership, Function<CommitInfo, String> ownerOf) {
        this.transfersOwnership = Objects.requireNonNull(transfersOwnership, "transfersOwnership");
        this.ownerOf = Objects.requireNonNull(ownerOf, "ownerOf");
    }

    /** Commits dos autores de automação não transferem posse; os demais transferem. */
    public static Predicate<CommitInfo> automationDoesNotTransfer(Set<String> automationAuthors) {
        Set<String> names = Set.copyOf(automationAuthors);
        return commit -> !names.contains(commit.authorName());
    }

    /**
     * Lê o histórico e reproduz a autoria.
     *
     * @param reader   leitor do repositório
     * @param commits  commits na ordem de {@link GitHistoryReader#readCommits(String)}
     * @param listener recebe o estado depois de cada commit (pode ser {@code null})
     * @return erros encontrados, vazio se tudo encaixou
     * @throws IOException se o git falhar
     */
    public List<ReplayError> replay(GitHistoryReader reader, List<CommitInfo> commits, Listener listener)
            throws IOException {
        Run run = new Run(commits, listener);
        reader.replay(commits, run::onCommit);
        return Collections.unmodifiableList(run.errors);
    }

    /** Estado de uma execução. */
    private final class Run {
        private final Map<String, Integer> remainingChildren = new HashMap<>();
        private final Map<String, LineOwnershipTracker> states = new HashMap<>();
        private final List<ReplayError> errors = new ArrayList<>();
        private final Listener listener;

        Run(List<CommitInfo> commits, Listener listener) {
            this.listener = listener;
            for (CommitInfo commit : commits) {
                for (String parent : commit.parents()) {
                    remainingChildren.merge(parent, 1, Integer::sum);
                }
            }
        }

        void onCommit(CommitInfo commit, List<List<FileChange>> changesPerParent) {
            boolean transfer = transfersOwnership.test(commit);
            String owner = transfer ? ownerOf.apply(commit) : null;
            if (transfer && owner == null) {
                throw new IllegalStateException("Commit sem dono definido: " + commit.sha());
            }

            LineOwnershipTracker state;
            if (commit.parents().isEmpty()) {
                state = new LineOwnershipTracker();
                applyChanges(commit, state, changesPerParent.get(0), owner, transfer);
            } else {
                state = take(commit.parents().get(0));
                if (commit.parents().size() == 1) {
                    applyChanges(commit, state, changesPerParent.get(0), owner, transfer);
                } else {
                    if (commit.parents().size() > 2) {
                        throw new IllegalStateException("Merge com mais de dois pais não é suportado: "
                                + commit.sha());
                    }
                    String secondParent = commit.parents().get(1);
                    LineOwnershipTracker secondState = states.get(secondParent);
                    if (secondState == null) {
                        throw new IllegalStateException("Estado do pai " + secondParent + " indisponível.");
                    }
                    applyMerge(commit, state, secondState, changesPerParent.get(0),
                            changesPerParent.get(1), owner);
                    release(secondParent);
                }
            }

            if (listener != null) {
                listener.afterCommit(commit, state, changesPerParent.get(0));
            }
            if (remainingChildren.getOrDefault(commit.sha(), 0) > 0) {
                states.put(commit.sha(), state);
            }
        }

        /** Estado do pai para um filho: o próprio, se for o último filho, ou uma cópia. */
        private LineOwnershipTracker take(String parent) {
            LineOwnershipTracker state = states.get(parent);
            if (state == null) {
                throw new IllegalStateException("Estado do pai " + parent + " indisponível.");
            }
            int remaining = remainingChildren.merge(parent, -1, Integer::sum);
            if (remaining == 0) {
                states.remove(parent);
                remainingChildren.remove(parent);
                return state;
            }
            return state.copy();
        }

        private void release(String parent) {
            int remaining = remainingChildren.merge(parent, -1, Integer::sum);
            if (remaining == 0) {
                states.remove(parent);
                remainingChildren.remove(parent);
            }
        }

        /**
         * Aplica a parte estrutural das mudanças na ordem segura: primeiro as remoções (um commit pode
         * apagar B e renomear A para B), depois as renomeações (em duas fases, para trocas como a→b e
         * b→a), e por fim os arquivos criados, que sempre começam vazios.
         */
        private void applyStructure(CommitInfo commit, LineOwnershipTracker state, List<FileChange> changes) {
            for (FileChange change : changes) {
                if (change.isDeleted()) {
                    state.delete(change.oldPath());
                }
            }
            Map<String, String> temporary = new LinkedHashMap<>();
            int counter = 0;
            for (FileChange change : changes) {
                if (!change.isRenamed()) {
                    continue;
                }
                if (!state.contains(change.oldPath())) {
                    errors.add(new ReplayError(commit.sha(), change.oldPath(), "Origem da renomeação desconhecida."));
                    continue;
                }
                String placeholder = "\u0000renomeando/" + counter++;
                state.rename(change.oldPath(), placeholder);
                temporary.put(placeholder, change.newPath());
            }
            temporary.forEach(state::rename);
            for (FileChange change : changes) {
                if (change.isAdded()) {
                    state.delete(change.newPath());
                }
            }
        }

        private void applyChanges(CommitInfo commit, LineOwnershipTracker state, List<FileChange> changes,
                                  String owner, boolean transfer) {
            applyStructure(commit, state, changes);
            for (FileChange change : changes) {
                if (change.isDeleted()) {
                    continue;
                }
                try {
                    state.apply(change.newPath(), change.hunks(), owner, transfer);
                } catch (IllegalStateException e) {
                    fail(commit, state, change.newPath(), e);
                }
            }
        }

        private void applyMerge(CommitInfo commit, LineOwnershipTracker state, LineOwnershipTracker secondState,
                                List<FileChange> fromFirst, List<FileChange> fromSecond, String owner) {
            Map<String, FileChange> secondByNewPath = new HashMap<>();
            for (FileChange change : fromSecond) {
                if (!change.isDeleted()) {
                    secondByNewPath.put(change.newPath(), change);
                }
            }
            applyStructure(commit, state, fromFirst);
            for (FileChange change : fromFirst) {
                if (change.isDeleted()) {
                    continue;
                }
                String path = change.newPath();
                try {
                    FileChange second = secondByNewPath.get(path);
                    List<String> secondOwners;
                    if (second == null) {
                        if (!secondState.contains(path)) {
                            throw new IllegalStateException("Arquivo ausente no segundo pai.");
                        }
                        secondOwners = secondState.owners(path); // igual ao merge
                    } else if (second.isAdded()) {
                        secondOwners = List.of();
                    } else {
                        if (!secondState.contains(second.oldPath())) {
                            throw new IllegalStateException("Arquivo ausente no segundo pai.");
                        }
                        secondOwners = secondState.owners(second.oldPath());
                    }
                    boolean identicalToSecond = second == null || (!second.isAdded() && second.hunks().isEmpty());
                    if (identicalToSecond) {
                        // Mesma regra do git blame: arquivo igual ao de um pai herda os donos desse pai.
                        // (Igual ao primeiro pai não chega aqui, porque não há mudança em relação a ele.)
                        state.setOwners(path, secondOwners);
                    } else {
                        state.applyMerge(path, change.hunks(), secondOwners, second.hunks(), owner);
                    }
                } catch (IllegalStateException e) {
                    fail(commit, state, path, e);
                }
            }
        }

        private void fail(CommitInfo commit, LineOwnershipTracker state, String path, IllegalStateException e) {
            errors.add(new ReplayError(commit.sha(), path, e.getMessage()));
            state.delete(path);
        }
    }
}