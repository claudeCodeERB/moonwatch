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

public class ScholtenSource implements ListingSource {

    private final SourceConfig config;
    private final Http http;

    public ScholtenSource(SourceConfig config, Http http) {
        this.config = config;
        this.http = http;
    }

    @Override
    public String code() {
        return config.code();
    }

    @Override
    public List<RawListing> fetch(Instant since) {
        return parse(http.get(config.setting("url")), config);
    }

    public static List<RawListing> parse(String html, SourceConfig config) {
        Document doc = Jsoup.parse(html, config.setting("base-url"));
        Map<String, RawListing> byId = new LinkedHashMap<>();
        for (Element caption : doc.select("p.newtext2")) {
            Element link = caption.selectFirst("a.basiclink[href*=printsV]");
            if (link == null) {
                continue;
            }
            String url = link.absUrl("href").replaceAll("/+$", "");
            String id = url.substring(url.lastIndexOf('/') + 1);
            String priceText = caption.textNodes().isEmpty() ? "" : caption.textNodes().getLast().text();
            boolean sold = priceText.toLowerCase().contains("sold") || priceText.toLowerCase().contains("hold");
            BigDecimal price = sold ? null : Text.amount(priceText).orElse(null);
            Element card = caption.closest("div.col-lg-3");
            Element image = card == null ? null : card.selectFirst("img");
            String title = image != null && !image.attr("alt").isBlank() ? image.attr("alt").strip() : link.text();
            byId.putIfAbsent(id, new RawListing(config.code(), id, url, title, "", price, config.currency(),
                    ListingType.FIXED_PRICE, null, null, config.name(), !sold && price != null,
                    image == null ? List.of() : List.of(image.absUrl("src").replace("sm.jpg", "w.jpg"))));
        }
        return new ArrayList<>(byId.values());
    }
}
