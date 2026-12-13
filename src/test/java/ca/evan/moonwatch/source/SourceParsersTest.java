package ca.evan.moonwatch.source;

import ca.evan.moonwatch.TestSupport;
import ca.evan.moonwatch.config.SourceConfig;
import ca.evan.moonwatch.config.Workspace;
import ca.evan.moonwatch.listing.ListingType;
import ca.evan.moonwatch.listing.RawListing;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.nio.charset.Charset;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SourceParsersTest {

    private static Workspace workspace;

    @BeforeAll
    static void loadConfig() {
        workspace = Workspace.at(Path.of("."));
    }

    private static SourceConfig source(String code) {
        return workspace.source(code);
    }

    private static RawListing find(List<RawListing> listings, String titlePart) {
        return listings.stream().filter(l -> l.title().contains(titlePart)).findFirst()
                .orElseThrow(() -> new AssertionError("no listing containing " + titlePart));
    }

    @Test
    void TC01_egenolfProductsJson_parseShopify_returnsPricedListingsWithAvailability() {
        List<RawListing> listings = ShopifyStoreSource.parse(TestSupport.fixture("shopify/egenolf-products.json"), source("egenolf"));

        RawListing monkey = find(listings, "Monkey-music Moon");
        assertEquals(new BigDecimal("900.00"), monkey.price());
        assertEquals("USD", monkey.currency());
        assertFalse(monkey.available());
        assertTrue(monkey.url().startsWith("https://egenolfgallery.com/products/"));
        assertTrue(monkey.imageUrls().getFirst().startsWith("https://cdn.shopify.com/"));
        assertTrue(listings.stream().anyMatch(RawListing::available));
    }

    @Test
    void TC02_truncatedJson_parseShopify_throwsIllegalArgument() {
        assertThrows(IllegalArgumentException.class, () -> ShopifyStoreSource.parse("{\"products\": [", source("mie")));
    }

    @Test
    void TC03_roninItemSearch_parseRonin_marksOnlyInStockAvailableAndPrefixesArtist() {
        List<RawListing> listings = RoninApiSource.parse(TestSupport.fixture("ronin/items-search.json"), source("ronin"));

        RawListing redCliffs = find(listings, "Moon of the Red Cliffs");
        assertEquals("Yoshitoshi: Moon of the Red Cliffs", redCliffs.title());
        assertEquals(new BigDecimal("980.0"), redCliffs.price());
        assertTrue(redCliffs.available());
        assertTrue(redCliffs.imageUrls().getFirst().contains("/Inventory_Images/"));
        assertEquals(6, listings.stream().filter(RawListing::available).count());
    }

    @Test
    void TC04_shiftJisArtistAndDetailPage_parseShukado_readsSeriesPriceSoldAndCondition() {
        String html = TestSupport.fixture("shukado/artist-yoshitoshi.html", Charset.forName("Shift_JIS"));

        List<RawListing> listings = ShukadoSource.parse(html, source("shukado"));

        RawListing yugao = find(listings, "Yugao chapter");
        assertEquals("A1-101-230", yugao.externalId());
        assertEquals("One hundred Aspects of the Moon", yugao.description());
        assertFalse(yugao.available());
        RawListing amused = listings.stream().filter(l -> l.externalId().equals("A1-101-226")).findFirst().orElseThrow();
        assertEquals(new BigDecimal("557.67"), amused.price());
        assertTrue(amused.available());
        assertTrue(amused.imageUrls().getFirst().endsWith("_800.jpg"));
        String detail = TestSupport.fixture("shukado/detail-A1-101-144-03.html", Charset.forName("Shift_JIS"));
        RawListing jogan = ShukadoSource.withDetail(detail, find(listings, "Jogan"));
        assertTrue(jogan.description().contains("Foxing"));
        assertTrue(jogan.description().contains("Date 1888"));
    }

    @Test
    void TC05_artistInventoryPage_parseScholten_givesDistinctIdsAndPrices() {
        List<RawListing> listings = ScholtenSource.parse(TestSupport.fixture("scholten/thumbs-yoshitoshi.html"), source("scholten"));

        assertTrue(listings.size() > 20);
        assertEquals(listings.size(), listings.stream().map(RawListing::externalId).distinct().count());
        RawListing plum = find(listings, "Plum, Nishinotoin Shigeko");
        assertEquals("1851", plum.externalId());
        assertEquals(new BigDecimal("1100"), plum.price());
        assertTrue(plum.title().startsWith("Tsukioka Yoshitoshi"));
    }

    @Test
    void TC06_keywordSearchAndDetailPage_parseHaraShobo_readsYenPricesSoldAndCondition() {
        List<RawListing> listings = HaraShoboSource.parse(TestSupport.fixture("harashobo/search-tsuki-hyakushi.html"), source("harashobo"));

        RawListing bon = find(listings, "Bon festival moon");
        assertEquals("39335", bon.externalId());
        assertEquals(new BigDecimal("80000"), bon.price());
        assertEquals("JPY", bon.currency());
        assertTrue(bon.available());
        assertFalse(find(listings, "Sesonji no tsuki").available());
        RawListing detailed = HaraShoboSource.withDetail(TestSupport.fixture("harashobo/detail-39335.html"), bon);
        assertTrue(detailed.description().contains("trace of removed backing"));
        assertEquals("https://www.harashobo.com/i_item/2025/05/16123.jpg", detailed.imageUrls().getFirst());
    }

    @Test
    void TC07_searchAndItemPage_parseArtsAndDesigns_mergesDetailPriceAndComment() {
        List<RawListing> summaries = ArtsAndDesignsSource.parseList(TestSupport.fixture("artsanddesigns/search-yoshitoshi.html"), source("artsanddesigns"));
        RawListing summary = find(summaries, "#58 - Poem by Gen-I");

        RawListing detail = ArtsAndDesignsSource.parseDetail(TestSupport.fixture("artsanddesigns/view.html"), summary);

        assertEquals("c301-n6", detail.externalId());
        assertEquals(new BigDecimal("450"), detail.price());
        assertTrue(detail.description().contains("unbacked, untrimmed"));
        assertTrue(detail.description().contains("100 Aspects of the Moon"));
        assertTrue(detail.imageUrls().getFirst().endsWith("/images/nov26/prints/06.jpg"));
    }

    @Test
    void TC08_wordpressFeed_parseRss_readsPoundPriceAndAvailableCategory() {
        List<RawListing> listings = RssSource.parse(TestSupport.fixture("kruml/feed.xml"), source("kruml"));

        RawListing yoshitoshi = find(listings, "Tsukioka YOSHITOSHI");
        assertTrue(yoshitoshi.available());
        assertEquals("GBP", yoshitoshi.currency());
        assertTrue(yoshitoshi.description().contains("Essays by Yoshitoshi"));
        assertTrue(yoshitoshi.imageUrls().stream().anyMatch(u -> u.contains("/wp-content/uploads/")));
        assertTrue(listings.stream().anyMatch(l -> l.price() != null));
    }

    @Test
    void TC09_htmlInsteadOfFeed_parseRss_throwsIllegalArgument() {
        assertThrows(IllegalArgumentException.class, () -> RssSource.parse("<html><body>Maintenance</body></html>", source("kruml")));
    }

    @Test
    void TC10_unexpectedMarkup_parseHtmlDealers_returnNoListings() {
        String page = "<html><body><p>We are updating our inventory.</p></body></html>";

        assertTrue(ShukadoSource.parse(page, source("shukado")).isEmpty());
        assertTrue(ScholtenSource.parse(page, source("scholten")).isEmpty());
        assertTrue(HaraShoboSource.parse(page, source("harashobo")).isEmpty());
        assertTrue(ArtsAndDesignsSource.parseList(page, source("artsanddesigns")).isEmpty());
    }

    @Test
    void TC11_browseApiSample_parseEbay_readsAuctionBidAndEndTime() {
        List<RawListing> listings = EbayBrowseSource.parse(TestSupport.fixture("ebay/search-sample.json"), source("ebay"));

        RawListing gojo = find(listings, "Gojo Bridge Moon");
        assertEquals(ListingType.AUCTION, gojo.listingType());
        assertEquals(new BigDecimal("425.00"), gojo.price());
        assertEquals(Instant.parse("2026-12-14T02:00:00Z"), gojo.auctionEndsAt());
        assertEquals(2, gojo.imageUrls().size());
        assertTrue(gojo.description().contains("Location: JP"));
    }

    @Test
    void TC13_browseApiSampleWithSellers_parseEbay_keepsItemReferenceWithoutSellerUsername() {
        List<RawListing> listings = EbayBrowseSource.parse(TestSupport.fixture("ebay/search-sample.json"), source("ebay"));

        RawListing gojo = find(listings, "Gojo Bridge Moon");
        assertEquals("v1|146123456789|0", gojo.externalId());
        assertEquals("https://www.ebay.com/itm/146123456789", gojo.url());
        assertTrue(listings.stream().allMatch(l -> l.seller() == null));
    }

    @Test
    void TC14_recordedBrowseResponse_parseEbay_skipsBooksAndReturnsFullSizePhotosAndCleanItemUrls() {
        List<RawListing> listings = EbayBrowseSource.parse(TestSupport.fixture("ebay/search-live.json"), source("ebay"));

        assertEquals(2, listings.size());
        assertTrue(listings.stream().noneMatch(l -> l.title().contains("Book")));
        assertTrue(listings.stream().flatMap(l -> l.imageUrls().stream()).allMatch(u -> u.endsWith("/s-l1600.jpg")));
        assertTrue(listings.stream().allMatch(l -> l.url().matches("https://www\\.ebay\\.com/itm/\\d+")));
    }

    @Test
    void TC15_canadaSearchResponse_parseEbay_readsItemCountryAndShippingQuote() {
        List<RawListing> listings = EbayBrowseSource.parse(TestSupport.fixture("ebay/search-ca.json"), source("ebay"));

        assertEquals(2, listings.size());
        assertTrue(listings.stream().allMatch(l -> l.shipping().fromCountry().equals("JP")
                && l.shipping().cost().compareTo(BigDecimal.ZERO) == 0 && l.shipping().currency().equals("USD")));
    }

    @Test
    void TC16_recordedItemResponses_parseDetails_readsSellerDetailsAndDeclaredReproduction() {
        ItemDetails original = EbayBrowseSource.parseDetails(TestSupport.fixture("ebay/item-original.json"));
        ItemDetails reproduction = EbayBrowseSource.parseDetails(TestSupport.fixture("ebay/item-reproduction.json"));

        assertEquals("Original", original.specifics().get("Original/Reproduction"));
        assertTrue(original.declaredReproduction().isEmpty());
        assertEquals("Returns accepted within 30 calendar days, buyer pays return shipping", original.returns());
        assertTrue(original.description().contains("backing applied"));
        assertEquals(new BigDecimal("35.00"), original.shipping().cost());
        assertEquals("Original/Reproduction: Antique Reproduction", reproduction.declaredReproduction().orElseThrow());
    }

    @Test
    void TC12_errorBody_parseEbay_throwsIllegalArgument() {
        assertThrows(IllegalArgumentException.class, () -> EbayBrowseSource.parse("<html>502</html>", source("ebay")));
    }
}
