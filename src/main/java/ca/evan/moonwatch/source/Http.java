package ca.evan.moonwatch.source;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.SocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.time.Duration;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.LongSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;

public class Http {

    private static final Pattern CHARSET = Pattern.compile("charset=([\\w-]+)", Pattern.CASE_INSENSITIVE);

    private final HttpClient client;
    private final String userAgent;
    private final long minDelayMillis;
    private final Duration timeout;
    private final Map<String, Long> lastRequestAt = new HashMap<>();
    private final LongSupplier clock;

    public Http(String userAgent, long minDelayMillis, int timeoutSeconds) {
        this(buildClient(System.getenv()), userAgent, minDelayMillis, timeoutSeconds, System::currentTimeMillis);
    }

    public Http(HttpClient client, String userAgent, long minDelayMillis, int timeoutSeconds, LongSupplier clock) {
        this.client = client;
        this.userAgent = userAgent;
        this.minDelayMillis = minDelayMillis;
        this.timeout = Duration.ofSeconds(timeoutSeconds);
        this.clock = clock;
    }

    public String get(String url) {
        return get(url, Map.of());
    }

    public String get(String url, Map<String, String> headers) {
        HttpResponse<byte[]> response = send(url, headers);
        return new String(response.body(), charsetOf(response));
    }

    public byte[] getBytes(String url) {
        return send(url, Map.of()).body();
    }

    public String postForm(String url, Map<String, String> headers, String form) {
        HttpRequest.BodyPublisher body = HttpRequest.BodyPublishers.ofString(form);
        HttpResponse<byte[]> response = send(url, headers, "POST", body);
        return new String(response.body(), charsetOf(response));
    }

    private HttpResponse<byte[]> send(String url, Map<String, String> headers) {
        return send(url, headers, "GET", HttpRequest.BodyPublishers.noBody());
    }

    private HttpResponse<byte[]> send(String url, Map<String, String> headers, String method,
                                      HttpRequest.BodyPublisher body) {
        URI uri = safeUri(url);
        waitForHost(uri.getHost());
        HttpRequest.Builder request = HttpRequest.newBuilder(uri)
                .timeout(timeout)
                .header("User-Agent", userAgent)
                .header("Accept-Language", "en");
        headers.forEach(request::header);
        try {
            HttpResponse<byte[]> response = client.send(request.method(method, body).build(),
                    HttpResponse.BodyHandlers.ofByteArray());
            int status = response.statusCode();
            if (status == 403 || status == 429) {
                throw new SourceBlockedException(url, status);
            }
            if (status >= 400) {
                throw new IOException("HTTP " + status + " from " + url);
            }
            return response;
        } catch (IOException e) {
            throw new UncheckedIOException(e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted fetching " + url, e);
        }
    }

    private void waitForHost(String host) {
        Long last = lastRequestAt.get(host);
        long now = clock.getAsLong();
        if (last != null && now - last < minDelayMillis) {
            try {
                Thread.sleep(minDelayMillis - (now - last));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        lastRequestAt.put(host, clock.getAsLong());
    }

    static URI safeUri(String url) {
        StringBuilder out = new StringBuilder();
        for (byte b : url.getBytes(StandardCharsets.UTF_8)) {
            int c = b & 0xff;
            if (c > 0x20 && c < 0x7f && "\"<>\\^`{|}".indexOf(c) < 0) {
                out.append((char) c);
            } else {
                out.append('%').append(String.format("%02X", c));
            }
        }
        return URI.create(out.toString());
    }

    static Charset charsetOf(HttpResponse<?> response) {
        String type = response.headers().firstValue("Content-Type").orElse("");
        Matcher matcher = CHARSET.matcher(type);
        if (matcher.find()) {
            try {
                return Charset.forName(matcher.group(1));
            } catch (RuntimeException ignored) {
                return StandardCharsets.UTF_8;
            }
        }
        return StandardCharsets.UTF_8;
    }

    static HttpClient buildClient(Map<String, String> env) {
        HttpClient.Builder builder = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NORMAL)
                .connectTimeout(Duration.ofSeconds(20));
        ProxySelector selector = proxySelector(env);
        if (selector != null) {
            builder.proxy(selector);
        }
        SSLContext ssl = sslContext(env);
        if (ssl != null) {
            builder.sslContext(ssl);
        }
        return builder.build();
    }

    static ProxySelector proxySelector(Map<String, String> env) {
        String proxy = firstNonBlank(env.get("HTTPS_PROXY"), env.get("https_proxy"));
        if (proxy == null) {
            return null;
        }
        URI uri = URI.create(proxy.contains("://") ? proxy : "http://" + proxy);
        InetSocketAddress address = InetSocketAddress.createUnresolved(uri.getHost(), uri.getPort() > 0 ? uri.getPort() : 80);
        List<String> noProxy = Arrays.stream(firstNonBlank(env.get("NO_PROXY"), env.get("no_proxy"), "").split(","))
                .map(String::strip).filter(s -> !s.isEmpty()).toList();
        return new ProxySelector() {
            @Override
            public List<Proxy> select(URI target) {
                return bypass(target.getHost(), noProxy) ? List.of(Proxy.NO_PROXY) : List.of(new Proxy(Proxy.Type.HTTP, address));
            }

            @Override
            public void connectFailed(URI target, SocketAddress sa, IOException ioe) {
            }
        };
    }

    static boolean bypass(String host, List<String> noProxy) {
        if (host == null) {
            return true;
        }
        String lower = host.toLowerCase();
        for (String rule : noProxy) {
            String domain = rule.toLowerCase().replaceFirst("^\\*", "").replaceFirst("^\\.", "");
            if (rule.equals("*") || lower.equals(domain) || lower.endsWith("." + domain)) {
                return true;
            }
        }
        return false;
    }

    static SSLContext sslContext(Map<String, String> env) {
        String bundle = firstNonBlank(env.get("MOONWATCH_CA_BUNDLE"), env.get("SSL_CERT_FILE"));
        if (bundle == null || !Files.isReadable(Path.of(bundle))) {
            return null;
        }
        try {
            KeyStore store = KeyStore.getInstance(KeyStore.getDefaultType());
            store.load(null, null);
            TrustManagerFactory defaults = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            defaults.init((KeyStore) null);
            int index = 0;
            CertificateFactory factory = CertificateFactory.getInstance("X.509");
            try (InputStream in = Files.newInputStream(Path.of(bundle))) {
                for (Certificate cert : factory.generateCertificates(in)) {
                    store.setCertificateEntry("bundle-" + index++, cert);
                }
            }
            for (javax.net.ssl.TrustManager tm : defaults.getTrustManagers()) {
                if (tm instanceof javax.net.ssl.X509TrustManager x509) {
                    for (var cert : x509.getAcceptedIssuers()) {
                        store.setCertificateEntry("default-" + index++, cert);
                    }
                }
            }
            TrustManagerFactory combined = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            combined.init(store);
            SSLContext context = SSLContext.getInstance("TLS");
            context.init(null, combined.getTrustManagers(), null);
            return context;
        } catch (Exception e) {
            return null;
        }
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return null;
    }
}
