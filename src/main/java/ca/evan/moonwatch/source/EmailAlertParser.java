package ca.evan.moonwatch.source;

import ca.evan.moonwatch.listing.ListingType;
import ca.evan.moonwatch.listing.RawListing;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public record EmailAlertParser(String sourceCode, String senderDomain, Pattern itemLink, String itemUrlTemplate,
                               String defaultCurrency, ListingType listingType) {

    private static final Pattern MONEY = Pattern.compile(
            "(US\\s?\\$|C\\s?\\$|CA\\s?\\$|CAD|USD|GBP|EUR|JPY|\\$|£|€|¥)\\s?(\\d{1,3}(?:,\\d{3})*(?:\\.\\d{2})?|\\d+(?:\\.\\d{2})?)");

    public static List<EmailAlertParser> defaults() {
        return List.of(
                new EmailAlertParser("ebay-alerts", "ebay.", Pattern.compile("ebay\\.[a-z.]+/itm/(?:[^/?\"]+/)?(\\d{9,})"),
                        "https://www.ebay.com/itm/%s", "USD", ListingType.FIXED_PRICE),
                new EmailAlertParser("liveauctioneers-alerts", "liveauctioneers.com",
                        Pattern.compile("liveauctioneers\\.com/item/(\\d+)"),
                        "https://www.liveauctioneers.com/item/%s", "USD", ListingType.AUCTION),
                new EmailAlertParser("invaluable-alerts", "invaluable.com",
                        Pattern.compile("invaluable\\.com/auction-lot/([a-z0-9-]+)"),
                        "https://www.invaluable.com/auction-lot/%s", "USD", ListingType.AUCTION));
    }

    public boolean handles(AlertEmail email) {
        return email.from() != null && email.from().toLowerCase().contains(senderDomain);
    }

    public List<RawListing> parse(AlertEmail email) {
        String body = email.body() == null ? "" : email.body();
        return body.contains("<") ? parseHtml(body) : parseText(body);
    }

    private List<RawListing> parseHtml(String html) {
        Map<String, RawListing> byId = new LinkedHashMap<>();
        for (Element link : Jsoup.parse(html).select("a[href]")) {
            Matcher matcher = itemLink.matcher(link.attr("href"));
            if (!matcher.find()) {
                continue;
            }
            String id = matcher.group(1);
            Element img = link.selectFirst("img");
            String title = link.text().isBlank() && img != null ? img.attr("alt") : link.text();
            RawListing existing = byId.get(id);
            if (title.isBlank() && existing != null) {
                continue;
            }
            Element container = link;
            Optional<Money> money = Optional.empty();
            for (int depth = 0; depth < 5 && container.parent() != null && money.isEmpty(); depth++) {
                container = container.parent();
                money = money(container.text());
            }
            List<String> images = new ArrayList<>(existing == null ? List.of() : existing.imageUrls());
            if (img != null && !img.attr("src").isBlank()) {
                images.add(img.attr("src"));
            }
            byId.put(id, listing(id, title.isBlank() && existing != null ? existing.title() : title,
                    container.text(), money.orElse(null), images));
        }
        byId.values().removeIf(l -> l.title().isBlank());
        return new ArrayList<>(byId.values());
    }

    private List<RawListing> parseText(String text) {
        Map<String, RawListing> byId = new LinkedHashMap<>();
        String[] lines = text.split("\\R");
        for (int i = 0; i < lines.length; i++) {
            Matcher matcher = itemLink.matcher(lines[i]);
            if (!matcher.find()) {
                continue;
            }
            String title = "";
            String fallback = "";
            for (int j = i - 1; j >= Math.max(0, i - 4) && title.isEmpty(); j--) {
                String candidate = lines[j].strip();
                if (candidate.isEmpty() || candidate.contains("http")) {
                    continue;
                }
                if (money(candidate).isEmpty()) {
                    title = candidate;
                } else if (fallback.isEmpty()) {
                    fallback = candidate;
                }
            }
            title = title.isEmpty() ? fallback : title;
            String window = String.join(" ", java.util.Arrays.copyOfRange(lines, Math.max(0, i - 3), Math.min(lines.length, i + 3)));
            byId.putIfAbsent(matcher.group(1), listing(matcher.group(1), title, window, money(window).orElse(null), List.of()));
        }
        byId.values().removeIf(l -> l.title().isBlank());
        return new ArrayList<>(byId.values());
    }

    private RawListing listing(String id, String title, String context, Money money, List<String> images) {
        ListingType type = listingType == ListingType.FIXED_PRICE && context.toLowerCase().matches(".*\\bbids?\\b.*")
                ? ListingType.AUCTION : listingType;
        return new RawListing(sourceCode, id, itemUrlTemplate.formatted(id), title.strip(), Text.truncate(context, 1000),
                money == null ? null : money.amount(), money == null ? defaultCurrency : money.currency(), type,
                null, null, null, true, images);
    }

    Optional<Money> money(String text) {
        Matcher matcher = MONEY.matcher(text);
        if (!matcher.find()) {
            return Optional.empty();
        }
        String symbol = matcher.group(1).replace(" ", "");
        String currency = switch (symbol) {
            case "C$", "CA$", "CAD" -> "CAD";
            case "US$", "USD" -> "USD";
            case "£", "GBP" -> "GBP";
            case "€", "EUR" -> "EUR";
            case "¥", "JPY" -> "JPY";
            default -> defaultCurrency;
        };
        return Optional.of(new Money(new BigDecimal(matcher.group(2).replace(",", "")), currency));
    }

    record Money(BigDecimal amount, String currency) {
    }
}
