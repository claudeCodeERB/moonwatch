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
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class ArtsAndDesignsSource implements ListingSource {

    private static final Pattern FIELD = Pattern.compile(
            "(Artist|Title|Series|Date|Publisher|Format|Comment|Price)\\s+(.*?)(?=\\s+(?:Artist|Title|Series|Date|Publisher|Format|Comment|Price)\\s|\\s*<\\s*Previous|$)");

    private final SourceConfig config;
    private final Http http;

    public ArtsAndDesignsSource(SourceConfig config, Http http) {
        this.config = config;
        this.http = http;
    }

    @Override
    public String code() {
        return config.code();
    }

    @Override
    public List<RawListing> fetch(Instant since) {
        String detailFilter = config.setting("detail-filter", "Moon").toLowerCase();
        List<RawListing> listings = new ArrayList<>();
        for (RawListing summary : parseList(http.get(config.setting("url")), config)) {
            if (summary.text().toLowerCase().contains(detailFilter)) {
                listings.add(parseDetail(http.get(summary.url()), summary));
            }
        }
        return listings;
    }

    public static List<RawListing> parseList(String html, SourceConfig config) {
        Document doc = Jsoup.parse(html, config.setting("base-url"));
        Map<String, RawListing> byId = new LinkedHashMap<>();
        for (Element link : doc.select("td > a[href^=view.php]")) {
            if (link.selectFirst("img") != null) {
                continue;
            }
            String url = link.absUrl("href");
            String id = url.replaceAll(".*c=(\\d+).*n=(\\d+).*", "c$1-n$2");
            Element cell = link.parent();
            String series = cell.ownText().strip();
            Element row = cell.parent();
            Element image = row == null ? null : row.selectFirst("img");
            String title = link.html().replaceAll("(?i)<br\\s*/?>", " / ");
            String fullTitle = Text.htmlToText(title) + (series.isBlank() ? "" : " (" + series + ")");
            byId.putIfAbsent(id, new RawListing(config.code(), id, url, fullTitle, series, null,
                    config.currency(), ListingType.FIXED_PRICE, null, null, config.name(), true,
                    image == null ? List.of() : List.of(image.absUrl("src"))));
        }
        return new ArrayList<>(byId.values());
    }

    public static RawListing parseDetail(String html, RawListing summary) {
        Document doc = Jsoup.parse(html, summary.url());
        Map<String, String> fields = new LinkedHashMap<>();
        Matcher matcher = FIELD.matcher(doc.body().text());
        while (matcher.find()) {
            fields.putIfAbsent(matcher.group(1), matcher.group(2).strip());
        }
        String priceText = fields.getOrDefault("Price", "");
        boolean sold = priceText.isEmpty() || priceText.toLowerCase().contains("sold") || priceText.toLowerCase().contains("hold");
        BigDecimal price = sold ? null : Text.amount(priceText).orElse(null);
        List<String> images = new ArrayList<>();
        doc.select("img[src*=/prints/]").forEach(img -> images.add(img.absUrl("src")));
        images.addAll(summary.imageUrls());
        String artist = fields.getOrDefault("Artist", "");
        String description = String.join(" ", fields.entrySet().stream()
                .filter(e -> !e.getKey().equals("Price") && !e.getKey().equals("Title"))
                .map(e -> e.getKey() + ": " + e.getValue() + ".").toList());
        return new RawListing(summary.source(), summary.externalId(), summary.url(),
                (artist.isEmpty() ? "" : artist + ": ") + fields.getOrDefault("Title", summary.title())
                        + (fields.containsKey("Series") ? " (" + fields.get("Series") + ")" : ""),
                description, price, summary.currency(), ListingType.FIXED_PRICE, null, null, summary.seller(),
                !sold && price != null, images);
    }
}
