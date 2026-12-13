package ca.evan.moonwatch.source;

public class SourceSkippedException extends RuntimeException {

    public SourceSkippedException(String message) {
        super(message);
    }
}
