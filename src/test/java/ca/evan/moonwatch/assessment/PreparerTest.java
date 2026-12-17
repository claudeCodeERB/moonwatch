package ca.evan.moonwatch.assessment;

import ca.evan.moonwatch.TestSupport;
import ca.evan.moonwatch.cli.Toolkit;
import ca.evan.moonwatch.config.Workspace;
import ca.evan.moonwatch.cost.FxRates;
import ca.evan.moonwatch.listing.Listing;
import ca.evan.moonwatch.listing.ListingStatus;
import ca.evan.moonwatch.listing.ListingType;
import ca.evan.moonwatch.source.Http;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PreparerTest {

    private static final String ORIGINAL = "v1|168917764071|0";
    private static final String REPRODUCTION = "v1|880179941113|0";

    @TempDir
    Path dir;

    @Test
    void TC01_ebayCandidates_prepare_skipsDeclaredReproductionAndWritesSellerDetailsReferencesAndEarlierVerdict() throws IOException {
        List<String> contexts = new ArrayList<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/identity/v1/oauth2/token", exchange -> respond(exchange, "{\"access_token\":\"t\"}"));
        server.createContext("/buy/browse/v1/item/", exchange -> {
            contexts.add(exchange.getRequestHeaders().getFirst("X-EBAY-C-ENDUSERCTX"));
            String path = exchange.getRequestURI().getRawPath();
            respond(exchange, TestSupport.fixture(path.contains("880179941113") ? "ebay/item-reproduction.json" : "ebay/item-original.json"));
        });
        server.start();
        try {
            Workspace workspace = TestSupport.workspace(dir);
            Files.createDirectories(workspace.reference("images"));
            Files.write(workspace.reference("images").resolve("28.jpg"), new byte[]{1, 2, 3});
            Files.createDirectories(workspace.reference("images").resolve("sheets"));
            Files.write(workspace.reference("images").resolve("sheets").resolve("28.jpg"), new byte[]{4, 5});
            Files.createDirectories(workspace.data("assessments.jsonl").getParent());
            Files.writeString(workspace.data("assessments.jsonl"), "{\"listing_id\":\"ebay:" + ORIGINAL + "\",\"edition\":{\"publisher_margin\":\"present\"},"
                    + "\"condition\":{\"flags\":[{\"type\":\"trimmed\",\"confidence\":\"low\",\"evidence\":\"right margin narrow\"}]}}\n");
            Path sources = workspace.config("sources.yaml");
            Files.writeString(sources, Files.readString(sources).replace("ship-to-country: \"CA\"",
                    "ship-to-country: \"CA\", base-url: \"http://127.0.0.1:" + server.getAddress().getPort() + "\""));
            Http http = new Http(HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).build(), "moonwatch-test", 0, 5,
                    System::currentTimeMillis);
            Toolkit toolkit = new Toolkit(workspace, Clock.fixed(TestSupport.NOW, ZoneOffset.UTC), http,
                    new TestSupport.Images()::bytes, () -> FxRates.parseValet(TestSupport.fixture("boc/observations.json")));
            toolkit.saveListings(List.of(candidate(ORIGINAL, "Yoshitoshi Chikubushima Moon", List.of(28)),
                    candidate(REPRODUCTION, "Yoshitoshi Fox Musashi Moon")));

            List<String> prepared = new Preparer(toolkit, Map.of("EBAY_CLIENT_ID", "id", "EBAY_CLIENT_SECRET", "secret")).prepare();

            assertEquals(List.of("ebay:" + ORIGINAL), prepared);
            Listing reproduction = toolkit.listings().stream().filter(l -> l.externalId().equals(REPRODUCTION)).findFirst().orElseThrow();
            assertEquals(ListingStatus.PASSED, reproduction.status());
            assertTrue(reproduction.filterReason().contains("Antique Reproduction"));
            Listing original = toolkit.listings().stream().filter(l -> l.externalId().equals(ORIGINAL)).findFirst().orElseThrow();
            assertEquals("JP", original.shipping().fromCountry());
            Path folder = workspace.work("candidates").resolve(Files.list(workspace.work("candidates")).findFirst().orElseThrow().getFileName());
            String context = Files.readString(folder.resolve("context.md"));
            assertTrue(context.contains("Seller's listing details") && context.contains("backing applied"));
            assertTrue(context.contains("seller's shipping quote"));
            assertTrue(context.contains("Reference images of the matched designs: reference-28.jpg, reference-28-sheet.jpg"));
            assertTrue(context.contains("- Trimmed: flagged, low confidence: right margin narrow"));
            assertArrayEquals(new byte[]{4, 5}, Files.readAllBytes(folder.resolve("reference-28-sheet.jpg")));
            assertTrue(context.contains("## Comp averages in CAD") && context.contains("Series baseline"));
            assertArrayEquals(new byte[]{1, 2, 3}, Files.readAllBytes(folder.resolve("reference-28.jpg")));
            assertTrue(contexts.stream().allMatch(c -> c.contains("country%3DCA")));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void TC02_watchedAndExpiredListings_requeue_queuesOnlyTheOpenOne() {
        Workspace workspace = TestSupport.workspace(dir);
        Toolkit toolkit = TestSupport.toolkit(workspace, TestSupport.NOW, new TestSupport.Images());
        toolkit.saveListings(List.of(candidate(ORIGINAL, "Chikubushima").withStatus(ListingStatus.WATCHED, "below threshold")
                .withNeedsAssessment(false), candidate(REPRODUCTION, "Fox").withStatus(ListingStatus.EXPIRED, null)));
        Preparer preparer = new Preparer(toolkit, Map.of());

        assertTrue(preparer.requeue("ebay:" + ORIGINAL));
        assertFalse(preparer.requeue("ebay:" + REPRODUCTION));
        Listing requeued = toolkit.listings().stream().filter(l -> l.externalId().equals(ORIGINAL)).findFirst().orElseThrow();
        assertEquals(ListingStatus.CANDIDATE, requeued.status());
        assertTrue(requeued.needsAssessment());
    }

    private static Listing candidate(String itemId, String title) {
        return candidate(itemId, title, List.of());
    }

    private static Listing candidate(String itemId, String title, List<Integer> designs) {
        return new Listing("ebay:" + itemId, "ebay", itemId, "https://www.ebay.com/itm/" + itemId.split("\\|")[1], title, "",
                new BigDecimal("300"), "USD", null, ListingType.FIXED_PRICE, null, null, null, TestSupport.NOW, TestSupport.NOW,
                ListingStatus.CANDIDATE, null, designs, null, null, List.of(), true, null);
    }

    private static void respond(HttpExchange exchange, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }
}
