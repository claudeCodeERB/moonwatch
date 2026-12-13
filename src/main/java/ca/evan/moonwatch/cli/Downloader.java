package ca.evan.moonwatch.cli;

@FunctionalInterface
public interface Downloader {

    byte[] download(String url);
}
