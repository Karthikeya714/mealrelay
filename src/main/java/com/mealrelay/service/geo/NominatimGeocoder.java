package com.mealrelay.service.geo;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mealrelay.config.GeocodingProperties;
import com.mealrelay.service.matching.Coordinates;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Looks addresses up on an OpenStreetMap Nominatim server.
 *
 * <p>The address is tried from most to least specific: the full address, then postal code and city, then the
 * city alone. A city-only match places the point at the middle of the city, which is good enough to rank
 * donations roughly but not to measure a short walk. Lookups are spaced at least one second apart to respect the
 * public server's usage policy, are cut off after a timeout, and never throw. Addresses are not written to the
 * log, because they are personal data.
 */
public class NominatimGeocoder implements Geocoder {

    private static final Logger log = LoggerFactory.getLogger(NominatimGeocoder.class);
    private static final long MIN_GAP_NANOS = Duration.ofSeconds(1).toNanos();

    private final GeocodingProperties properties;
    private final ObjectMapper mapper = new ObjectMapper();
    private final HttpClient client;
    private long nextAllowedAtNanos = System.nanoTime();

    public NominatimGeocoder(GeocodingProperties properties) {
        this.properties = properties;
        this.client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(properties.timeoutSeconds()))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    @Override
    public Optional<Coordinates> locate(String addressLine, String city, String postalCode) {
        try {
            for (String query : queries(addressLine, city, postalCode)) {
                Optional<Coordinates> found = search(query);
                if (found.isPresent()) {
                    return found;
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.warn("Address lookup interrupted");
        } catch (Exception e) {
            // Includes timeouts and a server that is down: distances are optional, so carry on without one.
            log.warn("Address lookup failed ({})", e.getClass().getSimpleName());
        }
        return Optional.empty();
    }

    private static List<String> queries(String addressLine, String city, String postalCode) {
        List<String> queries = new ArrayList<>();
        String line = clean(addressLine);
        String town = clean(city);
        String postal = clean(postalCode);
        if (!line.isEmpty() && !town.isEmpty()) {
            queries.add(join(line, town, postal));
        }
        if (!postal.isEmpty() && !town.isEmpty()) {
            queries.add(join(postal, town));
        }
        if (!town.isEmpty()) {
            queries.add(town);
        }
        return queries.stream().distinct().toList();
    }

    private static String clean(String value) {
        return value == null ? "" : value.trim();
    }

    private static String join(String... parts) {
        List<String> kept = new ArrayList<>();
        for (String part : parts) {
            if (!part.isEmpty()) {
                kept.add(part);
            }
        }
        return String.join(", ", kept);
    }

    private Optional<Coordinates> search(String query) throws Exception {
        awaitTurn();
        StringBuilder url = new StringBuilder(properties.baseUrl().replaceAll("/+$", ""))
                .append("/search?format=jsonv2&limit=1&q=")
                .append(URLEncoder.encode(query, StandardCharsets.UTF_8));
        if (!properties.countryCodes().isBlank()) {
            url.append("&countrycodes=")
                    .append(URLEncoder.encode(properties.countryCodes().trim(), StandardCharsets.UTF_8));
        }
        HttpRequest request = HttpRequest.newBuilder(URI.create(url.toString()))
                .timeout(Duration.ofSeconds(properties.timeoutSeconds()))
                .header("User-Agent", properties.userAgent())
                .header("Accept", "application/json")
                .GET()
                .build();
        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) {
            log.warn("Address lookup answered HTTP {}", response.statusCode());
            return Optional.empty();
        }
        JsonNode results = mapper.readTree(response.body());
        if (!results.isArray() || results.isEmpty()) {
            return Optional.empty();
        }
        double latitude = Double.parseDouble(results.get(0).path("lat").asText());
        double longitude = Double.parseDouble(results.get(0).path("lon").asText());
        if (Double.isNaN(latitude) || Double.isNaN(longitude) || Math.abs(latitude) > 90 || Math.abs(longitude) > 180) {
            return Optional.empty();
        }
        return Optional.of(new Coordinates(latitude, longitude));
    }

    /** Keeps requests at least one second apart, however many users save an address at the same moment. */
    private synchronized void awaitTurn() throws InterruptedException {
        long wait = nextAllowedAtNanos - System.nanoTime();
        if (wait > 0) {
            Thread.sleep(Duration.ofNanos(wait));
        }
        nextAllowedAtNanos = System.nanoTime() + MIN_GAP_NANOS;
    }
}
