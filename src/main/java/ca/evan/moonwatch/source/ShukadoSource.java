package ca.evan.moonwatch.source;

import ca.evan.moonwatch.config.SourceConfig;
import ca.evan.moonwatch.listing.ListingType;
import ca.evan.moonwatch.listing.RawListing;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

public class ShukadoSource implements ListingSource {

    private final SourceConfig config;
    private final Http http;

    public ShukadoSource(SourceConfig config, Http http) {
        this.config = config;
        this.http = http;
    }

    @Override
    public String code() {
        return config.code();
    }

    @Override
    public List<RawListing> fetch(Instant since) {
        List<RawListing> listings = new ArrayList<>();
        for (RawListing listing : parse(http.get(config.setting("url")), config)) {
            boolean moon = listing.description().toLowerCase().contains("moon");
            listings.add(listing.available() && moon ? detailOrSummary(listing) : listing);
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
        String text = Jsoup.parse(html).body().text();
        int start = text.indexOf("Item No");
        int end = text.indexOf(" Tag ", Math.max(start, 0));
        String details = start < 0 ? "" : text.substring(start, end < 0 ? Math.min(text.length(), start + 600) : end);
        return new RawListing(summary.source(), summary.externalId(), summary.url(), summary.title(),
                (summary.description() + " " + details).strip(), summary.price(), summary.currency(),
                summary.listingType(), null, null, summary.seller(), summary.available(), summary.imageUrls());
    }

    public static List<RawListing> parse(String html, SourceConfig config) {
        String base = config.setting("base-url");
        Document doc = Jsoup.parse(html, base);
        List<RawListing> listings = new ArrayList<>();
        for (Element data : doc.select("table.item div.data")) {
            Element cell = data.parent();
            Element link = data.selectFirst("h4 a");
            if (cell == null || link == null) {
                continue;
            }
            String itemNo = data.select("div").stream().map(Element::ownText)
                    .filter(t -> t.startsWith("ItemNo:")).findFirst().orElse("").replace("ItemNo:", "").strip();
            String artist = textOf(data, "div.art_name");
            String series = textOf(data, "div.srs_name");
            boolean sold = cell.selectFirst("img[src*=icon_sold]") != null;
            Element image = cell.selectFirst("div.pic img");
            listings.add(new RawListing(config.code(), itemNo.isEmpty() ? link.attr("href") : itemNo,
                    link.absUrl("href"), artist + ": " + link.text() + (series.isBlank() ? "" : " (" + series + ")"), series,
                    sold ? null : Text.amount(textOf(data, "div.price")).orElse(null), config.currency(),
                    ListingType.FIXED_PRICE, null, null, config.name(), !sold,
                    image == null ? List.of() : List.of(image.absUrl("src").replace("_150.", "_800."))));
        }
        return listings;
    }

    private static String textOf(Element root, String css) {
        Element element = root.selectFirst(css);
        return element == null ? "" : element.text();
    }
}
