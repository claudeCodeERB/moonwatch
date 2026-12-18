package ca.evan.moonwatch.filter;

import ca.evan.moonwatch.config.AppConfig;
import ca.evan.moonwatch.config.Workspace;
import ca.evan.moonwatch.listing.ListingType;
import ca.evan.moonwatch.listing.RawListing;
import ca.evan.moonwatch.reference.ReferenceData;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ListingFilterTest {

    private static ListingFilter filter;
    private static DesignMatcher matcher;

    @BeforeAll
    static void setUp() {
        Workspace workspace = Workspace.at(Path.of("."));
        AppConfig config = workspace.appConfig();
        matcher = new DesignMatcher(ReferenceData.load(workspace).designs());
        filter = new ListingFilter(config.relevanceTerms(), config.noiseTerms(), config.filter().maxPriceCad(), matcher);
    }

    private static RawListing listing(String title, String description, boolean available) {
        return new RawListing("test", "1", "https://example.com/1", title, description, new BigDecimal("500"), "USD",
                ListingType.FIXED_PRICE, null, null, "seller", available, List.of());
    }

    @Test
    void TC01_seriesTitleWithDesign_evaluate_passesWithMatchedDesign() {
        ListingFilter.Result result = filter.evaluate(listing("Yoshitoshi 芳年: Gojo Bridge Moon (Yoshitsune) 五条橋の月", "", true), new BigDecimal("700"), false);

        assertTrue(result.passed());
        assertEquals(List.of(61), result.designs());
    }

    @Test
    void TC02_titleContainsPostcard_evaluate_returnsNoiseRejection() {
        ListingFilter.Result result = filter.evaluate(listing("Yoshitoshi 100 Aspects of the Moon postcard set", "", true), BigDecimal.TEN, false);

        assertFalse(result.passed());
        assertEquals("noise: postcard", result.reason());
    }

    @Test
    void TC03_yoshitoshiOutsideSeries_evaluate_returnsRelevanceRejection() {
        ListingFilter.Result result = filter.evaluate(listing("Yoshitoshi: Hin shosei - A Poor Student", "", true), BigDecimal.TEN, false);

        assertFalse(result.passed());
        assertTrue(result.reason().startsWith("relevance"));
    }

    @Test
    void TC04_priceAboveCeiling_evaluate_returnsPriceRejection() {
        ListingFilter.Result result = filter.evaluate(listing("Tsuki hyakushi: Moon of the pleasure quarters", "", true), new BigDecimal("9000"), false);

        assertFalse(result.passed());
        assertTrue(result.reason().startsWith("price"));
    }

    @Test
    void TC05_soldListing_evaluate_returnsNotAvailable() {
        ListingFilter.Result result = filter.evaluate(listing("Tsuki hyakushi: Moon of the pleasure quarters", "", false), BigDecimal.TEN, false);

        assertFalse(result.passed());
        assertTrue(result.reason().startsWith("not available"));
    }

    @Test
    void TC06_dealerTitleVariants_match_resolveRomajiAliasAndNumber() {
        assertEquals(List.of(92), matcher.match("Yoshitoshi: Sarugaku Moon"));
        assertEquals(List.of(5), matcher.match("Tsukioka Yoshitoshi no. 5, Full Moon on the Tatami Mats"));
        assertTrue(matcher.match("#84 - Cloth-beating Moon").contains(84));
        assertTrue(matcher.match("A Poor Student").isEmpty());
    }

    @Test
    void TC07_semicolonAndJapaneseAliases_match_resolveEachAlias() {
        assertEquals(List.of(60), matcher.match("Yoshitoshi woodblock: The Bamboo Cutter"));
        assertEquals(List.of(26), matcher.match("月岡芳年「月百姿 つきのかけら 呉剛」明治19年"));
    }

    @Test
    void TC08_singleWordAliasWithoutMoonWord_match_resolvesAliasButNotTitleWords() {
        assertEquals(List.of(14), matcher.match("Yoshitoshi 1839-1892, Tsunenobu and the demon"));
        assertEquals(List.of(), matcher.match("Yoshitoshi woodblock Kinuta"));
    }
}
