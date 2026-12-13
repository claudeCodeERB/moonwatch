package ca.evan.moonwatch.source;

import ca.evan.moonwatch.TestSupport;
import ca.evan.moonwatch.cli.Toolkit;
import ca.evan.moonwatch.config.Workspace;
import ca.evan.moonwatch.listing.ListingType;
import ca.evan.moonwatch.listing.RawListing;
import ca.evan.moonwatch.listing.SourceHealth;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FetchServiceTest {

    @TempDir
    Path dir;

    @Test
    void TC01_oneSourceBlocked_run_recordsHealthAndStillFetchesOthers() {
        Workspace workspace = TestSupport.workspace(dir);
        Toolkit toolkit = TestSupport.toolkit(workspace, TestSupport.NOW, new TestSupport.Images());
        FetchService service = new FetchService(toolkit, config -> new ListingSource() {
            @Override
            public String code() {
                return config.code();
            }

            @Override
            public List<RawListing> fetch(Instant since) {
                if (config.code().equals("egenolf")) {
                    throw new SourceBlockedException("https://egenolfgallery.com/products.json", 429);
                }
                return List.of(new RawListing(config.code(), "1", "https://x/1", "t", "", BigDecimal.ONE, "USD",
                        ListingType.FIXED_PRICE, null, null, null, true, List.of()));
            }
        });

        List<String> report = service.run(List.of(), false);

        Map<String, SourceHealth> health = SourceHealth.read(workspace.data("source-health.json"));
        assertEquals(1, health.get("egenolf").consecutiveFailures());
        assertTrue(health.get("egenolf").lastError().contains("429"));
        assertEquals(TestSupport.NOW, health.get("mie").lastOkAt());
        assertTrue(Files.exists(workspace.work("raw", "kruml", "listings.json")));
        assertTrue(report.stream().anyMatch(l -> l.startsWith("egenolf: BLOCKED")));
    }

    @Test
    void TC02_weeklySourceFetchedYesterday_due_isSkippedWhileEveryRunSourceIsDue() {
        Workspace workspace = TestSupport.workspace(dir);
        Instant yesterday = TestSupport.NOW.minusSeconds(86_400);
        Map<String, SourceHealth> health = Map.of(
                "scholten", SourceHealth.empty().ok(yesterday, 3),
                "egenolf", SourceHealth.empty().ok(yesterday, 3));

        List<String> due = FetchService.due(workspace.sources(), health, TestSupport.NOW).stream().map(s -> s.code()).toList();

        assertTrue(due.contains("egenolf"));
        assertTrue(!due.contains("scholten"));
        assertTrue(!due.contains("ebay-alerts"));
        assertTrue(!due.contains("buyee"));
    }
}
