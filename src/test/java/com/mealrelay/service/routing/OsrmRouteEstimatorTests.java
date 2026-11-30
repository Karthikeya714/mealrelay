package com.mealrelay.service.routing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.mealrelay.config.TrackingProperties;
import com.mealrelay.service.matching.Coordinates;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The routing client against a local stand-in server: what it asks, what it accepts, and that it never throws. */
class OsrmRouteEstimatorTests {

    private static final Coordinates FROM = new Coordinates(17.385, 78.4867);
    private static final Coordinates TO = new Coordinates(17.4, 78.5);

    private HttpServer server;
    private final AtomicReference<String> requestedUri = new AtomicReference<>();
    private final AtomicReference<String> userAgent = new AtomicReference<>();
    private volatile int status = 200;
    private volatile String body = "";
    private volatile long delayMillis = 0;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            requestedUri.set(exchange.getRequestURI().toString());
            userAgent.set(exchange.getRequestHeaders().getFirst("User-Agent"));
            try {
                Thread.sleep(delayMillis);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
            if (bytes.length > 0) {
                exchange.getResponseBody().write(bytes);
            }
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    private OsrmRouteEstimator estimator(String baseUrl) {
        return new OsrmRouteEstimator(new TrackingProperties(true, baseUrl, "MealRelay-test", 1, 5, 120, 120, 30, 25, 1.4));
    }

    private OsrmRouteEstimator estimator() {
        return estimator("http://127.0.0.1:" + server.getAddress().getPort() + "/");
    }

    @Test
    void asksForTheDrivingRouteWithLongitudeFirstAndIdentifiesItself() {
        body = "{\"code\":\"Ok\",\"routes\":[{\"distance\":3888.9,\"duration\":260.9}]}";

        Optional<RouteEstimator.Route> route = estimator().route(FROM, TO);

        assertThat(requestedUri.get()).isEqualTo("/route/v1/driving/78.486700,17.385000;78.500000,17.400000?overview=false");
        assertThat(userAgent.get()).isEqualTo("MealRelay-test");
        assertThat(route).isPresent();
        assertThat(route.get().distanceKm()).isEqualTo(3.8889, org.assertj.core.data.Offset.offset(0.00001));
        assertThat(route.get().durationSeconds()).isEqualTo(260.9);
    }

    @Test
    void anythingOtherThanAGoodAnswerGivesNothingInsteadOfAnError() {
        String[] bad = {
                "{\"code\":\"NoRoute\",\"routes\":[]}",
                "{\"code\":\"Ok\",\"routes\":[]}",
                "{\"code\":\"Ok\",\"routes\":[{\"distance\":100}]}",
                "{\"code\":\"Ok\",\"routes\":[{\"distance\":-5,\"duration\":10}]}",
                "{\"code\":\"Ok\",\"routes\":[{\"distance\":5,\"duration\":-10}]}",
                "not json at all", "", "[]"};
        for (String answer : bad) {
            body = answer;
            assertThat(estimator().route(FROM, TO)).as(answer).isEmpty();
        }
    }

    @Test
    void errorStatusesGiveNothing() {
        for (int code : new int[]{400, 404, 429, 500, 503}) {
            status = code;
            body = "{\"code\":\"Ok\",\"routes\":[{\"distance\":1,\"duration\":1}]}";
            assertThat(estimator().route(FROM, TO)).as("status " + code).isEmpty();
        }
    }

    @Test
    void aServerThatIsDownOrTooSlowGivesNothingQuickly() {
        String url = "http://127.0.0.1:" + server.getAddress().getPort();
        server.stop(0);
        assertThat(estimator(url).route(FROM, TO)).as("connection refused").isEmpty();

        // a fresh server that answers after the 1 second limit
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", exchange -> {
                try {
                    Thread.sleep(2500);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                exchange.close();
            });
            server.start();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        long started = System.nanoTime();
        assertThat(estimator().route(FROM, TO)).as("timeout").isEmpty();
        assertThat((System.nanoTime() - started) / 1_000_000).as("gave up after about the 1 second limit").isLessThan(2400);
    }

    @Test
    void aMalformedBaseUrlGivesNothingInsteadOfThrowing() {
        assertThat(estimator("not a url").route(FROM, TO)).isEmpty();
    }

    @Test
    void theNoOpEstimatorNeverCallsAnything() {
        assertThat(new NoOpRouteEstimator().route(FROM, TO)).isEmpty();
        assertThatThrownBy(() -> new TrackingProperties(true, "x", "ua", 0, 5, 120, 120, 30, 25, 1.4)).isInstanceOf(IllegalArgumentException.class);
    }
}
