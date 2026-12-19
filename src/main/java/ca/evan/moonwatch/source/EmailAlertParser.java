package ca.evan.moonwatch.source;

import ca.evan.moonwatch.listing.ListingType;
import ca.evan.moonwatch.listing.RawListing;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.Month;
import java.time.MonthDay;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public record EmailAlertParser(String sourceCode, String senderDomain, Pattern itemLink, String itemUrlTemplate,
                               String defaultCurrency, ListingType listingType, boolean datedLots) implements AlertParser {

    private static final Pattern CALL_TO_ACTION = Pattern.compile(
            "(?i)(bid now|view|view item|view lot|view all.*|see more|see details|see the current bid|watch|shop now|buy it now|more info)");
    private static final Pattern GENERIC_TITLE = Pattern.compile("(?i)(item|lot|image|photo)");
    private static final Pattern LOT_DAY = Pattern.compile(
            "\\b(January|February|March|April|May|June|July|August|September|October|November|December)\\s+(\\d{1,2})\\b");
    private static final ZoneId SALE_ZONE = ZoneId.of("America/New_York");
    private static final Pattern LOT_SLUG_SUFFIX = Pattern.compile("-\\d+-c-[A-Za-z0-9]+$");
    private static final Pattern TRACKING_PAYLOAD = Pattern.compile("[?&]p=([A-Za-z0-9_+/=-]{20,})");

    private static final Pattern MONEY = Pattern.compile(
            "(US\\s?\\$|C\\s?\\$|CA\\s?\\$|CAD|USD|GBP|EUR|JPY|\\$|£|€|¥)\\s?(\\d{1,3}(?:,\\d{3})*(?:\\.\\d{2})?|\\d+(?:\\.\\d{2})?)");

    public static List<AlertParser> defaults() {
        return List.of(new BuyeeAlertParser(),
                new EmailAlertParser("ebay-alerts", "ebay.", Pattern.compile("ebay\\.[a-z.]+/itm/(?:[^/?\"]+/)?(\\d{9,})"),
                        "https://www.ebay.com/itm/%s", "USD", ListingType.FIXED_PRICE, false),
                new EmailAlertParser("liveauctioneers-alerts", "liveauctioneers.com",
                        Pattern.compile("liveauctioneers\\.com/item/(\\d+)"),
                        "https://www.liveauctioneers.com/item/%s", "USD", ListingType.AUCTION, false),
                new EmailAlertParser("invaluable-alerts", "invaluable.com",
                        Pattern.compile("invaluable\\.com/auction-lot/([A-Za-z0-9-]+)"),
                        "https://www.invaluable.com/auction-lot/%s", "USD", ListingType.AUCTION, true));
    }

    @Override
    public boolean handles(AlertEmail email) {
        String from = email.from() == null ? "" : email.from().toLowerCase();
        return from.contains(senderDomain) || email.body() != null && itemLink.matcher(email.body()).find();
    }

    @Override
    public List<RawListing> parse(AlertEmail email) {
        String body = email.body() == null ? "" : email.body();
        return body.contains("<") ? parseHtml(body, sentOn(email.date())) : parseText(body);
    }

    private static LocalDate sentOn(String date) {
        try {
            return date == null ? null : OffsetDateTime.parse(date).atZoneSameInstant(SALE_ZONE).toLocalDate();
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    static Instant saleDayEnd(String text, LocalDate sentOn) {
        Matcher matcher = LOT_DAY.matcher(text);
        if (sentOn == null || !matcher.find()) {
            return null;
        }
        try {
            LocalDate day = MonthDay.of(Month.valueOf(matcher.group(1).toUpperCase(Locale.ROOT)),
                    Integer.parseInt(matcher.group(2))).atYear(sentOn.getYear());
            if (day.isBefore(sentOn.minusDays(7))) {
                day = day.plusYears(1);
            }
            return day.atTime(23, 59).atZone(SALE_ZONE).toInstant();
        } catch (DateTimeException e) {
            return null;
        }
    }

    private List<RawListing> parseHtml(String html, LocalDate sentOn) {
        Map<String, RawListing> byId = new LinkedHashMap<>();
        for (Element link : Jsoup.parse(html).select("a[href]")) {
            Matcher matcher = itemLink.matcher(target(link));
            if (!matcher.find()) {
                continue;
            }
            String id = matcher.group(1);
            Element img = link.selectFirst("img");
            String text = CALL_TO_ACTION.matcher(link.text().strip()).matches() ? "" : link.text().strip();
            String alt = img == null ? "" : img.attr("alt").strip();
            String candidate = untruncated(text.isBlank() ? alt : text, id);
            RawListing existing = byId.get(id);
            String title = existing == null || candidate.length() > existing.title().length() ? candidate : existing.title();
            Optional<Money> money = Optional.empty();
            String context = existing == null ? "" : existing.description();
            if (existing == null || existing.price() == null) {
                Element container = link;
                for (int depth = 0; depth < 10 && container.parent() != null && money.isEmpty(); depth++) {
                    Element parent = container.parent();
                    if (otherItemIn(parent, id)) {
                        break;
                    }
                    container = parent;
                    money = money(container.text());
                }
                context = money.isPresent() || existing == null ? container.text() : context;
            }
            List<String> images = new ArrayList<>(existing == null ? List.of() : existing.imageUrls());
            String src = img == null ? "" : fullSize(img.attr("src"));
            if (!src.isBlank() && !images.contains(src)) {
                images.add(src);
            }
            Money price = money.orElse(existing == null || existing.price() == null ? null
                    : new Money(existing.price(), existing.currency()));
            byId.put(id, listing(id, title, context, price, images, datedLots ? saleDayEnd(context, sentOn) : null));
        }
        byId.values().removeIf(l -> l.title().isBlank() || GENERIC_TITLE.matcher(l.title()).matches());
        return new ArrayList<>(byId.values());
    }

    static String fullSize(String src) {
        return src.contains("p1.liveauctioneers.com/") ? src.replaceAll("\\?.*$", "") : src;
    }

    private boolean otherItemIn(Element element, String id) {
        for (Element link : element.select("a[href]")) {
            Matcher matcher = itemLink.matcher(target(link));
            if (matcher.find() && !matcher.group(1).equals(id)) {
                return true;
            }
        }
        return false;
    }

    private static String target(Element link) {
        return unwrapTracking(link.attr("href")) + " " + link.attr("title");
    }

    static String untruncated(String title, String id) {
        Matcher suffix = LOT_SLUG_SUFFIX.matcher(id);
        if (!suffix.find()) {
            return title;
        }
        String fromSlug = id.substring(0, suffix.start()).replace('-', ' ');
        boolean truncated = title.isBlank() || title.endsWith("...") || title.endsWith("\u2026");
        return truncated && fromSlug.length() > title.replaceAll("(\\.\\.\\.|\u2026)$", "").length() ? fromSlug + "..." : title;
    }

    static String unwrapTracking(String href) {
        Matcher payload = TRACKING_PAYLOAD.matcher(href);
        if (!payload.find()) {
            return href;
        }
        try {
            String decoded = new String(Base64.getUrlDecoder().decode(payload.group(1).replace('+', '-').replace('/', '_')
                    .replace("=", "")), StandardCharsets.UTF_8);
            return href + " " + decoded.replace("\\", "");
        } catch (IllegalArgumentException e) {
            return href;
        }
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
            byId.putIfAbsent(matcher.group(1), listing(matcher.group(1), title, window, money(window).orElse(null), List.of(), null));
        }
        byId.values().removeIf(l -> l.title().isBlank());
        return new ArrayList<>(byId.values());
    }

    private RawListing listing(String id, String title, String context, Money money, List<String> images, Instant endsAt) {
        ListingType type = listingType == ListingType.FIXED_PRICE && context.toLowerCase().matches(".*\\bbids?\\b.*")
                ? ListingType.AUCTION : listingType;
        return new RawListing(sourceCode, id, itemUrlTemplate.formatted(id), title.strip(), Text.truncate(context, 1000),
                money == null ? null : money.amount(), money == null ? defaultCurrency : money.currency(), type,
                endsAt, null, null, true, images);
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
