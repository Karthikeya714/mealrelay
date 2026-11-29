package com.mealrelay.controller;

import com.mealrelay.config.AppProperties;
import com.mealrelay.dto.HandoverCode;
import com.mealrelay.dto.PickupView;
import com.mealrelay.exception.PickupConflictException;
import com.mealrelay.security.MealRelayUserDetails;
import com.mealrelay.service.PickupService;
import java.time.ZoneId;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

/**
 * Volunteer pages: the pickup board, the volunteer's own pickups and the steps of a pickup. URL access is limited
 * to VOLUNTEER by SecurityConfig. The browser sends only ids and short texts; every rule is decided by
 * {@link PickupService}.
 */
@Controller
@RequestMapping("/volunteer")
public class VolunteerController {

    private static final int HOME_TASKS = 3;

    private final PickupService pickupService;
    private final ZoneId timeZone;

    public VolunteerController(PickupService pickupService, AppProperties properties) {
        this.pickupService = pickupService;
        this.timeZone = properties.timeZone();
    }

    @ModelAttribute("timeZone")
    String timeZone() {
        return timeZone.getId();
    }

    @GetMapping("/home")
    public String home(@AuthenticationPrincipal MealRelayUserDetails user, Model model) {
        model.addAttribute("activeCount", pickupService.activeCount(user.getId()));
        model.addAttribute("tasks", pickupService.openTasks(user.getId(), 0, HOME_TASKS));
        return "volunteer/home";
    }

    @GetMapping("/tasks")
    public String tasks(@AuthenticationPrincipal MealRelayUserDetails user,
                        @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "10") int size,
                        Model model) {
        model.addAttribute("page", pickupService.openTasks(user.getId(), page, size));
        return "volunteer/tasks";
    }

    /** Post-redirect-get, so reloading the page after accepting never submits the form again. */
    @PostMapping("/tasks/{reservationId}/accept")
    public String accept(@AuthenticationPrincipal MealRelayUserDetails user, @PathVariable Long reservationId,
                         RedirectAttributes redirect) {
        try {
            PickupView pickup = pickupService.accept(user.getId(), reservationId);
            redirect.addFlashAttribute("success", "Pickup accepted. The addresses are shown below.");
            return "redirect:/volunteer/assignments/" + pickup.id();
        } catch (PickupConflictException e) {
            redirect.addFlashAttribute("error", e.getMessage());
            return "redirect:/volunteer/tasks";
        }
    }

    @GetMapping("/assignments")
    public String assignments(@AuthenticationPrincipal MealRelayUserDetails user, Model model) {
        model.addAttribute("pickups", pickupService.myPickups(user.getId()));
        return "volunteer/assignments";
    }

    @GetMapping("/assignments/{id}")
    public String assignment(@AuthenticationPrincipal MealRelayUserDetails user, @PathVariable Long id, Model model) {
        model.addAttribute("pickup", pickupService.get(user.getId(), id));
        return "volunteer/assignment-detail";
    }

    @PostMapping("/assignments/{id}/picked-up")
    public String pickedUp(@AuthenticationPrincipal MealRelayUserDetails user, @PathVariable Long id,
                           RedirectAttributes redirect) {
        return step(redirect, id, () -> {
            pickupService.markPickedUp(user.getId(), id);
            redirect.addFlashAttribute("success",
                    "Marked as picked up. When you reach the recipient, make a handover code for them to scan.");
        });
    }

    @PostMapping("/assignments/{id}/cancel")
    public String cancel(@AuthenticationPrincipal MealRelayUserDetails user, @PathVariable Long id,
                         @RequestParam(required = false) String reason, RedirectAttributes redirect) {
        try {
            pickupService.cancel(user.getId(), id, reason);
            redirect.addFlashAttribute("success", "Pickup cancelled. It is back on the board for other volunteers.");
            return "redirect:/volunteer/assignments";
        } catch (PickupConflictException e) {
            redirect.addFlashAttribute("error", e.getMessage());
            return "redirect:/volunteer/assignments/" + id;
        }
    }

    @PostMapping("/assignments/{id}/fail")
    public String fail(@AuthenticationPrincipal MealRelayUserDetails user, @PathVariable Long id,
                       @RequestParam(required = false) String reason, RedirectAttributes redirect) {
        return step(redirect, id, () -> {
            pickupService.fail(user.getId(), id, reason);
            redirect.addFlashAttribute("success", "Marked as failed. The reason has been recorded.");
        });
    }

    /** The code is shown once, on the page after the redirect, and is not stored anywhere readable. */
    @PostMapping("/assignments/{id}/handover-code")
    public String handoverCode(@AuthenticationPrincipal MealRelayUserDetails user, @PathVariable Long id,
                               RedirectAttributes redirect) {
        return step(redirect, id, () -> {
            String base = ServletUriComponentsBuilder.fromCurrentContextPath().build().toUriString();
            HandoverCode code = pickupService.createHandoverCode(user.getId(), id, base);
            redirect.addFlashAttribute("handoverCode", code);
        });
    }

    private String step(RedirectAttributes redirect, Long id, Runnable action) {
        try {
            action.run();
        } catch (PickupConflictException e) {
            redirect.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/volunteer/assignments/" + id;
    }
}
