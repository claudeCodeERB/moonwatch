package ca.evan.moonwatch.listing;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

public record RawListing(
        String source,
        String externalId,
        String url,
        String title,
        String description,
        BigDecimal price,
        String currency,
        ListingType listingType,
        Instant auctionEndsAt,
        Integer lotSize,
        String seller,
        boolean available,
        List<String> imageUrls,
        Shipping shipping) {

    public RawListing(String source, String externalId, String url, String title, String description, BigDecimal price,
                      String currency, ListingType listingType, Instant auctionEndsAt, Integer lotSize, String seller,
                      boolean available, List<String> imageUrls) {
        this(source, externalId, url, title, description, price, currency, listingType, auctionEndsAt, lotSize, seller,
                available, imageUrls, null);
    }

    public RawListing {
        imageUrls = imageUrls == null ? List.of() : List.copyOf(imageUrls);
        description = description == null ? "" : description;
        title = title == null ? "" : title.strip();
    }

    public String id() {
        return source + ":" + externalId;
    }

    public String text() {
        return title + "\n" + description;
    }
}
