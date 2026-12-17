package ca.evan.moonwatch.source;

import ca.evan.moonwatch.listing.RawListing;

import java.util.List;

public interface AlertParser {

    String sourceCode();

    boolean handles(AlertEmail email);

    List<RawListing> parse(AlertEmail email);
}
