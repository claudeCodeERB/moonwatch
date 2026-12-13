package ca.evan.moonwatch.source;

import ca.evan.moonwatch.config.SourceConfig;
import ca.evan.moonwatch.listing.ListingType;
import ca.evan.moonwatch.listing.RawListing;
import ca.evan.moonwatch.util.Json;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class EbayBrowseSource implements ListingSource {

    private final SourceConfig config;
    private final Http http;
    private final List<String> searchTerms;
    private final Map<String, String> env;

    public EbayBrowseSource(SourceConfig config, Http http, List<String> searchTerms, Map<String, String> env) {
        this.config = config;
        this.http = http;
        this.searchTerms = searchTerms;
        this.env = env;
    }

    @Override
    public String code() {
        return config.code();
    }

    @Override
    public List<RawListing> fetch(Instant since) {
        String clientId = env.get("EBAY_CLIENT_ID");
        String secret = env.get("EBAY_CLIENT_SECRET");
        if (clientId == null || secret == null) {
            throw new SourceSkippedException("EBAY_CLIENT_ID and EBAY_CLIENT_SECRET are not set");
        }
        String base = config.setting("base-url", "https://api.ebay.com");
        String token = token(base, clientId, secret);
        Map<String, String> headers = Map.of(
                "Authorization", "Bearer " + token,
                "X-EBAY-C-MARKETPLACE-ID", config.setting("marketplace", "EBAY_US"));
        Map<String, RawListing> byId = new LinkedHashMap<>();
        for (String term : searchTerms) {
            String url = base + "/buy/browse/v1/item_summary/search?q=" + URLEncoder.encode(term, StandardCharsets.UTF_8)
                    + "&limit=" + config.setting("limit", "50") + "&sort=newlyListed";
            parse(http.get(url, headers), config).forEach(l -> byId.putIfAbsent(l.externalId(), l));
        }
        return new ArrayList<>(byId.values());
    }

    private String token(String base, String clientId, String secret) {
        String basic = Base64.getEncoder().encodeToString((clientId + ":" + secret).getBytes(StandardCharsets.UTF_8));
        String response = http.postForm(base + "/identity/v1/oauth2/token",
                Map.of("Authorization", "Basic " + basic, "Content-Type", "application/x-www-form-urlencoded"),
                "grant_type=client_credentials&scope=" + URLEncoder.encode("https://api.ebay.com/oauth/api_scope", StandardCharsets.UTF_8));
        try {
            return Json.MAPPER.readTree(response).path("access_token").asText();
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("eBay token response was not JSON", e);
        }
    }

    public static List<RawListing> parse(String json, SourceConfig config) {
        List<RawListing> listings = new ArrayList<>();
        try {
            Set<String> excluded = Set.of(config.setting("exclude-categories", "").split("\\s*,\\s*"));
            for (JsonNode item : Json.MAPPER.readTree(json).path("itemSummaries")) {
                boolean excludedCategory = false;
                for (JsonNode category : item.path("categories")) {
                    excludedCategory |= excluded.contains(category.path("categoryId").asText());
                }
                if (excludedCategory) {
                    continue;
                }
                boolean auction = false;
                for (JsonNode option : item.path("buyingOptions")) {
                    auction |= option.asText().equals("AUCTION");
                }
                JsonNode price = auction && item.has("currentBidPrice") ? item.path("currentBidPrice") : item.path("price");
                List<String> images = new ArrayList<>();
                if (item.path("image").has("imageUrl")) {
                    images.add(fullSize(item.path("image").path("imageUrl").asText()));
                }
                item.path("additionalImages").forEach(i -> images.add(fullSize(i.path("imageUrl").asText())));
                String end = item.path("itemEndDate").asText(null);
                listings.add(new RawListing(config.code(), item.path("itemId").asText(), withoutQuery(item.path("itemWebUrl").asText()),
                        item.path("title").asText(),
                        item.path("shortDescription").asText("") + " Location: " + item.path("itemLocation").path("country").asText("?"),
                        price.has("value") ? new BigDecimal(price.path("value").asText()) : null, price.path("currency").asText(null),
                        auction ? ListingType.AUCTION : ListingType.FIXED_PRICE, end == null ? null : Instant.parse(end),
                        null, null, true, images));
            }
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Malformed eBay search response", e);
        }
        return listings;
    }

    static String fullSize(String imageUrl) {
        return imageUrl.replaceFirst("/s-l\\d+\\.(jpg|jpeg|png|webp)$", "/s-l1600.$1");
    }

    static String withoutQuery(String url) {
        int query = url.indexOf('?');
        return query < 0 ? url : url.substring(0, query);
    }
}
