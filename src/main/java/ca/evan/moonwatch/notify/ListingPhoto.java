package ca.evan.moonwatch.notify;

import ca.evan.moonwatch.assessment.CandidateFolders;
import ca.evan.moonwatch.cli.Toolkit;
import ca.evan.moonwatch.listing.Listing;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URLConnection;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

public final class ListingPhoto {

    private ListingPhoto() {
    }

    public static OutboxEmail.Attachment attach(Toolkit toolkit, Listing listing) {
        String name = CandidateFolders.folderName(listing.id());
        byte[] bytes = null;
        if (!listing.imageUrls().isEmpty()) {
            try {
                bytes = toolkit.downloader().download(listing.imageUrls().getFirst());
            } catch (RuntimeException e) {
                bytes = null;
            }
        }
        try {
            if (bytes == null || bytes.length == 0) {
                Path prepared = toolkit.workspace().work("candidates", name, "images", "01.jpg");
                if (!Files.exists(prepared)) {
                    return null;
                }
                bytes = Files.readAllBytes(prepared);
            }
            String mime = URLConnection.guessContentTypeFromStream(new ByteArrayInputStream(bytes));
            if (mime == null || !mime.startsWith("image/")) {
                mime = "image/jpeg";
            }
            String filename = name + "." + mime.substring("image/".length()).replace("jpeg", "jpg");
            Path file = toolkit.workspace().work("outbox", "photos", filename).toAbsolutePath();
            Files.createDirectories(file.getParent());
            Files.write(file, bytes);
            String sha256 = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
            return new OutboxEmail.Attachment(file.toString(), filename, mime, sha256, true);
        } catch (IOException | NoSuchAlgorithmException e) {
            return null;
        }
    }
}
