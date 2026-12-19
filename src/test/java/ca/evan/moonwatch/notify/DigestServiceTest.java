package ca.evan.moonwatch.notify;

import ca.evan.moonwatch.TestSupport;
import ca.evan.moonwatch.cli.Toolkit;
import ca.evan.moonwatch.config.Workspace;
import ca.evan.moonwatch.listing.Listing;
import ca.evan.moonwatch.listing.ListingStatus;
import ca.evan.moonwatch.listing.ListingType;
import ca.evan.moonwatch.listing.SourceHealth;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DigestServiceTest {

    @TempDir
    Path dir;

    @Test
    void TC01_assessedListingsWithEndedTrimmedAndReproductionOnes_render_ranksTopFiveUntrimmedOpenMeijiByValueFactorWithPhotos() throws IOException {
        Workspace workspace = TestSupport.workspace(dir);
        Toolkit toolkit = TestSupport.toolkit(workspace, TestSupport.NOW, new TestSupport.Images());
        List<Listing> listings = new ArrayList<>();
        List<String> records = new ArrayList<>();
        double[] ratios = {0.9, 1.4, 0.5, 1.1, 0.7, 1.2, 0.6};
        for (int i = 0; i < ratios.length; i++) {
            listings.add(listing("t" + i, ListingStatus.WATCHED, null));
            records.add(record("t" + i, 40 + i, ratios[i]));
        }
        listings.add(listing("expired", ListingStatus.EXPIRED, null));
        records.add(record("expired", 60, 3.0));
        listings.add(listing("ended", ListingStatus.WATCHED, TestSupport.NOW.minusSeconds(60)));
        records.add(record("ended", 61, 2.5));
        listings.add(listing("owned", ListingStatus.PASSED, TestSupport.NOW.plusSeconds(86_400)));
        records.add(record("owned", 18, 1.3));
        listings.add(listing("poster", ListingStatus.PASSED, null));
        records.add(record("poster", 63, 5.9).replace("original_meiji", "modern_reproduction"));
        listings.add(listing("trimmed", ListingStatus.WATCHED, null));
        records.add(record("trimmed", 62, 1.9).replace("\"overall\":\"good\"",
                "\"overall\":\"good\",\"flags\":[{\"type\":\"trimmed\",\"severity\":\"moderate\"}]"));
        toolkit.saveListings(listings);
        Files.createDirectories(workspace.data("assessments.jsonl").getParent());
        Files.write(workspace.data("assessments.jsonl"), records);

        OutboxEmail email = new DigestService(toolkit).render();

        assertEquals(List.of("test:t1", "test:owned", "test:t5", "test:t3", "test:t0"), email.listingIds());
        assertTrue(email.subject().startsWith("[Moon] Weekly newsletter: top 5, led by #41 Design 41 at 1.40"));
        assertTrue(email.bodyText().contains("2. #18 Design 18 (you own this design)"));
        assertTrue(email.bodyText().contains("8 assessed Meiji prints are open in total, not counting 1 reproduction, reprint or unidentified edition and 1 trimmed print"));
        assertEquals(5, email.attachments().size());
        assertTrue(email.attachments().stream().allMatch(OutboxEmail.Attachment::inline));
        assertTrue(email.bodyHtml().contains("cid:att0") && email.bodyHtml().contains("cid:att4"));
        assertFalse(email.bodyText().contains("Design 60") || email.bodyText().contains("Design 61") || email.bodyText().contains("Design 62")
                || email.bodyText().contains("Design 63"));
    }

    @Test
    void TC02_sourceFailingThreeRuns_render_listsItUnderSourcesNeedingAttention() throws IOException {
        Workspace workspace = TestSupport.workspace(dir);
        Toolkit toolkit = TestSupport.toolkit(workspace, TestSupport.NOW, new TestSupport.Images());
        Instant lastOk = Instant.parse("2026-12-10T08:00:00Z");
        Files.createDirectories(workspace.data("source-health.json").getParent());
        SourceHealth.write(workspace.data("source-health.json"), Map.of(
                "egenolf", new SourceHealth(TestSupport.NOW, lastOk, "HTTP 503", 4, 12),
                "ronin", new SourceHealth(TestSupport.NOW, lastOk, "HTTP 500", 2, 30)));

        OutboxEmail email = new DigestService(toolkit).render();

        assertTrue(email.bodyText().contains("Sources needing attention:\n  Egenolf Gallery has failed 4 runs in a row, last worked Dec 10: HTTP 503"));
        assertFalse(email.bodyText().contains("Ronin"));
        assertTrue(email.bodyHtml().contains("<h3>Sources needing attention</h3>"));
    }

    private static Listing listing(String id, ListingStatus status, Instant endsAt) {
        return new Listing("test:" + id, "egenolf", id, "https://example.com/" + id, "Print " + id, "", new BigDecimal("500"), "USD",
                null, endsAt == null ? ListingType.FIXED_PRICE : ListingType.AUCTION, endsAt, null, null, TestSupport.NOW,
                TestSupport.NOW, status, null, List.of(), null, null, List.of("https://example.com/" + id + ".jpg"), false, null);
    }

    private static String record(String id, int design, double ratio) {
        return "{\"listing_id\":\"test:" + id + "\",\"designs\":[{\"stevenson_number\":" + design + ",\"title_en\":\"Design " + design
                + "\"}],\"edition\":{\"assessment\":\"original_meiji\"},\"condition\":{\"overall\":\"good\"},"
                + "\"valuation\":{\"fair_hammer_low_cad\":800,\"fair_hammer_high_cad\":1000},\"summary\":\"Summary " + id
                + ".\",\"landed_cost_cad\":700,\"deal_ratio\":" + ratio + "}";
    }
}
