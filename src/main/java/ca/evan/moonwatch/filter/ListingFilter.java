package ca.evan.moonwatch.filter;

import ca.evan.moonwatch.listing.RawListing;

import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

public class ListingFilter {

    private static final Pattern ARTIST = Pattern.compile("(?i)yoshitoshi|芳年");

    private final List<String> seriesTerms;
    private final List<String> noiseTerms;
    private final List<Pattern> noise;
    private final BigDecimal maxPriceCad;
    private final DesignMatcher matcher;

    public ListingFilter(List<String> seriesTerms, List<String> noiseTerms, BigDecimal maxPriceCad, DesignMatcher matcher) {
        this.seriesTerms = seriesTerms.stream().map(t -> t.toLowerCase(Locale.ROOT)).toList();
        this.noiseTerms = List.copyOf(noiseTerms);
        this.noise = noiseTerms.stream()
                .map(t -> Pattern.compile("(?i)(?<![a-z])" + Pattern.quote(t) + "(?![a-z])")).toList();
        this.maxPriceCad = maxPriceCad;
        this.matcher = matcher;
    }

    public Result evaluate(RawListing listing, BigDecimal priceCad, boolean useDescription) {
        String text = useDescription ? listing.text() : listing.title();
        String lower = text.toLowerCase(Locale.ROOT);
        boolean series = seriesTerms.stream().anyMatch(lower::contains);
        List<Integer> designs = matcher.match(text);
        boolean artist = ARTIST.matcher(text).find();
        if (!series && !(artist && !designs.isEmpty())) {
            return Result.reject(artist ? "relevance: Yoshitoshi but no Moon series design or title" : "relevance: not Yoshitoshi Moon series", designs);
        }
        for (int i = 0; i < noise.size(); i++) {
            if (noise.get(i).matcher(listing.title()).find()) {
                return Result.reject("noise: " + noiseTerms.get(i), designs);
            }
        }
        if (!listing.available()) {
            return Result.reject("not available (sold or on hold)", designs);
        }
        if (priceCad != null && priceCad.compareTo(maxPriceCad) > 0) {
            return Result.reject("price: CA$" + priceCad.toPlainString() + " above ceiling CA$" + maxPriceCad.toPlainString(), designs);
        }
        return new Result(true, null, designs);
    }

    public record Result(boolean passed, String reason, List<Integer> designs) {

        static Result reject(String reason, List<Integer> designs) {
            return new Result(false, reason, designs);
        }
    }
}
