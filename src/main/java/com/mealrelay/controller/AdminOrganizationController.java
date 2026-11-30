package com.mealrelay.controller;

import com.mealrelay.dto.AdminViews.OrganizationRow;
import com.mealrelay.entity.VerificationStatus;
import com.mealrelay.exception.InvalidOrganizationStateException;
import com.mealrelay.security.MealRelayUserDetails;
import com.mealrelay.service.OrganizationVerificationService;
import java.util.Locale;
import java.util.Map;
import org.springframework.data.domain.Page;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * Admin pages for recipient organizations: verify, reject (with a reason), suspend (with a reason) and reinstate.
 * The decisions and their rules live in the service.
 */
@Controller
public class AdminOrganizationController {

    private static final int PAGE_SIZE = 20;

    private final OrganizationVerificationService verificationService;

    public AdminOrganizationController(OrganizationVerificationService verificationService) {
        this.verificationService = verificationService;
    }

    /** The tab is a status name, or "ALL"; anything else shows the pending ones. */
    @GetMapping("/admin/organizations")
    public String list(@RequestParam Map<String, String> params, Model model) {
        String tab = params.getOrDefault("status", "PENDING").toUpperCase(Locale.ROOT);
        VerificationStatus status;
        if (tab.equals("ALL")) {
            status = null;
        } else {
            try {
                status = VerificationStatus.valueOf(tab);
            } catch (IllegalArgumentException e) {
                status = VerificationStatus.PENDING;
                tab = "PENDING";
            }
        }
        Page<OrganizationRow> organizations = verificationService.list(status, ReportFilters.page(params), PAGE_SIZE);
        model.addAttribute("organizations", organizations);
        model.addAttribute("tab", tab);
        model.addAttribute("tabs", new String[]{"PENDING", "VERIFIED", "SUSPENDED", "REJECTED", "ALL"});
        model.addAttribute("pagerBase", ReportFilters.pagerBase("/admin/organizations", Map.of("status", tab)));
        return "admin/organizations";
    }

    @PostMapping("/admin/organizations/{id}/verify")
    public String verify(@PathVariable Long id, @AuthenticationPrincipal MealRelayUserDetails admin,
                         RedirectAttributes redirect) {
        return decide(redirect, () -> verificationService.verify(id, admin.getId()), "Organization verified.");
    }

    @PostMapping("/admin/organizations/{id}/reject")
    public String reject(@PathVariable Long id, @RequestParam(required = false) String reason,
                         @AuthenticationPrincipal MealRelayUserDetails admin, RedirectAttributes redirect) {
        return decide(redirect, () -> verificationService.reject(id, admin.getId(), reason), "Organization rejected.");
    }

    @PostMapping("/admin/organizations/{id}/suspend")
    public String suspend(@PathVariable Long id, @RequestParam(required = false) String reason,
                          @AuthenticationPrincipal MealRelayUserDetails admin, RedirectAttributes redirect) {
        return decide(redirect, () -> verificationService.suspend(id, admin.getId(), reason),
                "Organization suspended. Its active reservations were released.");
    }

    @PostMapping("/admin/organizations/{id}/reinstate")
    public String reinstate(@PathVariable Long id, @AuthenticationPrincipal MealRelayUserDetails admin,
                            RedirectAttributes redirect) {
        return decide(redirect, () -> verificationService.reinstate(id, admin.getId()), "Organization reinstated.");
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
