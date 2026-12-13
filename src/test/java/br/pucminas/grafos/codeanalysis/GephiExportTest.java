package br.pucminas.grafos.codeanalysis;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Mesmo cenário do {@link HistoryAnalysisTest}:
 *
 * <pre>
 * c0  alice cria a, b, c com a → b → c
 * c1  bob   cria c → a como "import type"
 * c2  carol troca c → a para import comum
 * c3  dave  cria a → c
 * c4  erin  apaga b
 * </pre>
 *
 * No último commit sobram a e c, com a ↔ c em ciclo real.
 */
public class GephiExportTest {

    @TempDir
    Path dir;

    private final List<String> commits = new ArrayList<>();
    private final List<String> files = new ArrayList<>();
    private final List<String> edges = new ArrayList<>();

    private static final String A = "packages/core/src/a.ts";
    private static final String B = "packages/core/src/b&<b>.ts";
    private static final String C = "script/c.ts";

    private void commit(int index, String sha) {
        commits.add(Csv.line(index, sha, "2026-01-0" + (index + 1) + "T00:00:00Z", "", "", ""));
    }

    private void file(String sha, String event, int id, String path) {
        files.add(Csv.line(sha, "", "", "", "", event, id, path, ""));
    }

    private void edge(String sha, String event, int s, String sp, int t, String tp, boolean typeOnly, String who) {
        edges.add(Csv.line(sha, "", "", "", "", event, s, sp, t, tp, typeOnly, sha, "2026-01-01T00:00:00Z",
                who, who + "@x.com", who + "-login"));
    }

    private void writeCsvs() throws Exception {
        List<String> c = new ArrayList<>(List.of("commit_index,integration_commit,integration_time,pr_number,integrator_name,integrator_email"));
        c.addAll(commits);
        Files.write(dir.resolve("code-commits.csv"), c, StandardCharsets.UTF_8);
        List<String> f = new ArrayList<>(List.of("integration_commit,integration_time,pr_number,integrator_name,integrator_email,event,file_id,path,previous_path"));
        f.addAll(files);
        Files.write(dir.resolve("code-files.csv"), f, StandardCharsets.UTF_8);
        List<String> e = new ArrayList<>(List.of("integration_commit,integration_time,pr_number,integrator_name,integrator_email,event,source_id,source_path,target_id,target_path,type_only,origin_commit,origin_time,origin_author_name,origin_author_email,origin_login"));
        e.addAll(edges);
        Files.write(dir.resolve("code-edges.csv"), e, StandardCharsets.UTF_8);
    }

    private static Document parse(Path file) throws Exception {
        return DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file.toFile());
    }

    /** Atributos de um elemento (node/edge): título → valores (vários, nos atributos dinâmicos). */
    private static Map<String, List<String>> values(Document doc, Element element, String cls) {
        Map<String, String> titles = new HashMap<>();
        NodeList blocks = doc.getElementsByTagName("attributes");
        for (int i = 0; i < blocks.getLength(); i++) {
            Element block = (Element) blocks.item(i);
            if (block.getAttribute("class").equals(cls)) {
                NodeList attributes = block.getElementsByTagName("attribute");
                for (int j = 0; j < attributes.getLength(); j++) {
                    Element attribute = (Element) attributes.item(j);
                    titles.put(attribute.getAttribute("id"), attribute.getAttribute("title"));
                }
            }
        }
        Map<String, List<String>> result = new HashMap<>();
        NodeList values = element.getElementsByTagName("attvalue");
        for (int i = 0; i < values.getLength(); i++) {
            Element value = (Element) values.item(i);
            result.computeIfAbsent(titles.get(value.getAttribute("for")), k -> new ArrayList<>()).add(value.getAttribute("value"));
        }
        return result;
    }

    private static Element byId(Document doc, String tag, String id) {
        NodeList list = doc.getElementsByTagName(tag);
        for (int i = 0; i < list.getLength(); i++) {
            Element element = (Element) list.item(i);
            if (element.getAttribute("id").equals(id)) {
                return element;
            }
        }
        return null;
    }

    private static Element edge(Document doc, String source, String target) {
        NodeList list = doc.getElementsByTagName("edge");
        for (int i = 0; i < list.getLength(); i++) {
            Element element = (Element) list.item(i);
            if (element.getAttribute("source").equals(source) && element.getAttribute("target").equals(target)) {
                return element;
            }
        }
        return null;
    }

    @Test
    @DisplayName("Grafo do último commit e grafo dinâmico, com atributos e intervalos")
    public void testExport() throws Exception {
        commit(0, "c0");
        file("c0", "CREATED", 0, A);
        file("c0", "CREATED", 1, B);
        file("c0", "CREATED", 2, C);
        edge("c0", "ADDED", 0, A, 1, B, false, "alice");
        edge("c0", "ADDED", 1, B, 2, C, false, "alice");
        commit(1, "c1");
        edge("c1", "ADDED", 2, C, 0, A, true, "bob");
        commit(2, "c2");
        edge("c2", "REMOVED", 2, C, 0, A, true, "carol");
        edge("c2", "ADDED", 2, C, 0, A, false, "carol");
        commit(3, "c3");
        edge("c3", "ADDED", 0, A, 2, C, false, "dave");
        commit(4, "c4");
        file("c4", "DELETED", 1, B);
        edge("c4", "REMOVED", 0, A, 1, B, false, "erin");
        edge("c4", "REMOVED", 1, B, 2, C, false, "erin");
        writeCsvs();

        Map<String, GephiExport.Owner> owners = Map.of(A, new GephiExport.Owner("alice", 0.75, 40, "lines"));
        Path out = dir.resolve("gephi");
        GephiExport.Result result = GephiExport.run(dir, out, owners);
        assertEquals("c4", result.headCommit());
        assertEquals(2, result.headNodes());
        assertEquals(2, result.headEdges());
        assertEquals(3, result.dynamicNodes());
        assertEquals(4, result.dynamicEdges());

        // ---- último commit
        Document head = parse(out.resolve("code-graph-head.gexf"));
        assertEquals(2, head.getElementsByTagName("node").getLength());
        assertNull(byId(head, "node", "1"), "o arquivo apagado não aparece");
        Map<String, List<String>> a = values(head, byId(head, "node", "0"), "node");
        assertEquals(List.of(A), a.get("path"));
        assertEquals(List.of("packages/core"), a.get("package"));
        assertEquals(List.of("1"), a.get("component"));
        assertEquals(List.of("true"), a.get("in_real_cycle"));
        assertEquals(List.of("alice"), a.get("owner_login"));
        assertEquals(List.of("0.7500"), a.get("owner_share"));
        assertEquals(0.5, Double.parseDouble(a.get("pagerank").get(0)), 1e-9);
        Map<String, List<String>> c = values(head, byId(head, "node", "2"), "node");
        assertEquals(List.of("script"), c.get("package"));
        assertNull(c.get("owner_login"), "sem dono informado, o atributo fica de fora");

        Map<String, List<String>> ca = values(head, edge(head, "2", "0"), "edge");
        assertEquals(List.of("false"), ca.get("type_only"));
        assertEquals(List.of("true"), ca.get("in_real_cycle"));
        assertEquals(List.of("carol-login"), ca.get("origin_login"));

        // ---- dinâmico
        Document dynamic = parse(out.resolve("code-graph-dynamic.gexf"));
        Element graph = (Element) dynamic.getElementsByTagName("graph").item(0);
        assertEquals("dynamic", graph.getAttribute("mode"));
        Element b = byId(dynamic, "node", "1");
        assertNotNull(b, "o arquivo apagado existe no histórico");
        assertEquals(List.of(B), values(dynamic, b, "node").get("path"), "caracteres especiais preservados");
        Element bSpell = (Element) b.getElementsByTagName("spell").item(0);
        assertEquals("2026-01-01T00:00:00Z", bSpell.getAttribute("start"));
        assertEquals("2026-01-05T00:00:00Z", bSpell.getAttribute("end"));

        // c → a: primeiro só de tipo (c1 a c2), depois execução (c2 até o fim)
        Element dynamicCa = edge(dynamic, "2", "0");
        assertEquals(List.of("true", "false"), values(dynamic, dynamicCa, "edge").get("type_only"));
        assertEquals(List.of("bob-login"), values(dynamic, dynamicCa, "edge").get("origin_login"));
        NodeList spells = dynamicCa.getElementsByTagName("spell");
        assertEquals(2, spells.getLength());
        assertEquals("2026-01-03T00:00:00Z", ((Element) spells.item(0)).getAttribute("end"));
        assertFalse(((Element) spells.item(1)).hasAttribute("end"), "ainda existe no fim");
    }

    @Test
    @DisplayName("Pacote a partir do caminho e escape de XML")
    public void testHelpers() {
        assertEquals("packages/core", GephiExport.packageOf("packages/core/src/x.ts"));
        assertEquals("services/site", GephiExport.packageOf("services/site/src/x.tsx"));
        assertEquals("script", GephiExport.packageOf("script/release.ts"));
        assertEquals("(raiz)", GephiExport.packageOf("index.ts"));
        assertEquals("a&amp;b&lt;c&gt;&quot;&apos;", GephiExport.escape("a&b<c>\"'"));
        assertEquals("ab", GephiExport.escape("a\u0001b"));
    }
}
