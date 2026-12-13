package ca.evan.moonwatch.listing;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

@JsonPropertyOrder(alphabetic = true)
public record Listing(
        String id,
        String source,
        String externalId,
        String url,
        String title,
        String description,
        BigDecimal price,
        String currency,
        BigDecimal priceCad,
        ListingType listingType,
        Instant auctionEndsAt,
        Integer lotSize,
        String seller,
        Instant firstSeenAt,
        Instant lastSeenAt,
        ListingStatus status,
        String filterReason,
        List<Integer> matchedDesigns,
        String duplicateGroup,
        String dhash,
        List<String> imageUrls,
        boolean needsAssessment,
        Shipping shipping) {

    public Listing {
        matchedDesigns = matchedDesigns == null ? List.of() : List.copyOf(matchedDesigns);
        imageUrls = imageUrls == null ? List.of() : List.copyOf(imageUrls);
    }

    public static Listing fromRaw(RawListing raw, Instant now) {
        return new Listing(raw.id(), raw.source(), raw.externalId(), raw.url(), raw.title(), raw.description(),
                raw.price(), raw.currency(), null, raw.listingType(), raw.auctionEndsAt(), raw.lotSize(), raw.seller(),
                now, now, ListingStatus.NEW, null, List.of(), null, null, raw.imageUrls(), false, raw.shipping());
    }

    public Listing withStatus(ListingStatus newStatus, String reason) {
        return new Listing(id, source, externalId, url, title, description, price, currency, priceCad, listingType,
                auctionEndsAt, lotSize, seller, firstSeenAt, lastSeenAt, newStatus, reason, matchedDesigns,
                duplicateGroup, dhash, imageUrls, needsAssessment, shipping);
    }

    public Listing withMatches(List<Integer> designs) {
        return new Listing(id, source, externalId, url, title, description, price, currency, priceCad, listingType,
                auctionEndsAt, lotSize, seller, firstSeenAt, lastSeenAt, status, filterReason, designs,
                duplicateGroup, dhash, imageUrls, needsAssessment, shipping);
    }

    public Listing withPriceCad(BigDecimal cad) {
        return new Listing(id, source, externalId, url, title, description, price, currency, cad, listingType,
                auctionEndsAt, lotSize, seller, firstSeenAt, lastSeenAt, status, filterReason, matchedDesigns,
                duplicateGroup, dhash, imageUrls, needsAssessment, shipping);
    }

    public Listing withHash(String hash, String group) {
        return new Listing(id, source, externalId, url, title, description, price, currency, priceCad, listingType,
                auctionEndsAt, lotSize, seller, firstSeenAt, lastSeenAt, status, filterReason, matchedDesigns,
                group, hash, imageUrls, needsAssessment, shipping);
    }

    public Listing withNeedsAssessment(boolean needed) {
        return new Listing(id, source, externalId, url, title, description, price, currency, priceCad, listingType,
                auctionEndsAt, lotSize, seller, firstSeenAt, lastSeenAt, status, filterReason, matchedDesigns,
                duplicateGroup, dhash, imageUrls, needed, shipping);
    }

    public Listing seenAgain(RawListing raw, Instant now) {
        return new Listing(id, source, externalId, raw.url(), raw.title(), raw.description(), raw.price(),
                raw.currency(), priceCad, raw.listingType(), raw.auctionEndsAt(), raw.lotSize(), raw.seller(),
                firstSeenAt, now, status, filterReason, matchedDesigns, duplicateGroup, dhash, raw.imageUrls(),
                needsAssessment, raw.shipping() == null ? shipping : raw.shipping());
    }

    public Listing withShipping(Shipping quote) {
        return new Listing(id, source, externalId, url, title, description, price, currency, priceCad, listingType,
                auctionEndsAt, lotSize, seller, firstSeenAt, lastSeenAt, status, filterReason, matchedDesigns,
                duplicateGroup, dhash, imageUrls, needsAssessment, quote);
    }

    public String groupKey() {
        return duplicateGroup == null ? id : duplicateGroup;
    }
}
