package ca.evan.moonwatch.source;

import ca.evan.moonwatch.config.SourceConfig;
import ca.evan.moonwatch.listing.ListingType;
import ca.evan.moonwatch.listing.RawListing;
import ca.evan.moonwatch.util.Json;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

public class ShopifyStoreSource implements ListingSource {

    private final SourceConfig config;
    private final Http http;

    public ShopifyStoreSource(SourceConfig config, Http http) {
        this.config = config;
        this.http = http;
    }

    @Override
    public String code() {
        return config.code();
    }

    @Override
    public List<RawListing> fetch(Instant since) {
        String base = config.setting("base-url");
        int maxPages = Integer.parseInt(config.setting("max-pages", "2"));
        List<RawListing> all = new ArrayList<>();
        for (int page = 1; page <= maxPages; page++) {
            List<RawListing> batch = parse(http.get(base + "/products.json?limit=250&page=" + page), config);
            all.addAll(batch);
            if (batch.size() < 250) {
                break;
            }
        }
        return all;
    }

    public static List<RawListing> parse(String json, SourceConfig config) {
        String base = config.setting("base-url");
        List<RawListing> listings = new ArrayList<>();
        try {
            for (JsonNode product : Json.MAPPER.readTree(json).path("products")) {
                JsonNode variants = product.path("variants");
                boolean available = false;
                for (JsonNode variant : variants) {
                    available |= variant.path("available").asBoolean(false);
                }
                List<String> images = new ArrayList<>();
                for (JsonNode image : product.path("images")) {
                    images.add(image.path("src").asText());
                }
                String tags = String.join(", ", Json.MAPPER.convertValue(product.path("tags"), String[].class));
                String description = Text.htmlToText(product.path("body_html").asText()) + (tags.isEmpty() ? "" : " Tags: " + tags);
                String price = variants.path(0).path("price").asText(null);
                listings.add(new RawListing(config.code(), product.path("id").asText(),
                        base + "/products/" + product.path("handle").asText(),
                        product.path("title").asText(), description,
                        price == null ? null : new BigDecimal(price), config.currency(), ListingType.FIXED_PRICE,
                        null, null, config.name(), available, images));
            }
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Malformed Shopify products.json for " + config.code(), e);
        }
        return listings;
    }
}
