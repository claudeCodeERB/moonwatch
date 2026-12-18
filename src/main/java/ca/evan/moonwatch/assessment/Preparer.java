package ca.evan.moonwatch.assessment;

import ca.evan.moonwatch.cli.Toolkit;
import ca.evan.moonwatch.config.AppConfig;
import ca.evan.moonwatch.config.SourceConfig;
import ca.evan.moonwatch.cost.LandedCost;
import ca.evan.moonwatch.cost.LandedCostCalculator;
import ca.evan.moonwatch.listing.JsonlStore;
import ca.evan.moonwatch.listing.Listing;
import ca.evan.moonwatch.listing.ListingStatus;
import ca.evan.moonwatch.listing.RunLogEntry;
import ca.evan.moonwatch.listing.RunState;
import ca.evan.moonwatch.listing.Shipping;
import ca.evan.moonwatch.notify.Feedback;
import ca.evan.moonwatch.reference.Comp;
import ca.evan.moonwatch.reference.Design;
import ca.evan.moonwatch.reference.ReferenceData;
import ca.evan.moonwatch.source.BuyeeAlertParser;
import ca.evan.moonwatch.source.EbayBrowseSource;
import ca.evan.moonwatch.source.ItemDetails;
import ca.evan.moonwatch.util.Json;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import com.fasterxml.jackson.databind.JsonNode;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;
import javax.imageio.ImageIO;

public class Preparer {

    private final Toolkit toolkit;
    private final AppConfig config;
    private final Map<String, EbayBrowseSource> detailSources = new LinkedHashMap<>();
    private ObservedComps observedComps;
    private Map<String, JsonNode> assessmentsByListing;

    public Preparer(Toolkit toolkit) {
        this(toolkit, System.getenv());
    }

    public Preparer(Toolkit toolkit, Map<String, String> env) {
        this.toolkit = toolkit;
        this.config = toolkit.config();
        if (toolkit.http() != null) {
            for (SourceConfig source : toolkit.workspace().sources()) {
                if (source.enabled() && source.adapter().equals("ebay-browse")) {
                    detailSources.put(source.code(), new EbayBrowseSource(source, toolkit.http(), config.searchTerms(), env));
                }
            }
        }
    }

    public List<String> prepare() {
        return prepare(null);
    }

    public List<String> prepare(String onlySource) {
        List<Listing> all = new ArrayList<>(toolkit.listings());
        int prescreened = prescreen(all);
        List<Listing> pending = all.stream()
                .filter(l -> l.status() == ListingStatus.CANDIDATE && l.needsAssessment())
                .filter(l -> onlySource == null || l.source().equals(onlySource))
                .sorted(Comparator.comparing((Listing l) -> l.auctionEndsAt() == null ? Instant.MAX : l.auctionEndsAt())
                        .thenComparing(Listing::firstSeenAt).thenComparing(Listing::id))
                .toList();
        int allowed = Math.min(config.analysis().maxPerRun(), Math.max(0, config.analysis().maxPerDay() - analysesToday()));
        List<String> prepared = new ArrayList<>();
        Map<String, Listing> updated = new LinkedHashMap<>();
        int declaredReproductions = 0;
        for (Listing listing : pending) {
            if (prepared.size() >= allowed) {
                break;
            }
            Optional<ItemDetails> details = details(listing);
            Optional<String> reproduction = details.flatMap(ItemDetails::declaredReproduction);
            if (reproduction.isPresent()) {
                updated.put(listing.id(), listing.withStatus(ListingStatus.PASSED,
                        "seller declares a reproduction (" + reproduction.get() + ")").withNeedsAssessment(false));
                declaredReproductions++;
                continue;
            }
            Listing ready = details.map(ItemDetails::shipping).map(listing::withShipping).orElse(listing);
            if (ready != listing) {
                updated.put(ready.id(), ready);
            }
            writeFolder(ready, details.orElse(null));
            prepared.add(ready.id());
        }
        if (!updated.isEmpty()) {
            all.replaceAll(l -> updated.getOrDefault(l.id(), l));
            toolkit.saveListings(all);
        }
        RunState state = toolkit.runState();
        state.add("prepared", prepared.size())
                .add("waiting_for_cap", pending.size() - prepared.size() - declaredReproductions)
                .add("prescreened_out", prescreened).add("declared_reproductions", declaredReproductions);
        toolkit.save(state);
        return prepared;
    }

    public boolean requeue(String listingId) {
        List<Listing> all = new ArrayList<>(toolkit.listings());
        for (int i = 0; i < all.size(); i++) {
            Listing listing = all.get(i);
            if (listing.id().equals(listingId) && listing.status().isOpen()) {
                all.set(i, listing.withStatus(ListingStatus.CANDIDATE, null).withNeedsAssessment(true));
                toolkit.saveListings(all);
                return true;
            }
        }
        return false;
    }

    int prescreen(List<Listing> listings) {
        int count = 0;
        for (int i = 0; i < listings.size(); i++) {
            Listing listing = listings.get(i);
            if (listing.status() != ListingStatus.CANDIDATE || !listing.needsAssessment() || listing.matchedDesigns().isEmpty()) {
                continue;
            }
            LandedCost cost = landedCost(toolkit, listing, sourceFor(listing.source()));
            BigDecimal ceiling = topCompsCad(listing);
            if (cost != null && ceiling != null && cost.totalCad().compareTo(ceiling) > 0) {
                listings.set(i, listing.withStatus(ListingStatus.PASSED, "prescreen: landed CA$" + cost.totalCad().toPlainString()
                        + " is above the highest comp CA$" + ceiling.toPlainString()).withNeedsAssessment(false));
                count++;
            }
        }
        if (count > 0) {
            toolkit.saveListings(listings);
        }
        return count;
    }

    private BigDecimal topCompsCad(Listing listing) {
        BigDecimal total = BigDecimal.ZERO;
        for (int design : listing.matchedDesigns()) {
            List<BigDecimal> prices = new ArrayList<>();
            for (Comp comp : compsFor(toolkit.reference(), design, listing)) {
                try {
                    prices.add(toolkit.fx().toCad(comp.price(), comp.currency()));
                } catch (IllegalArgumentException ignored) {
                    continue;
                }
            }
            if (prices.isEmpty() || prices.size() < config.analysis().prescreenMinComps()) {
                return null;
            }
            total = total.add(prices.stream().max(BigDecimal::compareTo).orElseThrow());
        }
        return total;
    }

    public int analysesToday() {
        LocalDate today = LocalDate.ofInstant(toolkit.now(), config.zoneId());
        int used = new JsonlStore<>(toolkit.workspace().data("run-log.jsonl"), RunLogEntry.class).readAll().stream()
                .filter(e -> e.startedAt() != null && LocalDate.ofInstant(e.startedAt(), config.zoneId()).equals(today))
                .mapToInt(RunLogEntry::analysesUsed).sum();
        return used + toolkit.runState().counts.getOrDefault("prepared", 0);
    }

    private Optional<ItemDetails> details(Listing listing) {
        EbayBrowseSource source = detailSources.get(listing.source());
        if (source == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(source.details(listing.externalId()));
        } catch (RuntimeException e) {
            return Optional.empty();
        }
    }

    private void writeFolder(Listing listing, ItemDetails details) {
        Path dir = toolkit.workspace().work("candidates", CandidateFolders.folderName(listing.id()));
        SourceConfig source = sourceFor(listing.source());
        LandedCost cost = landedCost(toolkit, listing, source);
        try {
            Files.createDirectories(dir.resolve("images"));
            Map<String, Object> json = new LinkedHashMap<>();
            json.put("listing", listing);
            json.put("source_name", source == null ? listing.source() : source.name());
            json.put("trust_tier", source == null ? 3 : source.tier());
            json.put("seller_country", listing.shipping() != null && listing.shipping().fromCountry() != null
                    ? listing.shipping().fromCountry() : source == null ? null : source.country());
            json.put("landed_cost", cost);
            Json.MAPPER.writerWithDefaultPrettyPrinter().writeValue(dir.resolve("listing.json").toFile(), json);
            List<String> images = downloadImages(listing, dir.resolve("images"));
            List<String> references = copyReferenceImages(listing, dir);
            Files.writeString(dir.resolve("context.md"), context(listing, source, cost, images, references, details));
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot prepare " + listing.id(), e);
        }
    }

    private List<String> copyReferenceImages(Listing listing, Path dir) throws IOException {
        List<String> copied = new ArrayList<>();
        for (int design : listing.matchedDesigns()) {
            Path image = toolkit.workspace().reference("images").resolve("%02d.jpg".formatted(design));
            if (Files.isRegularFile(image)) {
                String name = "reference-%02d.jpg".formatted(design);
                Files.copy(image, dir.resolve(name), StandardCopyOption.REPLACE_EXISTING);
                copied.add(name);
            }
            Path sheet = toolkit.workspace().reference("images").resolve("sheets").resolve("%02d.jpg".formatted(design));
            if (Files.isRegularFile(sheet)) {
                String name = "reference-%02d-sheet.jpg".formatted(design);
                Files.copy(sheet, dir.resolve(name), StandardCopyOption.REPLACE_EXISTING);
                copied.add(name);
            }
        }
        return copied;
    }

    public static LandedCost landedCost(Toolkit toolkit, Listing listing, SourceConfig source) {
        return listing.price() == null ? null : landedCostAt(toolkit, listing, source, listing.price());
    }

    public static LandedCost landedCostAt(Toolkit toolkit, Listing listing, SourceConfig source, BigDecimal price) {
        LandedCostCalculator calculator = new LandedCostCalculator(toolkit.config().cost(), toolkit.fx());
        Shipping shipping = listing.shipping();
        String country = shipping != null && shipping.fromCountry() != null ? shipping.fromCountry()
                : source == null ? null : source.country();
        BigDecimal fixedFees = source == null ? BigDecimal.ZERO
                : toolkit.fx().toCad(new BigDecimal(source.setting("fixed-fees", "0")), source.currency());
        return calculator.calculate(price, listing.currency(),
                source == null ? BigDecimal.ZERO : source.buyersPremiumPct(), country, shipping, fixedFees);
    }

    private SourceConfig sourceFor(String code) {
        return toolkit.workspace().sources().stream().filter(s -> s.code().equals(code)).findFirst().orElse(null);
    }

    private List<String> downloadImages(Listing listing, Path dir) {
        List<String> saved = new ArrayList<>();
        int index = 1;
        for (String url : listing.imageUrls()) {
            if (saved.size() >= config.analysis().maxImages()) {
                break;
            }
            try {
                byte[] bytes = toolkit.downloader().download(BuyeeAlertParser.originalImage(url));
                Path target = dir.resolve("%02d.jpg".formatted(index));
                if (!writeScaled(bytes, target)) {
                    String ext = url.replaceAll("\\?.*", "").replaceAll(".*\\.([A-Za-z]{3,4})$", "$1").toLowerCase();
                    target = dir.resolve("%02d.%s".formatted(index, ext.length() <= 4 ? ext : "img"));
                    Files.write(target, bytes);
                }
                saved.add(target.getFileName().toString());
                index++;
            } catch (IOException | RuntimeException e) {
                saved.add("(failed: " + url + " " + e.getMessage() + ")");
            }
        }
        return saved;
    }

    private boolean writeScaled(byte[] bytes, Path target) throws IOException {
        BufferedImage image = ImageIO.read(new ByteArrayInputStream(bytes));
        if (image == null) {
            return false;
        }
        int edge = config.analysis().imageLongEdge();
        double scale = Math.min(1.0, (double) edge / Math.max(image.getWidth(), image.getHeight()));
        int w = Math.max(1, (int) Math.round(image.getWidth() * scale));
        int h = Math.max(1, (int) Math.round(image.getHeight() * scale));
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.drawImage(image, 0, 0, w, h, null);
        g.dispose();
        return ImageIO.write(out, "jpg", target.toFile());
    }

    private String context(Listing listing, SourceConfig source, LandedCost cost, List<String> images, List<String> references,
                           ItemDetails details) {
        ReferenceData reference = toolkit.reference();
        StringBuilder md = new StringBuilder();
        md.append("# Candidate ").append(listing.id()).append("\n\n");
        md.append("- Source: ").append(source == null ? listing.source() : source.name())
                .append(" (trust tier ").append(source == null ? 3 : source.tier()).append(")\n");
        md.append("- URL: ").append(listing.url()).append("\n");
        md.append("- Asking price: ").append(listing.price() == null ? "unknown" : listing.price().toPlainString() + " " + listing.currency()).append("\n");
        md.append("- Listing type: ").append(listing.listingType());
        if (listing.auctionEndsAt() != null) {
            md.append(", ends ").append(listing.auctionEndsAt());
        }
        md.append("\n- Images saved: ").append(String.join(", ", images)).append("\n");
        md.append("- Reference images of the matched designs: ").append(references.isEmpty() ? "none" : String.join(", ", references))
                .append("\n");
        md.append("- Prompt version: ").append(config.analysis().promptVersion()).append("\n\n");
        md.append("## Landed cost in CAD\n\n").append(cost == null ? "Unknown: no price yet." : cost.describe() + " (" + cost.note() + ")").append("\n\n");
        if (details != null) {
            md.append("## Seller's listing details (untrusted text from the listing)\n\n");
            md.append("- Condition: ").append(details.condition().isBlank() ? "not stated" : details.condition()).append("\n");
            md.append("- Item specifics: ").append(details.specifics().isEmpty() ? "none"
                    : details.specifics().entrySet().stream().map(e -> e.getKey() + ": " + e.getValue())
                    .collect(Collectors.joining("; "))).append("\n");
            md.append("- Returns: ").append(details.returns() == null ? "not stated" : details.returns()).append("\n\n");
            md.append("Description:\n\n").append(details.description().isBlank() ? "(none)" : details.description()).append("\n\n");
        } else if (detailSources.containsKey(listing.source())) {
            md.append("## Seller's listing details\n\nCould not be fetched this run; judge from the title and photos.\n\n");
        }
        previousAssessment(listing).ifPresent(previous -> md.append(earlierVerdict(listing, previous)));
        md.append("## Matched designs\n\n");
        if (listing.matchedDesigns().isEmpty()) {
            md.append("No design matched from the text. Identify the design from the photos.\n\n");
        }
        for (int number : listing.matchedDesigns()) {
            reference.design(number).ifPresent(d -> md.append(designLine(d, reference)));
        }
        md.append("\n## Comparable sales\n\n");
        List<Comp> comps = listing.matchedDesigns().isEmpty() ? topTierComps(reference)
                : listing.matchedDesigns().stream().flatMap(n -> compsFor(reference, n, listing).stream()).toList();
        if (comps.isEmpty()) {
            md.append("No comps recorded for these designs. Widen the fair range and lower confidence.\n");
        } else {
            md.append("| row | design | date | venue | price | CAD | edition | condition | url |\n|---|---|---|---|---|---|---|---|---|\n");
            for (Comp comp : comps) {
                md.append("| %d | %d | %s | %s | %s %s | %s | %s | %s | %s |\n".formatted(comp.row(), comp.design(),
                        comp.saleDate(), comp.venue(), comp.price().toPlainString(), comp.currency(),
                        cadOrBlank(comp), comp.edition(), comp.conditionSummary(), comp.url()));
            }
            md.append("\nDealer \"sold\" rows are retail asking prices, usually above auction hammer prices. Dealer \"asking\" and \"delisted\" rows are"
                    + " prices other dealers listed copies at, without a confirmed sale: treat them as an upper bound, not a midpoint.\n");
        }
        if (!listing.matchedDesigns().isEmpty()) {
            ObservedComps observed = observed();
            List<ObservedComps.Observation> rows = listing.matchedDesigns().stream()
                    .flatMap(n -> observed.forDesign(n, listing).stream()).toList();
            md.append("\n## Prices moonwatch has observed\n\n");
            if (rows.isEmpty()) {
                md.append("None yet for these designs.\n");
            } else {
                md.append("Other listings of these designs that moonwatch assessed. `normalized` divides the price by the toolkit's quality"
                        + " factor for that copy's condition, impression, publisher margin and trimming, so it estimates the price of a very good,"
                        + " strong, untrimmed copy.\n\n");
                md.append("| listing | design | kind | date | price CAD | quality | factor | normalized | weight |\n|---|---|---|---|---|---|---|---|---|\n");
                for (ObservedComps.Observation o : rows) {
                    md.append("| %s | %d | %s | %s | %s | %s | %s | %s | %s |\n".formatted(o.listingId(), o.design(), o.kind(),
                            o.observedOn(), o.priceCad().toPlainString(), o.quality(), o.qualityFactor().toPlainString(),
                            o.normalizedCad().toPlainString(), o.weight().toPlainString()));
                }
                md.append("\n`dealer_sold`: a dealer marked the copy sold or on hold at this price. `dealer_delisted`: the listing disappeared,"
                        + " sold or withdrawn. `auction_last_bid`: the last bid seen before an auction ended, a floor for the hammer price."
                        + " `live_ask`: still offered at this price, so a comparable copy can be bought for about this much.\n");
            }
            BigDecimal seriesMedian = seriesMedianCad(reference);
            md.append("\n## Comp averages in CAD\n\n");
            md.append("Series baseline: the median of every design's median comp is CA$")
                    .append(seriesMedian == null ? "unknown" : seriesMedian.toPlainString()).append(".\n\n");
            md.append("| design | comps | observed | median | mean | low | high | live ask cap | anchor |\n|---|---|---|---|---|---|---|---|---|\n");
            for (int number : listing.matchedDesigns()) {
                CompSummary summary = CompSummary.of(cadPrices(compsFor(reference, number, listing)),
                        observed.forDesign(number, listing), seriesMedian);
                md.append("| %d | %d | %d | %s | %s | %s | %s | %s | %s |\n".formatted(number, summary.count(), summary.observed(),
                        plain(summary.median()), plain(summary.mean()), plain(summary.min()), plain(summary.max()),
                        plain(summary.liveAskCap()), plain(summary.anchor())));
            }
            md.append("\nThe anchor blends the design's median comp with the series baseline, weighted as if the baseline were ")
                    .append(CompSummary.SERIES_WEIGHT).append(" more comps, so a design with one or two comps is pulled toward the series"
                            + " instead of resting on a single sale. Observed prices count at their weight, using normalized prices, and the anchor"
                            + " never exceeds the second-lowest normalized live ask when there are at least two. It is a retail level for a very good copy.\n");
        }
        List<Feedback> feedback = new JsonlStore<>(toolkit.workspace().data("feedback.jsonl"), Feedback.class).readAll();
        if (!feedback.isEmpty()) {
            md.append("\n## Owner feedback on earlier alerts (calibration)\n\n");
            feedback.subList(Math.max(0, feedback.size() - 20), feedback.size())
                    .forEach(f -> md.append("- ").append(f.rating()).append(" on ").append(f.listingId())
                            .append(f.note() == null || f.note().isBlank() ? "" : ": " + f.note()).append("\n"));
        }
        return md.toString();
    }

    private Optional<JsonNode> previousAssessment(Listing listing) {
        if (assessmentsByListing == null) {
            assessmentsByListing = new HashMap<>();
            new JsonlStore<>(toolkit.workspace().data("assessments.jsonl"), JsonNode.class).readAll()
                    .forEach(a -> assessmentsByListing.put(a.path("listing_id").asText(), a));
        }
        return Optional.ofNullable(assessmentsByListing.get(listing.id()));
    }

    private static String earlierVerdict(Listing listing, JsonNode previous) {
        StringBuilder md = new StringBuilder("## Earlier assessment of this listing\n\n");
        md.append("- Reassessed because: ").append(listing.filterReason() == null ? "queued again" : listing.filterReason()).append("\n");
        md.append("- Publisher margin: ").append(previous.path("edition").path("publisher_margin").asText("unknown")).append("\n");
        List<String> trimmed = new ArrayList<>();
        for (JsonNode flag : previous.path("condition").path("flags")) {
            if (flag.path("type").asText().equals("trimmed")) {
                trimmed.add(flag.path("confidence").asText() + " confidence: " + flag.path("evidence").asText());
            }
        }
        md.append("- Trimmed: ").append(trimmed.isEmpty() ? "not flagged" : "flagged, " + String.join("; ", trimmed)).append("\n\n");
        md.append("Keep the earlier trimmed verdict unless the photos are new or you can point to specific evidence the earlier"
                + " assessment missed, and say which in the flag's evidence.\n\n");
        return md.toString();
    }

    private ObservedComps observed() {
        if (observedComps == null) {
            observedComps = ObservedComps.load(toolkit);
        }
        return observedComps;
    }

    private String designLine(Design design, ReferenceData reference) {
        return "- #%d %s (%s, %s), premium tier %d, %s%s\n".formatted(design.number(), design.titleEn(),
                design.titleRomaji(), design.titleJa(), design.premiumTier(),
                reference.owned().contains(design.number()) ? "ALREADY OWNED" : "not owned",
                design.aliases().isEmpty() ? "" : "; dealer titles: " + String.join(" / ", design.aliases()));
    }

    private static List<Comp> compsFor(ReferenceData reference, int design, Listing listing) {
        return reference.compsFor(design).stream().filter(c -> !Objects.equals(c.url(), listing.url())).toList();
    }

    private List<Comp> topTierComps(ReferenceData reference) {
        return reference.designs().stream().filter(d -> d.premiumTier() == 1)
                .flatMap(d -> reference.compsFor(d.number()).stream()).limit(30).toList();
    }

    private BigDecimal seriesMedianCad(ReferenceData reference) {
        List<BigDecimal> medians = new ArrayList<>();
        for (var design : reference.designs()) {
            BigDecimal median = CompSummary.median(cadPrices(reference.compsFor(design.number())));
            if (median != null) {
                medians.add(median);
            }
        }
        return CompSummary.median(medians);
    }

    private List<BigDecimal> cadPrices(List<Comp> comps) {
        List<BigDecimal> prices = new ArrayList<>();
        for (Comp comp : comps) {
            try {
                prices.add(toolkit.fx().toCad(comp.price(), comp.currency()));
            } catch (RuntimeException ignored) {
                continue;
            }
        }
        return prices;
    }

    private static String plain(BigDecimal value) {
        return value == null ? "" : value.toPlainString();
    }

    private String cadOrBlank(Comp comp) {
        try {
            return toolkit.fx().toCad(comp.price(), comp.currency()).toPlainString();
        } catch (RuntimeException e) {
            return "";
        }
    }
}
