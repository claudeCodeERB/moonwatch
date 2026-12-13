package ca.evan.moonwatch.source;

import ca.evan.moonwatch.listing.RawListing;

import java.time.Instant;
import java.util.List;

public interface ListingSource {

    String code();

    List<RawListing> fetch(Instant since);
}
