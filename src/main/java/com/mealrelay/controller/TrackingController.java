package com.mealrelay.controller;

import com.mealrelay.dto.TrackingView;
import com.mealrelay.exception.InvalidLocationException;
import com.mealrelay.security.MealRelayUserDetails;
import com.mealrelay.service.TrackingService;
import com.mealrelay.service.TrackingService.ShareResult;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseBody;

/**
 * Live tracking. The volunteer's device posts its position (JSON, with the CSRF token in a header) and the recipient's
 * page polls the latest one. URL access is limited by SecurityConfig (/volunteer, /recipient); every rule is decided
 * by {@link TrackingService}.
 */
@Controller
public class TrackingController {

    /** The body a volunteer's device sends. Accuracy is optional. */
    public record Position(Double latitude, Double longitude, Double accuracy) {
    }

    private final TrackingService tracking;

    public TrackingController(TrackingService tracking) {
        this.tracking = tracking;
    }

    @PostMapping("/volunteer/assignments/{id}/location")
    @ResponseBody
    public ResponseEntity<Map<String, String>> share(@AuthenticationPrincipal MealRelayUserDetails user, @PathVariable Long id,
                                                     @RequestBody Position position) {
        if (position == null || position.latitude() == null || position.longitude() == null) {
            return ResponseEntity.badRequest().body(Map.of("status", "invalid", "message", "A position needs a latitude and a longitude."));
        }
        try {
            ShareResult result = tracking.share(user.getId(), id, position.latitude(), position.longitude(), position.accuracy());
            return switch (result) {
                case STORED -> ResponseEntity.ok(Map.of("status", "stored"));
                case TOO_SOON -> ResponseEntity.ok(Map.of("status", "ignored"));
                case NOT_ALLOWED -> ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("status", "not-allowed",
                        "message", "Location sharing is only possible while you are carrying this food."));
            };
        } catch (InvalidLocationException e) {
            return ResponseEntity.badRequest().body(Map.of("status", "invalid", "message", e.getMessage()));
        }
    }

    @PostMapping("/volunteer/assignments/{id}/location/stop")
    @ResponseBody
    public ResponseEntity<Map<String, String>> stop(@AuthenticationPrincipal MealRelayUserDetails user, @PathVariable Long id) {
        tracking.stop(user.getId(), id);
        return ResponseEntity.ok(Map.of("status", "stopped"));
    }

    /** The recipient's tracking page. A pickup that is not theirs gives the same 404 as one that does not exist. */
    @GetMapping("/recipient/pickups/{id}/track")
    public String page(@AuthenticationPrincipal MealRelayUserDetails user, @PathVariable Long id, Model model) {
        TrackingView view = tracking.track(user.getId(), id);
        model.addAttribute("assignmentId", id);
        model.addAttribute("view", view);
        return "recipient/track";
    }

    /** The latest position, for the page to poll. Never cached by the browser. */
    @GetMapping("/recipient/pickups/{id}/track/position")
    @ResponseBody
    public ResponseEntity<TrackingView> position(@AuthenticationPrincipal MealRelayUserDetails user, @PathVariable Long id) {
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(tracking.track(user.getId(), id));
    }
}
