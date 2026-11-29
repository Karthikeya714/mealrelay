package com.mealrelay.controller;

import com.mealrelay.exception.InvalidOrganizationStateException;
import com.mealrelay.security.MealRelayUserDetails;
import com.mealrelay.service.OrganizationVerificationService;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/** Admin queue for verifying recipient organizations. Decisions are made by the service. */
@Controller
public class AdminOrganizationController {

    private final OrganizationVerificationService verificationService;

    public AdminOrganizationController(OrganizationVerificationService verificationService) {
        this.verificationService = verificationService;
    }

    @GetMapping("/admin/organizations")
    public String pending(Model model) {
        model.addAttribute("pending", verificationService.listPendingRecipientOrganizations());
        return "admin/organizations";
    }

    @PostMapping("/admin/organizations/{id}/verify")
    public String verify(@PathVariable Long id, @AuthenticationPrincipal MealRelayUserDetails admin,
                         RedirectAttributes redirect) {
        return decide(redirect, () -> verificationService.verify(id, admin.getId()), "Organization verified.");
    }

    @PostMapping("/admin/organizations/{id}/reject")
    public String reject(@PathVariable Long id, @AuthenticationPrincipal MealRelayUserDetails admin,
                         RedirectAttributes redirect) {
        return decide(redirect, () -> verificationService.reject(id, admin.getId()), "Organization rejected.");
    }

    private String decide(RedirectAttributes redirect, Runnable decision, String successMessage) {
        try {
            decision.run();
            redirect.addFlashAttribute("success", successMessage);
        } catch (InvalidOrganizationStateException e) {
            redirect.addFlashAttribute("error", e.getMessage());
        } catch (ObjectOptimisticLockingFailureException e) {
            redirect.addFlashAttribute("error", "Another administrator changed this organization. Please review it again.");
        }
        return "redirect:/admin/organizations";
    }
}
