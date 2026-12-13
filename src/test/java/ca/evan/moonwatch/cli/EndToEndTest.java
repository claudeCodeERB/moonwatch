package ca.evan.moonwatch.cli;

import ca.evan.moonwatch.TestSupport;
import ca.evan.moonwatch.assessment.CandidateFolders;
import ca.evan.moonwatch.assessment.Preparer;
import ca.evan.moonwatch.config.Workspace;
import ca.evan.moonwatch.decision.DecideService;
import ca.evan.moonwatch.decision.DecisionRulesTest;
import ca.evan.moonwatch.filter.Ingestor;
import ca.evan.moonwatch.listing.JsonlStore;
import ca.evan.moonwatch.listing.Listing;
import ca.evan.moonwatch.listing.ListingStatus;
import ca.evan.moonwatch.notify.OutboxEmail;
import ca.evan.moonwatch.source.HaraShoboSource;
import ca.evan.moonwatch.source.RoninApiSource;
import ca.evan.moonwatch.util.Json;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EndToEndTest {

    @TempDir
    Path dir;

    @Test
    void TC01_recordedDealerPages_ingestPrepareDecide_alertsOnlyTheStrongDeal() throws Exception {
        Workspace workspace = TestSupport.workspace(dir);
        Files.writeString(workspace.config("moonwatch.yaml"),
                Files.readString(workspace.config("moonwatch.yaml")).replaceFirst("(?m)^  to: .*$", "  to: \"owner@example.com\""));
        Toolkit toolkit = TestSupport.toolkit(workspace, TestSupport.NOW, new TestSupport.Images());
        writeRaw(workspace, "harashobo", HaraShoboSource.parse(TestSupport.fixture("harashobo/search-tsuki-hyakushi.html"), workspace.source("harashobo")));
        writeRaw(workspace, "ronin", RoninApiSource.parse(TestSupport.fixture("ronin/items-search.json"), workspace.source("ronin")));

        Ingestor.Report report = new Ingestor(toolkit).ingest(false);
        List<String> prepared = new Preparer(toolkit).prepare();
        Path bon = workspace.work("candidates", CandidateFolders.folderName("harashobo:39335"));
        Path cliffs = workspace.work("candidates", CandidateFolders.folderName("ronin:JP-210505"));
        Json.MAPPER.writeValue(bon.resolve("assessment.json").toFile(), DecisionRulesTest.assessment("alert", "original_meiji", 1300, 1700));
        Json.MAPPER.writeValue(cliffs.resolve("assessment.json").toFile(), DecisionRulesTest.assessment("watch", "original_meiji", 900, 1100));
        DecideService.Result result = new DecideService(toolkit).decide();

        assertTrue(report.newCandidates >= 3);
        assertTrue(prepared.contains("harashobo:39335"));
        assertTrue(Files.exists(bon.resolve("context.md")));
        assertTrue(Files.readString(bon.resolve("context.md")).contains("Landed cost in CAD"));
        assertTrue(Files.list(bon.resolve("images")).findAny().isPresent());
        assertEquals(1, result.alerts.size());
        OutboxEmail email = Json.MAPPER.readValue(Path.of(result.alerts.getFirst()).toFile(), OutboxEmail.class);
        assertEquals("owner@example.com", email.to());
        assertEquals(List.of("harashobo:39335"), email.listingIds());
        assertTrue(email.subject().startsWith("[Moon] #61 Gojo Bridge Moon · CA$"));
        assertTrue(email.bodyText().contains("Ask the seller") || email.bodyText().contains("strong deal"));
        OutboxEmail.Attachment photo = email.attachments().getFirst();
        assertTrue(photo.inline() && photo.mimeType().startsWith("image/"));
        assertTrue(email.bodyHtml().contains("src=\"cid:att0\""));
        assertEquals(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(Path.of(photo.path())))),
                photo.sha256());
        List<Listing> listings = toolkit.listings();
        assertEquals(ListingStatus.ALERTED, status(listings, "harashobo:39335"));
        assertEquals(ListingStatus.WATCHED, status(listings, "ronin:JP-210505"));
        List<JsonNode> records = new JsonlStore<>(workspace.data("assessments.jsonl"), JsonNode.class).readAll();
        assertEquals(2, records.size());
        assertTrue(records.stream().allMatch(r -> r.has("deal_ratio") && r.has("landed_cost_cad")));
    }

    private static ListingStatus status(List<Listing> listings, String id) {
        return listings.stream().filter(l -> l.id().equals(id)).findFirst().orElseThrow().status();
    }

    private static void writeRaw(Workspace workspace, String code, Object listings) throws Exception {
        Path raw = workspace.work("raw", code);
        Files.createDirectories(raw);
        Json.MAPPER.writeValue(raw.resolve("listings.json").toFile(), listings);
    }
}
