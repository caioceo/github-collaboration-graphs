package br.pucminas.grafos.controller;

import br.pucminas.grafos.model.github.User;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.TreeMap;

/**
 * Indexador biunívoco entre usuários do GitHub e índices inteiros contínuos {@code 0..n-1} (T3.4).
 *
 * <p>A ordenação é determinística pelo {@code id} numérico estável do GitHub, garantindo que
 * todas as redes (discussões, gerenciamento de issues, revisão/integração e consolidado)
 * compartilhem exatamente o mesmo mapeamento de vértices.
 */
public final class UserIndexer {

    private final List<User> orderedUsers;
    private final Map<Long, Integer> idToIndex;
    private final Map<String, Integer> loginToIndex;
    private final Map<Integer, String> vertexLabels;

    private UserIndexer(List<User> orderedUsers) {
        this.orderedUsers = List.copyOf(orderedUsers);
        Map<Long, Integer> byId = new HashMap<>(orderedUsers.size() * 2);
        Map<String, Integer> byLogin = new HashMap<>(orderedUsers.size() * 2);
        Map<Integer, String> labels = new LinkedHashMap<>(orderedUsers.size() * 2);
        for (int index = 0; index < orderedUsers.size(); index++) {
            User user = orderedUsers.get(index);
            byId.put(user.id(), index);
            byLogin.put(user.login().toLowerCase(Locale.ROOT), index);
            labels.put(index, user.login());
        }
        this.idToIndex = Collections.unmodifiableMap(byId);
        this.loginToIndex = Collections.unmodifiableMap(byLogin);
        this.vertexLabels = Collections.unmodifiableMap(labels);
    }

    /**
     * Cria um indexador deduplicando contas pelo {@code id} numérico e ordenando em ordem crescente.
     */
    public static UserIndexer fromUsers(Collection<User> users) {
        Objects.requireNonNull(users, "Coleção de usuários não pode ser nula");
        Map<Long, User> sortedById = new TreeMap<>();
        for (User user : users) {
            Objects.requireNonNull(user, "Usuário nulo na lista de entrada");
            sortedById.putIfAbsent(user.id(), user);
        }
        return new UserIndexer(new ArrayList<>(sortedById.values()));
    }

    public int size() {
        return orderedUsers.size();
    }

    public boolean containsUserId(long userId) {
        return idToIndex.containsKey(userId);
    }

    public int indexOfUserId(long userId) {
        Integer index = idToIndex.get(userId);
        if (index == null) {
            throw new IllegalArgumentException("Usuário não indexado: id=" + userId);
        }
        return index;
    }

    public OptionalInt indexOfLogin(String login) {
        if (login == null || login.isBlank()) {
            return OptionalInt.empty();
        }
        Integer index = loginToIndex.get(login.toLowerCase(Locale.ROOT));
        return index == null ? OptionalInt.empty() : OptionalInt.of(index);
    }

    public User userAt(int index) {
        if (index < 0 || index >= orderedUsers.size()) {
            throw new IndexOutOfBoundsException("Índice de vértice fora dos limites [0, " + (orderedUsers.size() - 1) + "]: " + index);
        }
        return orderedUsers.get(index);
    }

    public long userIdAt(int index) {
        return userAt(index).id();
    }

    public String loginAt(int index) {
        return userAt(index).login();
    }

    public List<User> orderedUsers() {
        return orderedUsers;
    }

    /** Mapa {@code índice -> login} pronto para exportação no Gephi. */
    public Map<Integer, String> vertexLabels() {
        return vertexLabels;
    }
}
