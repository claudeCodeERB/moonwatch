package ca.evan.moonwatch.assessment;

import ca.evan.moonwatch.assessment.ObservedComps.Observation;
import ca.evan.moonwatch.config.AppConfig;
import ca.evan.moonwatch.config.Workspace;
import ca.evan.moonwatch.listing.Listing;
import ca.evan.moonwatch.listing.ListingStatus;
import ca.evan.moonwatch.listing.ListingType;
import ca.evan.moonwatch.listing.PricePoint;
import ca.evan.moonwatch.util.Json;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ObservedCompsTest {

    private static final AppConfig CONFIG = Workspace.at(Path.of(".")).appConfig();
    private static final Instant SEEN = Instant.parse("2026-12-10T15:00:00Z");

    @TempDir
    Path dir;

    @Test
    void TC01_endedAndLiveListings_build_classifiesNormalizesAndExcludesTheListingItself() throws IOException {
        List<Listing> listings = List.of(
                listing("sold", ListingType.FIXED_PRICE, ListingStatus.EXPIRED, "no longer available at source", "1000", null, null),
                listing("gone", ListingType.FIXED_PRICE, ListingStatus.EXPIRED, "missing from source", "720", null, null),
                listing("bid", ListingType.AUCTION, ListingStatus.EXPIRED, "auction ended", "900", Instant.parse("2026-12-12T02:00:00Z"), null),
                listing("unsold", ListingType.AUCTION, ListingStatus.EXPIRED, "auction ended", "500", Instant.parse("2026-12-12T02:00:00Z"), null),
                listing("ask", ListingType.FIXED_PRICE, ListingStatus.PASSED, null, "800", null, null));
        List<JsonNode> assessments = List.of(assessment("sold", 26, "very_good", "strong", "medium", "original_meiji", "limited", false),
                assessment("gone", 26, "good", "average", "medium", "later_meiji_printing", "limited", false),
                assessment("bid", 26, "very_good", "strong", "high", "original_meiji", "good", false),
                assessment("unsold", 26, "very_good", "strong", "high", "original_meiji", "good", false),
                assessment("ask", 26, "very_good", "strong", "medium", "original_meiji", "limited", true));
        List<PricePoint> history = List.of(point("bid", "600"), point("bid", "900"), point("unsold", "500"));

        ObservedComps observed = ObservedComps.build(listings, assessments, history, Set.of("https://example.com/curated"), CONFIG);

        assertEquals(List.of("ask", "gone", "sold", "bid"), observed.all().stream().map(Observation::listingId).toList());
        Observation bid = observed.all().get(3);
        assertEquals(ObservedComps.AUCTION_LAST_BID, bid.kind());
        assertEquals(LocalDate.of(2026, 12, 11), bid.observedOn());
        assertEquals(new BigDecimal("0.75"), bid.weight());
        Observation gone = observed.all().get(1);
        assertEquals(ObservedComps.DEALER_DELISTED, gone.kind());
        assertEquals(new BigDecimal("1000.00"), gone.normalizedCad());
        assertEquals(ObservedComps.DEALER_SOLD, observed.all().get(2).kind());
        Observation ask = observed.all().get(0);
        assertEquals(ObservedComps.LIVE_ASK, ask.kind());
        assertEquals(BigDecimal.ZERO, ask.weight());
        assertEquals("very_good strong margin present trimmed", ask.quality());
        assertEquals(new BigDecimal("1333.33"), ask.normalizedCad());
        assertEquals(List.of("ask", "gone", "bid"), observed.forDesign(26, listings.getFirst()).stream().map(Observation::listingId).toList());

        Path csv = dir.resolve("observed-comps.csv");
        observed.writeCsv(csv);
        List<String> lines = Files.readAllLines(csv);
        assertEquals(5, lines.size());
        assertTrue(lines.get(4).startsWith("26,auction_last_bid,2026-12-11,test,bid,900,"));
    }

    @Test
    void TC02_unreliableOrCuratedListings_build_leavesThemOut() {
        List<Listing> listings = List.of(
                listing("low", ListingType.FIXED_PRICE, ListingStatus.PASSED, null, "800", null, null),
                listing("repro", ListingType.FIXED_PRICE, ListingStatus.PASSED, null, "800", null, null),
                listing("blind", ListingType.FIXED_PRICE, ListingStatus.PASSED, null, "800", null, null),
                listing("poor", ListingType.FIXED_PRICE, ListingStatus.PASSED, null, "800", null, null),
                listing("lot", ListingType.FIXED_PRICE, ListingStatus.PASSED, null, "800", null, 3),
                listing("filtered", ListingType.FIXED_PRICE, ListingStatus.FILTERED_OUT, "noise: poster", "800", null, null),
                listing("curated", ListingType.FIXED_PRICE, ListingStatus.PASSED, null, "800", null, null));
        List<JsonNode> assessments = List.of(assessment("low", 26, "very_good", "strong", "low", "original_meiji", "good", false),
                assessment("repro", 26, "very_good", "strong", "high", "reproduction", "good", false),
                assessment("blind", 26, "very_good", "strong", "medium", "original_meiji", "insufficient", false),
                assessment("poor", 26, "poor", "strong", "medium", "original_meiji", "good", false),
                assessment("lot", 26, "very_good", "strong", "medium", "original_meiji", "good", false),
                assessment("filtered", 26, "very_good", "strong", "medium", "original_meiji", "good", false),
                assessment("curated", 26, "very_good", "strong", "medium", "original_meiji", "good", false));

        assertTrue(ObservedComps.build(listings, assessments, List.of(), Set.of("https://example.com/curated"), CONFIG).all().isEmpty());
    }

    private static Listing listing(String id, ListingType type, ListingStatus status, String reason, String priceCad,
                                   Instant endsAt, Integer lotSize) {
        return new Listing(id, "test", id, "https://example.com/" + id, "title", "", new BigDecimal(priceCad), "CAD",
                new BigDecimal(priceCad), type, endsAt, lotSize, null, Instant.parse("2026-12-01T15:00:00Z"), SEEN, status,
                reason, List.of(26), null, null, List.of(), false, null);
    }

    private static PricePoint point(String id, String price) {
        return new PricePoint(id, new BigDecimal(price), "CAD", SEEN);
    }

    private static JsonNode assessment(String id, int design, String condition, String impression, String confidence,
                                       String edition, String photos, boolean trimmed) {
        String flags = trimmed ? "[{\"type\":\"trimmed\",\"severity\":\"minor\",\"evidence\":\"x\",\"confidence\":\"medium\"}]" : "[]";
        try {
            return Json.MAPPER.readTree("""
                    {"listing_id":"%s","designs":[{"stevenson_number":%d,"match_confidence":"high"}],
                     "edition":{"assessment":"%s","publisher_margin":"present"},
                     "impression":{"quality":"%s","confidence":"medium"},
                     "condition":{"overall":"%s","photo_quality":"%s","flags":%s},
                     "confidence":"%s"}""".formatted(id, design, edition, impression, condition, photos, flags, confidence));
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }
}
