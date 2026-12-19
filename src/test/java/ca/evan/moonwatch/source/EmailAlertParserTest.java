package ca.evan.moonwatch.source;

import ca.evan.moonwatch.TestSupport;
import ca.evan.moonwatch.listing.ListingType;
import ca.evan.moonwatch.listing.RawListing;
import ca.evan.moonwatch.util.Json;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EmailAlertParserTest {

    private static AlertEmail email(String fixture) throws Exception {
        return Json.MAPPER.readValue(TestSupport.fixture(fixture), AlertEmail.class);
    }

    private static List<RawListing> parse(AlertEmail email) {
        return EmailAlertParser.defaults().stream().filter(p -> p.handles(email)).findFirst().orElseThrow().parse(email);
    }

    @Test
    void TC01_ebayHtmlAlert_parse_returnsOneListingPerItemWithCurrencyAndBids() throws Exception {
        List<RawListing> listings = parse(email("email/ebay-alert-sample.json"));

        assertEquals(2, listings.size());
        RawListing gojo = listings.getFirst();
        assertEquals("146123456789", gojo.externalId());
        assertEquals("Yoshitoshi Tsuki Hyakushi Gojo Bridge Moon original woodblock 1888", gojo.title());
        assertEquals(new BigDecimal("425.00"), gojo.price());
        assertEquals("USD", gojo.currency());
        assertEquals(ListingType.AUCTION, gojo.listingType());
        assertEquals("https://i.ebayimg.com/images/g/abc/s-l500.jpg", gojo.imageUrls().getFirst());
        assertEquals("CAD", listings.get(1).currency());
    }

    @Test
    void TC02_liveAuctioneersTextAlert_parse_usesLineAboveLinkAsTitle() throws Exception {
        List<RawListing> listings = parse(email("email/liveauctioneers-alert-sample.json"));

        assertEquals(1, listings.size());
        RawListing lot = listings.getFirst();
        assertEquals("198765432", lot.externalId());
        assertTrue(lot.title().contains("Moon of the Pleasure Quarters"));
        assertEquals(new BigDecimal("800"), lot.price());
        assertEquals(ListingType.AUCTION, lot.listingType());
    }

    @Test
    void TC03_invaluableAlert_parse_readsEuroEstimate() throws Exception {
        RawListing lot = parse(email("email/invaluable-alert-sample.json")).getFirst();

        assertEquals("yoshitoshi-tsuki-hyakushi-two-prints-123-c-a1b2c3d4e5", lot.externalId());
        assertEquals("EUR", lot.currency());
        assertEquals(new BigDecimal("600"), lot.price());
    }

    @Test
    void TC04_buyeeSavedSearchEmail_parse_readsYenPriceOriginalImageAndApproximateEnd() throws Exception {
        List<RawListing> listings = parse(email("email/buyee-alert-sample.json"));

        assertEquals(2, listings.size());
        RawListing dragon = listings.getFirst();
        assertEquals("buyee-alerts:s1253107983", dragon.id());
        assertEquals("https://buyee.jp/item/yahoo/auction/s1253107983", dragon.url());
        assertTrue(dragon.title().contains("史家村月夜"));
        assertEquals(new BigDecimal("385000"), dragon.price());
        assertEquals("JPY", dragon.currency());
        assertEquals(ListingType.AUCTION, dragon.listingType());
        assertEquals(Instant.parse("2026-12-22T22:28:01Z"), dragon.auctionEndsAt());
        assertEquals("https://auctions.c.yimg.jp/images.auctions.yahoo.co.jp/image/dr000/auc0211/user/abc/i-img829x1200-17951649193232em2ejl38.jpg",
                dragon.imageUrls().getFirst());
        assertEquals(Instant.parse("2026-12-17T03:28:01Z"), listings.get(1).auctionEndsAt());
        assertTrue(listings.get(1).description().contains("2 bid(s)"));
    }

    @Test
    void TC05_liveAuctioneersAlertWithTrackedLinks_parse_decodesItemsAndIgnoresBidButtons() throws Exception {
        List<RawListing> listings = parse(email("email/liveauctioneers-tracked-alert-sample.json"));

        assertEquals(2, listings.size());
        RawListing first = listings.getFirst();
        assertEquals("249974258", first.externalId());
        assertEquals("Tsukioka Yoshitoshi - Hakamadare Yasusuke and Kido...", first.title());
        assertEquals(new BigDecimal("100"), first.price());
        assertEquals("https://p1.liveauctioneers.com/306/441805/249974258_1_x.jpg", first.imageUrls().getFirst());
        assertEquals(new BigDecimal("1250"), listings.get(1).price());
    }

    @Test
    void TC06_invaluableAlertWithTrackedLinks_parse_readsLotUrlFromTitleSaleDayAndLeavesPlaceholderEstimateOut() throws Exception {
        List<RawListing> listings = parse(email("email/invaluable-tracked-alert-sample.json"));

        assertEquals(2, listings.size());
        RawListing lot = listings.getFirst();
        assertEquals("Tsukioka-Yoshitoshi-1839-1892-Tsunenobu-and-t-9795-c-2B439A8C96", lot.externalId());
        assertEquals("https://www.invaluable.com/auction-lot/Tsukioka-Yoshitoshi-1839-1892-Tsunenobu-and-t-9795-c-2B439A8C96",
                lot.url());
        assertEquals("Tsukioka Yoshitoshi 1839 1892 Tsunenobu and t...", lot.title());
        assertEquals(null, lot.price());
        assertEquals(Instant.parse("2026-12-20T04:59:00Z"), lot.auctionEndsAt());
        assertTrue(lot.description().contains("Clars Auctions"));
        assertEquals("https://image.invaluable.com/housePhotos/clars/71/824071/H0054-L3delf8rkUgt6n.jpg", lot.imageUrls().getFirst());
    }

    @Test
    void TC07_alertForwardedThroughRelayAlias_parse_recognizesInvaluableByItsLotLinks() throws Exception {
        AlertEmail sent = email("email/invaluable-tracked-alert-sample.json");
        AlertEmail relayed = new AlertEmail(sent.id(), "relay-alias@example-relay.com", sent.subject(), sent.date(), sent.body());

        List<RawListing> listings = parse(relayed);

        assertEquals(2, listings.size());
        assertEquals("invaluable-alerts", listings.getFirst().source());
    }
}
