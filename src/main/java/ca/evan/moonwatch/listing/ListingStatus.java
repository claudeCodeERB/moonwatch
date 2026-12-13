package ca.evan.moonwatch.listing;

public enum ListingStatus {
    NEW,
    FILTERED_OUT,
    CANDIDATE,
    ALERTED,
    WATCHED,
    PASSED,
    ANALYSIS_FAILED,
    EXPIRED;

    public boolean isOpen() {
        return this == CANDIDATE || this == WATCHED || this == ALERTED || this == PASSED;
    }
}
