package ca.evan.moonwatch.source;

import ca.evan.moonwatch.listing.ListingType;
import ca.evan.moonwatch.listing.RawListing;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class BuyeeAlertParser implements AlertParser {

    public static final String SOURCE = "buyee-alerts";

    private static final Pattern ITEM = Pattern.compile("buyee\\.jp/item/yahoo/auction/([a-z]?\\d{6,})");
    private static final Pattern ORIGINAL_IMAGE = Pattern.compile("/i/(auctions\\.c\\.yimg\\.jp/[^?\"]+)");
    private static final Pattern PRICE = Pattern.compile("([\\d,]+)\\s*yen");
    private static final Pattern REMAINING = Pattern.compile("(\\d+)\\s*(day|hour|minute)\\(s\\)");
    private static final Pattern BIDS = Pattern.compile("(\\d+)\\s*bid\\(s\\)");

    @Override
    public String sourceCode() {
        return SOURCE;
    }

    @Override
    public boolean handles(AlertEmail email) {
        String from = email.from() == null ? "" : email.from().toLowerCase();
        return from.contains("buyee.jp") || email.body() != null && ITEM.matcher(email.body()).find();
    }

    @Override
    public List<RawListing> parse(AlertEmail email) {
        Instant sent = sentAt(email.date());
        Map<String, RawListing> byId = new LinkedHashMap<>();
        for (Element link : Jsoup.parse(email.body() == null ? "" : email.body()).select("a[href]")) {
            Matcher item = ITEM.matcher(link.attr("href"));
            Element img = link.selectFirst("img[alt]");
            if (!item.find() || img == null || img.attr("alt").isBlank() || byId.containsKey(item.group(1))) {
                continue;
            }
            String text = link.text();
            Matcher price = PRICE.matcher(text);
            Matcher bids = BIDS.matcher(text);
            Instant endsAt = endsAt(sent, text);
            List<String> images = img.attr("src").isBlank() ? List.of() : List.of(originalImage(img.attr("src")));
            String description = "Yahoo! Auctions Japan lot found through a Buyee saved-search email. "
                    + (bids.find() ? bids.group(1) + " bid(s) when the email was sent. " : "")
                    + (endsAt == null ? "" : "The email gave the time left only roughly, so the end time is approximate.");
            byId.put(item.group(1), new RawListing(SOURCE, item.group(1), "https://buyee.jp/item/yahoo/auction/" + item.group(1),
                    img.attr("alt"), description, price.find() ? new BigDecimal(price.group(1).replace(",", "")) : null,
                    "JPY", ListingType.AUCTION, endsAt, null, null, true, images));
        }
        return new ArrayList<>(byId.values());
    }

    public static String originalImage(String url) {
        Matcher original = ORIGINAL_IMAGE.matcher(url);
        return original.find() ? "https://" + original.group(1) : url;
    }

    private static Instant endsAt(Instant sent, String text) {
        Matcher remaining = REMAINING.matcher(text);
        if (sent == null || !remaining.find()) {
            return null;
        }
        long amount = Long.parseLong(remaining.group(1));
        return sent.plus(switch (remaining.group(2)) {
            case "day" -> Duration.ofDays(amount);
            case "hour" -> Duration.ofHours(amount);
            default -> Duration.ofMinutes(amount);
        });
    }

    private static Instant sentAt(String date) {
        if (date == null) {
            return null;
        }
        try {
            return OffsetDateTime.parse(date).toInstant();
        } catch (DateTimeParseException e) {
            return null;
        }
    }
}
