package ca.evan.moonwatch.source;

public class SourceBlockedException extends RuntimeException {

    private final int status;

    public SourceBlockedException(String url, int status) {
        super("HTTP " + status + " from " + url);
        this.status = status;
    }

    public int status() {
        return status;
    }
}
