package ca.evan.moonwatch.source;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.Charset;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class HttpTest {

    private HttpServer server;
    private String base;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/sjis", exchange -> {
            byte[] body = "月百姿".getBytes(Charset.forName("Shift_JIS"));
            exchange.getResponseHeaders().add("Content-Type", "text/html; charset=Shift_JIS");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.createContext("/limited", exchange -> {
            exchange.sendResponseHeaders(429, -1);
            exchange.close();
        });
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private Http http() {
        return new Http(HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).build(), "moonwatch-test", 0, 5, System::currentTimeMillis);
    }

    @Test
    void TC01_shiftJisResponse_get_decodesUsingHeaderCharset() {
        assertEquals("月百姿", http().get(base + "/sjis"));
    }

    @Test
    void TC02_http429_get_throwsSourceBlocked() {
        SourceBlockedException blocked = assertThrows(SourceBlockedException.class, () -> http().get(base + "/limited"));
        assertEquals(429, blocked.status());
    }

    @Test
    void TC03_httpsProxyEnv_proxySelector_routesThroughProxyExceptNoProxyHosts() {
        var selector = Http.proxySelector(Map.of("HTTPS_PROXY", "http://127.0.0.1:37517", "NO_PROXY", "localhost,.svc.cluster.local"));

        List<Proxy> viaProxy = selector.select(URI.create("https://egenolfgallery.com/products.json"));
        assertEquals(Proxy.Type.HTTP, viaProxy.getFirst().type());
        assertEquals(Proxy.NO_PROXY, selector.select(URI.create("http://localhost:8080/")).getFirst());
        assertEquals(Proxy.NO_PROXY, selector.select(URI.create("http://api.svc.cluster.local/")).getFirst());
    }

    @Test
    void TC04_urlWithRawNonAsciiAndSpace_safeUri_percentEncodesOnlyUnsafeCharacters() {
        URI uri = Http.safeUri("https://www.japanese-finearts.com/item/list2/A1-101-144-02/Yoshitoshi/the-Moon-\u2019house x?q=1%20a");

        assertEquals("https://www.japanese-finearts.com/item/list2/A1-101-144-02/Yoshitoshi/the-Moon-%E2%80%99house%20x?q=1%20a", uri.toString());
    }
}
