package ca.evan.moonwatch.filter;

import ca.evan.moonwatch.TestSupport;
import ca.evan.moonwatch.cli.Toolkit;
import ca.evan.moonwatch.config.Workspace;
import ca.evan.moonwatch.listing.JsonlStore;
import ca.evan.moonwatch.listing.Listing;
import ca.evan.moonwatch.listing.ListingStatus;
import ca.evan.moonwatch.listing.ListingType;
import ca.evan.moonwatch.listing.PricePoint;
import ca.evan.moonwatch.listing.RawListing;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IngestorTest {

    @TempDir
    Path dir;
    private Workspace workspace;
    private TestSupport.Images images;

    @BeforeEach
    void setUp() {
        workspace = TestSupport.workspace(dir);
        images = new TestSupport.Images();
    }

    private static RawListing raw(String source, String id, String price, String image) {
        return new RawListing(source, id, "https://example.com/" + id, "Yoshitoshi Tsuki hyakushi: Moon of the pleasure quarters",
                "", new BigDecimal(price), "USD", ListingType.FIXED_PRICE, null, null, "seller", true, List.of(image));
    }

    private Toolkit toolkit(Duration later) {
        return TestSupport.toolkit(workspace, TestSupport.NOW.plus(later), images);
    }

    private Listing stored(Toolkit toolkit, String id) {
        return toolkit.listings().stream().filter(l -> l.id().equals(id)).findFirst().orElseThrow();
    }

    @Test
    void TC01_sameSourceSeenAgainWithNewPrice_apply_updatesPriceHistoryWithoutNewCandidate() {
        new Ingestor(toolkit(Duration.ZERO)).apply(List.of(raw("egenolf", "1", "900", "https://img/a.jpg")), Set.of("egenolf"), new Ingestor.Report());
        Toolkit later = toolkit(Duration.ofHours(5));
        Ingestor.Report report = new Ingestor.Report();

        new Ingestor(later).apply(List.of(raw("egenolf", "1", "850", "https://img/a.jpg")), Set.of("egenolf"), report);

        assertEquals(0, report.newCandidates);
        assertEquals(1, report.updated);
        assertEquals(new BigDecimal("850"), stored(later, "egenolf:1").price());
        assertEquals(2, new JsonlStore<>(workspace.data("price-history.jsonl"), PricePoint.class).readAll().size());
    }

    @Test
    void TC02_sameImageOnAnotherSource_apply_joinsGroupWithoutSecondAssessment() {
        images.same("https://img/ebay.jpg", "https://img/dealer.jpg");
        Toolkit first = toolkit(Duration.ZERO);
        new Ingestor(first).apply(List.of(raw("egenolf", "1", "900", "https://img/dealer.jpg")), Set.of(), new Ingestor.Report());
        List<Listing> listings = first.listings();
        first.saveListings(List.of(listings.getFirst().withStatus(ListingStatus.WATCHED, "assessed").withNeedsAssessment(false)));
        Toolkit second = toolkit(Duration.ofDays(30));

        new Ingestor(second).apply(List.of(raw("ebay", "77", "880", "https://img/ebay.jpg")), Set.of(), new Ingestor.Report());

        Listing duplicate = stored(second, "ebay:77");
        assertEquals("egenolf:1", duplicate.duplicateGroup());
        assertFalse(duplicate.needsAssessment());
        assertEquals(ListingStatus.WATCHED, duplicate.status());
    }

    @Test
    void TC03_watchedListingDrops20Percent_apply_queuesReassessment() {
        Toolkit first = toolkit(Duration.ZERO);
        new Ingestor(first).apply(List.of(raw("egenolf", "1", "1000", "https://img/a.jpg")), Set.of(), new Ingestor.Report());
        first.saveListings(List.of(first.listings().getFirst().withStatus(ListingStatus.WATCHED, "assessed").withNeedsAssessment(false)));
        Toolkit later = toolkit(Duration.ofDays(2));

        new Ingestor(later).apply(List.of(raw("egenolf", "1", "800", "https://img/a.jpg")), Set.of(), new Ingestor.Report());

        Listing listing = stored(later, "egenolf:1");
        assertEquals(ListingStatus.CANDIDATE, listing.status());
        assertTrue(listing.needsAssessment());
    }

    @Test
    void TC04_alertFromUnknownSender_ingest_copiesEmailToUnparsed() throws Exception {
        Path alerts = workspace.work("inbox", "alerts");
        Files.createDirectories(alerts);
        Files.writeString(alerts.resolve("18c0unk0004.json"), TestSupport.fixture("email/unknown-sender-sample.json"));
        Files.writeString(alerts.resolve("18c0ebay0001.json"), TestSupport.fixture("email/ebay-alert-sample.json"));

        Ingestor.Report report = new Ingestor(toolkit(Duration.ZERO)).ingest(false);

        assertEquals(1, report.unparsed.size());
        assertTrue(Files.exists(workspace.work("inbox", "unparsed", "18c0unk0004.json")));
        assertEquals(1, report.newCandidates);
        assertEquals(1, report.filtered);
    }
}
