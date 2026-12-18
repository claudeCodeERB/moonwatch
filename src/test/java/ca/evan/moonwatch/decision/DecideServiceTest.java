package ca.evan.moonwatch.decision;

import ca.evan.moonwatch.TestSupport;
import ca.evan.moonwatch.assessment.Preparer;
import ca.evan.moonwatch.cli.Toolkit;
import ca.evan.moonwatch.config.Workspace;
import ca.evan.moonwatch.listing.JsonlStore;
import ca.evan.moonwatch.listing.Listing;
import ca.evan.moonwatch.listing.ListingStatus;
import ca.evan.moonwatch.listing.ListingType;
import ca.evan.moonwatch.notify.Notification;
import ca.evan.moonwatch.notify.OutboxEmail;
import ca.evan.moonwatch.util.Json;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DecideServiceTest {

    @TempDir
    Path dir;

    @Test
    void TC01_pricelessAuctionsAssessedGenuine_decideOnSaleDay_writesBidGuidesOnlyForTodaysUntrimmedGenuineLotsWithVisibleOrFramedMarks() throws Exception {
        Workspace workspace = TestSupport.workspace(dir);
        Toolkit toolkit = TestSupport.toolkit(workspace, TestSupport.NOW, new TestSupport.Images());
        Instant endOfToday = Instant.parse("2026-12-14T04:59:00Z");
        Listing today = listing("today", endOfToday);
        toolkit.saveListings(List.of(today, listing("tomorrow", endOfToday.plusSeconds(86_400)), listing("reprint", endOfToday),
                listing("trimmed", endOfToday), listing("hidden", endOfToday),
                listing("framed", endOfToday)));
        Files.createDirectories(workspace.data("assessments.jsonl").getParent());
        Files.write(workspace.data("assessments.jsonl"), List.of(record("today", "watch", "original_meiji"),
                record("tomorrow", "watch", "original_meiji"), record("reprint", "pass", "reproduction"),
                record("trimmed", "watch", "original_meiji").replace("\"flags\":[]",
                        "\"flags\":[{\"type\":\"trimmed\",\"severity\":\"moderate\",\"evidence\":\"Narrow margins\",\"confidence\":\"medium\"}]"),
                record("hidden", "watch", "original_meiji").replace("\"publisher_margin\":\"present\"", "\"publisher_margin\":\"hidden\""),
                record("framed", "watch", "original_meiji").replace("\"publisher_margin\":\"present\"", "\"publisher_margin\":\"framed\"")));

        DecideService.Result first = new DecideService(toolkit).decide();

        assertEquals(2, first.alerts.size());
        Map<String, OutboxEmail> byListing = new HashMap<>();
        for (String file : first.alerts) {
            OutboxEmail written = Json.MAPPER.readValue(Path.of(file).toFile(), OutboxEmail.class);
            byListing.put(written.listingIds().getFirst(), written);
        }
        OutboxEmail email = byListing.get("invaluable-alerts:today");
        assertEquals("AUCTION_DAY", email.kind());
        assertEquals(List.of("invaluable-alerts:today"), email.listingIds());
        assertTrue(email.subject().startsWith("[AUCTION TODAY] [Moon] #14 Tsunenobu · fair CA$1,800 landed · bid up to USD "), email.subject());
        BigDecimal dealBid = new BigDecimal(email.bodyText().replaceAll("(?s).*Bid up to USD ([\\d,]+) .*", "$1").replace(",", ""));
        BigDecimal dealLanded = new BigDecimal("1800").divide(new BigDecimal("1.3"), 2, java.math.RoundingMode.HALF_UP);
        assertTrue(Preparer.landedCostAt(toolkit, today, workspace.source("invaluable-alerts"), dealBid).totalCad().compareTo(dealLanded) <= 0);
        assertTrue(Preparer.landedCostAt(toolkit, today, workspace.source("invaluable-alerts"), dealBid.add(BigDecimal.ONE)).totalCad().compareTo(dealLanded) > 0);

        OutboxEmail framed = byListing.get("invaluable-alerts:framed");
        assertTrue(framed.subject().startsWith("[AUCTION TODAY] [FRAMED] [Moon] #14"), framed.subject());
        assertTrue(framed.bodyText().startsWith("Publisher's marks are under the frame: ask the auction house to check under the mat"));
        assertTrue(framed.subject().contains("fair CA$1,260 landed"), framed.subject());

        new JsonlStore<>(workspace.data("notifications.jsonl"), Notification.class)
                .append(List.of(new Notification("AUCTION_DAY", List.of("invaluable-alerts:today", "invaluable-alerts:framed"), "m1", "t1", TestSupport.NOW)));
        assertEquals(0, new DecideService(toolkit).decide().alerts.size());
    }

    private static Listing listing(String id, Instant endsAt) {
        return new Listing("invaluable-alerts:" + id, "invaluable-alerts", id, "https://www.invaluable.com/auction-lot/" + id,
                "Tsukioka Yoshitoshi Tsunenobu " + id, "December 13 Example Auctions", null, "USD", null, ListingType.AUCTION,
                endsAt, 1, null, TestSupport.NOW, TestSupport.NOW, ListingStatus.WATCHED, "no price yet", List.of(14), null, null,
                List.of("https://example.com/" + id + ".jpg"), false, null);
    }

    private static String record(String id, String verdict, String edition) {
        return "{\"listing_id\":\"invaluable-alerts:" + id + "\",\"verdict\":\"" + verdict + "\",\"confidence\":\"medium\","
                + "\"designs\":[{\"stevenson_number\":14,\"title_en\":\"Tsunenobu\",\"match_confidence\":\"high\"}],"
                + "\"edition\":{\"assessment\":\"" + edition + "\",\"confidence\":\"medium\",\"publisher_margin\":\"present\"},"
                + "\"impression\":{\"quality\":\"strong\",\"confidence\":\"medium\",\"evidence\":[]},"
                + "\"condition\":{\"overall\":\"very_good\",\"photo_quality\":\"good\",\"flags\":[]},"
                + "\"valuation\":{\"fair_hammer_low_cad\":1600,\"fair_hammer_high_cad\":2000,\"reasoning\":\"Comps.\"},"
                + "\"summary\":\"Genuine copy.\",\"deal_ratio\":null,\"landed_cost_cad\":null}";
    }
}
