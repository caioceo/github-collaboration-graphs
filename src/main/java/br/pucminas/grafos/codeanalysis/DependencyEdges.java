package br.pucminas.grafos.codeanalysis;

import br.pucminas.grafos.codeanalysis.ImportExtractor.ImportReference;
import br.pucminas.grafos.codeanalysis.ImportResolver.Outcome;
import br.pucminas.grafos.codeanalysis.ImportResolver.Resolution;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Transforma os imports de um arquivo em arestas de dependência.
 *
 * <p>Regras:
 *
 * <ul>
 *   <li>só imports {@link Outcome#RESOLVED resolvidos} viram aresta, uma para cada arquivo de destino;
 *   <li>vários imports para o mesmo destino viram uma aresta só, que é "só de tipo" apenas se todos
 *       forem só de tipo;
 *   <li>um arquivo que importa a si mesmo não gera aresta (a biblioteca de grafos não aceita laços).
 * </ul>
 *
 * <p>Também guarda as resoluções já feitas: o resultado de um import só depende da pasta do arquivo
 * e do texto do import, então arquivos da mesma pasta reaproveitam o trabalho.
 */
public final class DependencyEdges {

    private final ImportResolver resolver;
    private final Map<String, Resolution> cache = new HashMap<>();

    public DependencyEdges(ImportResolver resolver) {
        this.resolver = resolver;
    }

    /**
     * Arestas de saída de um arquivo.
     *
     * @param importer caminho do arquivo
     * @param imports  imports distintos do arquivo ({@link ImportExtractor#extractDistinct})
     * @return destino → só de tipo, na ordem em que aparecem
     */
    public Map<String, Boolean> outgoing(String importer, List<ImportReference> imports) {
        String dir = ProjectConfig.parent(importer);
        Map<String, Boolean> targets = new LinkedHashMap<>();
        for (ImportReference reference : imports) {
            Resolution resolution = cache.computeIfAbsent(dir + '\u0000' + reference.specifier(),
                    key -> resolver.resolve(importer, reference.specifier()));
            if (resolution.outcome() != Outcome.RESOLVED) {
                continue;
            }
            for (String target : resolution.targets()) {
                if (!target.equals(importer)) {
                    targets.merge(target, reference.typeOnly(), Boolean::logicalAnd);
                }
            }
        }
        return targets;
    }
}
