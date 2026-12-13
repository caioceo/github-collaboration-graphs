package br.pucminas.grafos.cli;

import br.pucminas.grafos.codeanalysis.CommitInfo;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

public class CodeTimelineMainTest {

    private static CommitInfo commit(List<String> parents, String author, String subject, String committer) {
        return new CommitInfo("abc", parents, author, author + "@x.com", 100, subject,
                committer, committer + "@x.com", 200);
    }

    @Test
    @DisplayName("PR integrado pelo site: número do PR e integrador vazio (vem da API)")
    public void testSquashViaGitHub() {
        Object[] fields = CodeTimelineMain.integration(commit(List.of("p"), "ana", "fix(app): algo (#57486)", "GitHub"));
        assertEquals(List.of("abc", "1970-01-01T00:03:20Z", "57486", "", ""), List.of(fields));
    }

    @Test
    @DisplayName("Commit de merge: quem fez o merge integrou")
    public void testMergeCommit() {
        Object[] fields = CodeTimelineMain.integration(
                commit(List.of("p1", "p2"), "erin", "Merge pull request #45 from ana/feature", "erin"));
        assertEquals("45", fields[2]);
        assertEquals("erin", fields[3]);
        assertEquals("erin@x.com", fields[4]);
    }

    @Test
    @DisplayName("Commit direto: quem gravou o commit integrou")
    public void testDirectCommit() {
        Object[] fields = CodeTimelineMain.integration(commit(List.of("p"), "ana", "chore: ajuste", "dax"));
        assertEquals("", fields[2]);
        assertEquals("dax", fields[3]);
    }
}
