package ca.evan.moonwatch.reference;

import ca.evan.moonwatch.TestSupport;
import ca.evan.moonwatch.config.Workspace;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReferenceCheckerTest {

    @TempDir
    Path dir;

    @Test
    void TC01_committedReferenceCsvs_check_reportNoProblems() {
        assertEquals(List.of(), ReferenceChecker.check(Workspace.at(Path.of("."))));
    }

    @Test
    void TC02_duplicateAndBadComp_check_reportsEachProblem() throws Exception {
        Workspace workspace = TestSupport.workspace(dir);
        Files.writeString(workspace.reference("comps.csv"), Files.readString(workspace.reference("comps.csv"))
                + "101,2026-01-01,Test,abc,usd,,,,,,\n");
        Files.writeString(workspace.reference("owned.csv"), "stevenson_no,edition_notes,condition,acquired_on,price_paid_cad,source\nx,,,,,\n");

        List<String> errors = ReferenceChecker.check(workspace);

        assertTrue(errors.stream().anyMatch(e -> e.contains("outside 1 to 100")));
        assertTrue(errors.stream().anyMatch(e -> e.contains("price is not a number")));
        assertTrue(errors.stream().anyMatch(e -> e.contains("3-letter")));
        assertTrue(errors.stream().anyMatch(e -> e.startsWith("owned.csv")));
    }
}
