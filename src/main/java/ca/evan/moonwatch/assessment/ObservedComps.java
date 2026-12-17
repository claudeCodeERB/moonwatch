package ca.evan.moonwatch.assessment;

import ca.evan.moonwatch.cli.Toolkit;
import ca.evan.moonwatch.config.AppConfig;
import ca.evan.moonwatch.decision.DecisionRules;
import ca.evan.moonwatch.listing.JsonlStore;
import ca.evan.moonwatch.listing.Listing;
import ca.evan.moonwatch.listing.ListingStatus;
import ca.evan.moonwatch.listing.ListingType;
import ca.evan.moonwatch.listing.PricePoint;
import ca.evan.moonwatch.reference.Comp;
import com.fasterxml.jackson.databind.JsonNode;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

public final class ObservedComps {

    public static final String AUCTION_LAST_BID = "auction_last_bid";
    public static final String DEALER_SOLD = "dealer_sold";
    public static final String DEALER_DELISTED = "dealer_delisted";
    public static final String LIVE_ASK = "live_ask";

    public record Observation(String listingId, String groupKey, int design, String kind, String source, String url,
                              LocalDate observedOn, BigDecimal priceCad, String quality, BigDecimal qualityFactor,
                              BigDecimal normalizedCad, BigDecimal weight) {

        public boolean liveAsk() {
            return kind.equals(LIVE_ASK);
        }
    }

    private final List<Observation> observations;

    private ObservedComps(List<Observation> observations) {
        this.observations = List.copyOf(observations);
    }

    public static ObservedComps load(Toolkit toolkit) {
        List<JsonNode> assessments = new JsonlStore<>(toolkit.workspace().data("assessments.jsonl"), JsonNode.class).readAll();
        List<PricePoint> history = new JsonlStore<>(toolkit.workspace().data("price-history.jsonl"), PricePoint.class).readAll();
        Set<String> curated = toolkit.reference().comps().stream().map(Comp::url).filter(Objects::nonNull).collect(Collectors.toSet());
        return build(toolkit.listings(), assessments, history, curated, toolkit.config());
    }

    public static ObservedComps build(List<Listing> listings, List<JsonNode> assessments, List<PricePoint> history,
                                      Set<String> curatedUrls, AppConfig config) {
        Map<String, JsonNode> latest = new HashMap<>();
        assessments.forEach(a -> latest.put(a.path("listing_id").asText(), a));
        Map<String, List<BigDecimal>> prices = new HashMap<>();
        history.forEach(p -> prices.computeIfAbsent(p.listingId(), k -> new ArrayList<>()).add(p.price()));
        DecisionRules rules = new DecisionRules(config.decision());
        AppConfig.Comps comps = config.compsOrDefault();
        ZoneId zone = config.zoneId();
        List<Observation> result = new ArrayList<>();
        for (Listing listing : listings) {
            JsonNode assessment = latest.get(listing.id());
            String kind = kind(listing, prices.getOrDefault(listing.id(), List.of()));
            if (kind == null || assessment == null || listing.priceCad() == null || curatedUrls.contains(listing.url())
                    || !usable(listing, assessment)) {
                continue;
            }
            BigDecimal factor = rules.qualityFactor(assessment).setScale(3, RoundingMode.HALF_UP);
            if (factor.signum() <= 0 || factor.compareTo(comps.minQualityFactor()) < 0) {
                continue;
            }
            Instant when = kind.equals(LIVE_ASK) ? listing.firstSeenAt()
                    : kind.equals(AUCTION_LAST_BID) && listing.auctionEndsAt() != null ? listing.auctionEndsAt() : listing.lastSeenAt();
            BigDecimal weight = kind.equals(LIVE_ASK) ? BigDecimal.ZERO : comps.observedWeights().getOrDefault(kind, BigDecimal.ZERO);
            result.add(new Observation(listing.id(), listing.groupKey(), assessment.path("designs").get(0).path("stevenson_number").asInt(),
                    kind, listing.source(), listing.url(), when == null ? null : LocalDate.ofInstant(when, zone),
                    listing.priceCad(), quality(assessment, rules), factor,
                    listing.priceCad().divide(factor, 2, RoundingMode.HALF_UP), weight));
        }
        result.sort(Comparator.comparing(Observation::design).thenComparing(Observation::observedOn, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(Observation::listingId));
        return new ObservedComps(result);
    }

    public List<Observation> all() {
        return observations;
    }

    public List<Observation> forDesign(int design, Listing exclude) {
        return observations.stream().filter(o -> o.design() == design)
                .filter(o -> exclude == null || !(o.listingId().equals(exclude.id()) || o.groupKey().equals(exclude.groupKey())
                        || Objects.equals(o.url(), exclude.url())))
                .toList();
    }

    public void writeCsv(Path file) {
        StringBuilder csv = new StringBuilder("stevenson_no,kind,observed_on,source,listing_id,price_cad,quality,quality_factor,normalized_cad,weight,url\n");
        for (Observation o : observations) {
            csv.append(String.join(",", String.valueOf(o.design()), o.kind(), Objects.toString(o.observedOn(), ""),
                    o.source(), o.listingId(), o.priceCad().toPlainString(), o.quality(), o.qualityFactor().toPlainString(),
                    o.normalizedCad().toPlainString(), o.weight().toPlainString(), cell(o.url()))).append("\n");
        }
        try {
            Files.writeString(file, csv);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String kind(Listing listing, List<BigDecimal> prices) {
        if (listing.status() == ListingStatus.EXPIRED) {
            if (listing.listingType() == ListingType.AUCTION) {
                boolean bidding = prices.size() > 1 && prices.stream().max(BigDecimal::compareTo).orElseThrow()
                        .compareTo(prices.getFirst()) > 0;
                return bidding ? AUCTION_LAST_BID : null;
            }
            return "missing from source".equals(listing.filterReason()) ? DEALER_DELISTED : DEALER_SOLD;
        }
        return listing.status().isOpen() && listing.listingType() == ListingType.FIXED_PRICE ? LIVE_ASK : null;
    }

    private static boolean usable(Listing listing, JsonNode assessment) {
        JsonNode designs = assessment.path("designs");
        return designs.size() == 1 && designs.get(0).path("stevenson_number").isInt()
                && !designs.get(0).path("match_confidence").asText().equals("low")
                && (listing.lotSize() == null || listing.lotSize() == 1)
                && DecisionRules.qualifyingEdition(assessment)
                && !assessment.path("confidence").asText().equals("low")
                && !assessment.path("condition").path("photo_quality").asText().equals("insufficient");
    }

    private static String quality(JsonNode assessment, DecisionRules rules) {
        String text = assessment.path("condition").path("overall").asText("unknown") + " "
                + DecisionRules.impression(assessment) + " margin " + assessment.path("edition").path("publisher_margin").asText("present");
        return rules.trimmedFactor(assessment).compareTo(BigDecimal.ONE) < 0 ? text + " trimmed" : text;
    }

    private static String cell(String value) {
        return value == null ? "" : value.contains(",") ? "\"" + value.replace("\"", "\"\"") + "\"" : value;
    }
}
