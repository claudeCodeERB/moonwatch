package ca.evan.moonwatch.source;

import ca.evan.moonwatch.config.SourceConfig;
import ca.evan.moonwatch.listing.ListingType;
import ca.evan.moonwatch.listing.RawListing;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.parser.Parser;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class RssSource implements ListingSource {

    private final SourceConfig config;
    private final Http http;

    public RssSource(SourceConfig config, Http http) {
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
        int pages = Integer.parseInt(config.setting("pages", "1"));
        for (int page = 1; page <= pages; page++) {
            String url = config.setting("url") + (page == 1 ? "" : "?paged=" + page);
            parse(http.get(url), config).forEach(l -> byId.putIfAbsent(l.externalId(), l));
        }
        return new ArrayList<>(byId.values());
    }

    public static List<RawListing> parse(String xml, SourceConfig config) {
        Document doc = Jsoup.parse(xml, "", Parser.xmlParser());
        if (doc.selectFirst("rss, feed") == null) {
            throw new IllegalArgumentException("Not an RSS feed for " + config.code());
        }
        Pattern pricePattern = Pattern.compile(config.setting("price-pattern", "Price:\\s*\\D{0,3}([\\d,]+(?:\\.\\d{2})?)"));
        String availableCategory = config.setting("available-category", "");
        List<RawListing> listings = new ArrayList<>();
        for (Element item : doc.select("item")) {
            String link = textOf(item, "link");
            String guid = textOf(item, "guid");
            String contentHtml = textOf(item, "content|encoded");
            Document content = Jsoup.parse(contentHtml, link);
            String body = content.text().replace(' ', ' ');
            List<String> categories = item.select("category").eachText();
            Matcher price = pricePattern.matcher(body);
            BigDecimal amount = price.find() ? Text.amount(price.group(1)).orElse(null) : null;
            boolean available = availableCategory.isEmpty() ? amount != null : categories.contains(availableCategory);
            List<String> images = new ArrayList<>();
            content.select("a.zoom[href]").forEach(a -> addImage(images, a.absUrl("href")));
            content.select("img[src]").forEach(img -> addImage(images, img.absUrl("src")));
            String description = body.isBlank() ? Text.htmlToText(textOf(item, "description")) : body;
            listings.add(new RawListing(config.code(), guid.isEmpty() ? link : guid, link,
                    textOf(item, "title") + " " + String.join(", ", categories),
                    Text.truncate(description, 4000), amount, config.currency(), ListingType.FIXED_PRICE, null,
                    null, config.name(), available, images));
        }
        return listings;
    }

    private static void addImage(List<String> images, String url) {
        if (url.matches("(?i).*\\.(jpe?g|png|webp)$") && !images.contains(url)) {
            images.add(url);
        }
    }

    private static String textOf(Element item, String css) {
        Element element = item.selectFirst(css);
        return element == null ? "" : element.text();
    }
}
