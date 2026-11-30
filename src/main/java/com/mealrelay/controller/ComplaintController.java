package com.mealrelay.controller;

import com.mealrelay.entity.ComplaintCategory;
import com.mealrelay.exception.InvalidComplaintException;
import com.mealrelay.exception.ResourceNotFoundException;
import com.mealrelay.security.MealRelayUserDetails;
import com.mealrelay.service.ComplaintService;
import java.util.Locale;
import java.util.Map;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/** Donors, recipients and volunteers report a problem about a donation they took part in, and follow what happened. */
@Controller
public class ComplaintController {

    private static final int PAGE_SIZE = 10;

    private final ComplaintService complaints;

    public ComplaintController(ComplaintService complaints) {
        this.complaints = complaints;
    }

    @GetMapping("/complaints")
    public String mine(@AuthenticationPrincipal MealRelayUserDetails user, @RequestParam Map<String, String> params, Model model) {
        model.addAttribute("complaints", complaints.mine(user.getId(), ReportFilters.page(params), PAGE_SIZE));
        model.addAttribute("pagerBase", ReportFilters.pagerBase("/complaints", Map.of()));
        return "complaints/list";
    }

    @GetMapping("/complaints/new")
    public String form(@AuthenticationPrincipal MealRelayUserDetails user, @RequestParam Long donationId, Model model) {
        if (!complaints.mayComplainAbout(user.getId(), donationId)) {
            throw new ResourceNotFoundException("Donation not found");
        }
        model.addAttribute("donationId", donationId);
        model.addAttribute("donationTitle", complaints.donationTitleFor(user.getId(), donationId));
        model.addAttribute("categories", ComplaintCategory.values());
        return "complaints/form";
    }

    @PostMapping("/complaints")
    public String file(@AuthenticationPrincipal MealRelayUserDetails user, @RequestParam Long donationId,
                       @RequestParam(required = false) String category, @RequestParam(required = false) String description,
                       RedirectAttributes redirect) {
        try {
            ComplaintCategory parsed = category == null || category.isBlank() ? null
                    : ComplaintCategory.valueOf(category.trim().toUpperCase(Locale.ROOT));
            complaints.file(user.getId(), donationId, parsed, description);
            redirect.addFlashAttribute("success", "Thank you. An administrator will look at your report.");
            return "redirect:/complaints";
        } catch (IllegalArgumentException e) {
            redirect.addFlashAttribute("error", "Please choose what the problem is about.");
        } catch (InvalidComplaintException e) {
            redirect.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/complaints/new?donationId=" + donationId;
    }
}
