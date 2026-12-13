package ca.evan.moonwatch.source;

import ca.evan.moonwatch.TestSupport;
import ca.evan.moonwatch.listing.ListingType;
import ca.evan.moonwatch.listing.RawListing;
import ca.evan.moonwatch.util.Json;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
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
}
