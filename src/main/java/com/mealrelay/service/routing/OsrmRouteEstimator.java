package com.mealrelay.service.routing;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mealrelay.config.TrackingProperties;
import com.mealrelay.service.matching.Coordinates;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Locale;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Asks an OSRM routing server for the driving route between two points. The two coordinates are sent to that server
 * (the public demo server by default), nothing else. A timeout, an error or an odd answer gives an empty result and the
 * caller falls back to a rough estimate. Coordinates are not written to the log.
 */
public class OsrmRouteEstimator implements RouteEstimator {

    private static final Logger log = LoggerFactory.getLogger(OsrmRouteEstimator.class);

    private final TrackingProperties properties;
    private final ObjectMapper mapper = new ObjectMapper();
    private final HttpClient client;

    public OsrmRouteEstimator(TrackingProperties properties) {
        this.properties = properties;
        this.client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(properties.routingTimeoutSeconds()))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    @Override
    public Optional<Route> route(Coordinates from, Coordinates to) {
        try {
            String base = properties.routingBaseUrl().replaceAll("/+$", "");
            URI uri = URI.create(String.format(Locale.ROOT, "%s/route/v1/driving/%.6f,%.6f;%.6f,%.6f?overview=false",
                    base, from.longitude(), from.latitude(), to.longitude(), to.latitude()));
            HttpRequest request = HttpRequest.newBuilder(uri)
                    .timeout(Duration.ofSeconds(properties.routingTimeoutSeconds()))
                    .header("User-Agent", properties.userAgent())
                    .GET().build();
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                log.warn("Routing server answered {}", response.statusCode());
                return Optional.empty();
            }
            JsonNode root = mapper.readTree(response.body());
            JsonNode first = root.path("routes").path(0);
            if (!"Ok".equals(root.path("code").asText()) || !first.has("distance") || !first.has("duration")) {
                return Optional.empty();
            }
            double meters = first.get("distance").asDouble(-1);
            double seconds = first.get("duration").asDouble(-1);
            if (meters < 0 || seconds < 0 || Double.isNaN(meters) || Double.isNaN(seconds)) {
                return Optional.empty();
            }
            return Optional.of(new Route(meters / 1000.0, seconds));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        } catch (Exception e) {
            log.warn("Route lookup failed ({})", e.getClass().getSimpleName());
            return Optional.empty();
        }
    }
}
