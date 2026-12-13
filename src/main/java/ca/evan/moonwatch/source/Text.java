package ca.evan.moonwatch.source;

import org.jsoup.Jsoup;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class Text {

    private static final Pattern AMOUNT = Pattern.compile("(\\d{1,3}(?:[,.]\\d{3})+|\\d+)(?:\\.(\\d{1,2}))?");

    private Text() {
    }

    public static String htmlToText(String html) {
        if (html == null || html.isBlank()) {
            return "";
        }
        return Jsoup.parse(html).text().replace(' ', ' ').replaceAll("\\s+", " ").strip();
    }

    public static Optional<BigDecimal> amount(String text) {
        if (text == null) {
            return Optional.empty();
        }
        Matcher matcher = AMOUNT.matcher(text);
        if (!matcher.find()) {
            return Optional.empty();
        }
        String whole = matcher.group(1).replaceAll("[,.]", "");
        String cents = matcher.group(2);
        return Optional.of(new BigDecimal(cents == null ? whole : whole + "." + cents));
    }

    public static String truncate(String text, int max) {
        return text.length() <= max ? text : text.substring(0, max);
    }
}
