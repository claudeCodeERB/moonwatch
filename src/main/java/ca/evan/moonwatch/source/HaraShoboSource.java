package ca.evan.moonwatch.source;

import ca.evan.moonwatch.config.SourceConfig;
import ca.evan.moonwatch.listing.ListingType;
import ca.evan.moonwatch.listing.RawListing;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class HaraShoboSource implements ListingSource {

    private final SourceConfig config;
    private final Http http;

    public HaraShoboSource(SourceConfig config, Http http) {
        this.config = config;
        this.http = http;
    }

    @Override
    public String code() {
        return config.code();
    }

    @Override
    public List<RawListing> fetch(Instant since) {
        Map<String, RawListing> byId = new LinkedHashMap<>();
        for (String url : config.setting("urls").split("\\|")) {
            parse(http.get(url.strip()), config).forEach(l -> byId.putIfAbsent(l.externalId(), l));
        }
        List<RawListing> listings = new ArrayList<>();
        for (RawListing listing : byId.values()) {
            listings.add(listing.available() ? detailOrSummary(listing) : listing);
        }
        return listings;
    }

    private RawListing detailOrSummary(RawListing listing) {
        try {
            return withDetail(http.get(listing.url()), listing);
        } catch (SourceBlockedException e) {
            throw e;
        } catch (RuntimeException e) {
            return listing;
        }
    }

    public static RawListing withDetail(String html, RawListing summary) {
        Document doc = Jsoup.parse(html, summary.url());
        String text = doc.body().text();
        int end = text.indexOf("[Catalogue ID");
        String head = end < 0 ? text : text.substring(0, end);
        String titleOnly = summary.title().replaceFirst("^[^:]*:\\s*", "");
        int start = head.lastIndexOf(titleOnly);
        String description = start < 0 ? "" : head.substring(start + titleOnly.length()).strip();
        List<String> images = new ArrayList<>();
        doc.select("a[href*=/i_item/]").forEach(a -> images.add(a.absUrl("href")));
        summary.imageUrls().stream().filter(u -> !images.contains(u)).forEach(images::add);
        return new RawListing(summary.source(), summary.externalId(), summary.url(), summary.title(), description,
                summary.price(), summary.currency(), summary.listingType(), null, null, summary.seller(),
                summary.available(), images);
    }

    public static List<RawListing> parse(String html, SourceConfig config) {
        Document doc = Jsoup.parse(html, config.setting("base-url"));
        List<RawListing> listings = new ArrayList<>();
        for (Element box : doc.select("div.ukiyoe-list-box")) {
            Element link = box.selectFirst("a[href*=print_id]");
            if (link == null) {
                continue;
            }
            String url = link.absUrl("href");
            String id = url.replaceAll(".*print_id=(\\d+).*", "$1");
            Element priceBox = box.selectFirst("div.ukiyoe-list-price");
            String priceText = priceBox == null ? "" : priceBox.ownText();
            boolean sold = priceBox == null || priceBox.text().toUpperCase().contains("SOLD");
            BigDecimal price = sold ? null : Text.amount(priceText).orElse(null);
            Element image = box.selectFirst("img");
            String artist = textOf(box, "div.ukiyoe-list-artist");
            listings.add(new RawListing(config.code(), id, url, artist + ": " + textOf(box, "div.ukiyoe-list-title"),
                    "", price, config.currency(), ListingType.FIXED_PRICE, null, null, config.name(),
                    !sold && price != null, image == null ? List.of() : List.of(image.absUrl("src").replace("_thum.", "."))));
        }
        return listings;
    }

    private static String textOf(Element root, String css) {
        Element element = root.selectFirst(css);
        return element == null ? "" : element.text();
    }
}
