package ca.evan.moonwatch.source;

import ca.evan.moonwatch.config.SourceConfig;
import ca.evan.moonwatch.listing.ListingType;
import ca.evan.moonwatch.listing.RawListing;
import ca.evan.moonwatch.util.Json;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class RoninApiSource implements ListingSource {

    private static final String FIELDS = "itemid,storedisplayname2,displayname,custitem_artist,"
            + "custitem_cs_ron_reserved_status,isinstock,onlinecustomerprice,urlcomponent,storedescription,itemimages_detail";

    private final SourceConfig config;
    private final Http http;

    public RoninApiSource(SourceConfig config, Http http) {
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
        Map<String, RawListing> byId = new LinkedHashMap<>();
        int limit = Integer.parseInt(config.setting("limit", "100"));
        int maxPages = Integer.parseInt(config.setting("max-pages", "5"));
        for (String query : config.setting("queries").split("\\|")) {
            for (int page = 0; page < maxPages; page++) {
                String url = base + "/api/items?q=" + URLEncoder.encode(query.strip(), StandardCharsets.UTF_8)
                        + "&limit=" + limit + "&offset=" + page * limit + "&fields=" + FIELDS;
                List<RawListing> batch = parse(http.get(url), config);
                batch.forEach(listing -> byId.putIfAbsent(listing.externalId(), listing));
                if (batch.size() < limit) {
                    break;
                }
            }
        }
        return new ArrayList<>(byId.values());
    }

    public static List<RawListing> parse(String json, SourceConfig config) {
        String base = config.setting("base-url");
        List<RawListing> listings = new ArrayList<>();
        try {
            for (JsonNode item : Json.MAPPER.readTree(json).path("items")) {
                String name = item.path("storedisplayname2").asText(item.path("displayname").asText());
                String artist = item.path("custitem_artist").asText("");
                String status = item.path("custitem_cs_ron_reserved_status").asText("");
                boolean available = item.path("isinstock").asBoolean(false) && status.equalsIgnoreCase("Available");
                List<String> images = new ArrayList<>();
                item.path("itemimages_detail").findValues("url").forEach(url -> images.add(url.asText()));
                JsonNode price = item.path("onlinecustomerprice");
                listings.add(new RawListing(config.code(), item.path("itemid").asText(),
                        base + "/" + item.path("urlcomponent").asText(),
                        (artist.isEmpty() ? "" : artist + ": ") + name,
                        Text.htmlToText(item.path("storedescription").asText("")),
                        price.isNumber() ? price.decimalValue() : null, config.currency(), ListingType.FIXED_PRICE,
                        null, null, config.name(), available, images));
            }
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Malformed Ronin item search JSON", e);
        }
        return listings;
    }
}
