package com.mealrelay.controller;

import com.mealrelay.security.MealRelayUserDetails;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/**
 * Landing pages after sign-in, one per role. URL access is restricted by SecurityConfig.
 * They are placeholders until the workflows of later phases are added.
 */
@Controller
public class RoleHomeController {

    /** Sends the signed-in user to the home page that matches their role. */
    @GetMapping("/dashboard")
    public String dashboard(@AuthenticationPrincipal MealRelayUserDetails user) {
        return switch (user.getRole()) {
            case DONOR -> "redirect:/donor/home";
            case RECIPIENT -> "redirect:/recipient/home";
            case VOLUNTEER -> "redirect:/volunteer/home";
            case ADMIN -> "redirect:/admin/home";
        };
    }

    @GetMapping("/volunteer/home")
    public String volunteerHome() {
        return "volunteer/home";
    }

    @GetMapping("/admin/home")
    public String adminHome() {
        return "admin/home";
    }
}
