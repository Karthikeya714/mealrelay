package com.mealrelay.service.geo;

import static org.assertj.core.api.Assertions.assertThat;

import com.mealrelay.config.GeocodingProperties;
import com.mealrelay.service.matching.Coordinates;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * The HTTP client against a small local server that behaves like Nominatim, so real requests are made but the
 * internet is never touched.
 */
class NominatimGeocoderTests {

    private record Seen(String query, String userAgent) {
    }

    private HttpServer server;
    private final List<Seen> requests = new CopyOnWriteArrayList<>();

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    /** Starts the fake server. The responder gets the decoded "q" parameter and returns [status, body]. */
    private String start(Function<String, Map.Entry<Integer, String>> responder) throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/search", exchange -> {
            String raw = exchange.getRequestURI().getRawQuery();
            String q = "";
            for (String pair : raw.split("&")) {
                if (pair.startsWith("q=")) {
                    q = URLDecoder.decode(pair.substring(2), StandardCharsets.UTF_8);
                }
            }
            requests.add(new Seen(raw, exchange.getRequestHeaders().getFirst("User-Agent")));
            Map.Entry<Integer, String> answer = responder.apply(q);
            byte[] body = answer.getValue().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(answer.getKey(), body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private static NominatimGeocoder geocoder(String baseUrl, String countryCodes, int timeoutSeconds) {
        return new NominatimGeocoder(new GeocodingProperties(true, baseUrl, "MealRelay-Test/1.0", countryCodes,
                timeoutSeconds));
    }

    private static final String PUNE = "[{\"lat\":\"18.5204303\",\"lon\":\"73.8567437\",\"display_name\":\"Pune\"}]";

    @Test
    void readsTheFirstResultAndSendsAnIdentifyingUserAgent() throws Exception {
        String base = start(q -> Map.entry(200, PUNE));

        Optional<Coordinates> point = geocoder(base, "", 3).locate("12 River Road", "Pune", "411001");

        assertThat(point).isPresent();
        assertThat(point.get().latitude()).isEqualTo(18.5204303);
        assertThat(point.get().longitude()).isEqualTo(73.8567437);
        assertThat(requests).hasSize(1);
        assertThat(requests.get(0).userAgent()).isEqualTo("MealRelay-Test/1.0");
        assertThat(requests.get(0).query()).contains("format=jsonv2").contains("limit=1");
    }

    @Test
    void theFullAddressIsAskedFirst() throws Exception {
        List<String> asked = new CopyOnWriteArrayList<>();
        String base = start(q -> {
            asked.add(q);
            return Map.entry(200, PUNE);
        });

        geocoder(base, "", 3).locate("12 River Road", "Pune", "411001");

        assertThat(asked).containsExactly("12 River Road, Pune, 411001");
    }

    @Test
    void fallsBackFromTheFullAddressToPostalCodeAndCityThenToTheCity() throws Exception {
        List<String> asked = new CopyOnWriteArrayList<>();
        String base = start(q -> {
            asked.add(q);
            return Map.entry(200, q.equals("Pune") ? PUNE : "[]");
        });

        Optional<Coordinates> point = geocoder(base, "", 5).locate("12 River Road", "Pune", "411001");

        assertThat(point).isPresent();
        assertThat(asked).containsExactly("12 River Road, Pune, 411001", "411001, Pune", "Pune");
    }

    @Test
    void emptyWhenNothingMatches() throws Exception {
        String base = start(q -> Map.entry(200, "[]"));

        assertThat(geocoder(base, "", 3).locate("Nowhere", "Nowhereville", null)).isEmpty();
    }

    @Test
    void countryCodesNarrowTheSearchWhenConfigured() throws Exception {
        String base = start(q -> Map.entry(200, PUNE));

        geocoder(base, "in", 3).locate("12 River Road", "Pune", null);

        assertThat(requests.get(0).query()).contains("countrycodes=in");
    }

    @Test
    void noCountryFilterIsSentByDefault() throws Exception {
        String base = start(q -> Map.entry(200, PUNE));

        geocoder(base, "", 3).locate("12 River Road", "Pune", null);

        assertThat(requests.get(0).query()).doesNotContain("countrycodes");
    }

    @Test
    void aServerErrorGivesNoPointAndNoException() throws Exception {
        String base = start(q -> Map.entry(503, "busy"));

        assertThat(geocoder(base, "", 3).locate("12 River Road", "Pune", "411001")).isEmpty();
    }

    @Test
    void garbageInTheResponseGivesNoPointAndNoException() throws Exception {
        String base = start(q -> Map.entry(200, "<html>not json</html>"));

        assertThat(geocoder(base, "", 3).locate("12 River Road", "Pune", "411001")).isEmpty();
    }

    @Test
    void impossibleCoordinatesAreRejected() throws Exception {
        String base = start(q -> Map.entry(200, "[{\"lat\":\"95.0\",\"lon\":\"10.0\"}]"));

        assertThat(geocoder(base, "", 3).locate("12 River Road", "Pune", null)).isEmpty();
    }

    @Test
    void aSlowServerIsAbandonedAfterTheTimeout() throws Exception {
        String base = start(q -> {
            try {
                Thread.sleep(3000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return Map.entry(200, PUNE);
        });

        long started = System.nanoTime();
        Optional<Coordinates> point = geocoder(base, "", 1).locate("12 River Road", "Pune", null);
        long seconds = (System.nanoTime() - started) / 1_000_000_000L;

        assertThat(point).isEmpty();
        // two attempts of one second each; without the timeout this would take six seconds
        assertThat(seconds).isLessThan(5);
    }

    @Test
    void aServerThatIsDownGivesNoPointAndNoException() throws Exception {
        String base = start(q -> Map.entry(200, PUNE));
        server.stop(0);

        assertThat(geocoder(base, "", 2).locate("12 River Road", "Pune", null)).isEmpty();
    }

    @Test
    void lookupsAreSpacedAtLeastOneSecondApart() throws Exception {
        String base = start(q -> Map.entry(200, PUNE));
        NominatimGeocoder geocoder = geocoder(base, "", 3);

        long started = System.nanoTime();
        geocoder.locate("1 A Street", "Pune", null);
        geocoder.locate("2 B Street", "Pune", null);
        long millis = (System.nanoTime() - started) / 1_000_000L;

        assertThat(millis).isGreaterThanOrEqualTo(900);
    }

    @Test
    void blankInputGivesNoLookupAtAll() throws Exception {
        String base = start(q -> Map.entry(200, PUNE));

        assertThat(geocoder(base, "", 3).locate("  ", " ", null)).isEmpty();
        assertThat(requests).isEmpty();
    }

    @Test
    void theNoOpGeocoderNeverFindsAnything() {
        assertThat(new NoOpGeocoder().locate("12 River Road", "Pune", "411001")).isEmpty();
    }
}
