package com.mealrelay.controller;

import com.mealrelay.entity.ComplaintStatus;
import com.mealrelay.exception.InvalidComplaintException;
import com.mealrelay.security.MealRelayUserDetails;
import com.mealrelay.service.ComplaintService;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/** Admin review of complaints. */
@Controller
public class AdminComplaintController {

    private static final int PAGE_SIZE = 20;

    private final ComplaintService complaints;

    public AdminComplaintController(ComplaintService complaints) {
        this.complaints = complaints;
    }

    /** {@code tab=open} (default) shows complaints still to be handled, {@code tab=closed} the finished ones, {@code tab=all} both. */
    @GetMapping("/admin/complaints")
    public String list(@AuthenticationPrincipal MealRelayUserDetails admin, @RequestParam Map<String, String> params,
                       Model model) {
        String tab = params.getOrDefault("tab", "open").toLowerCase(Locale.ROOT);
        Set<ComplaintStatus> statuses;
        switch (tab) {
            case "closed" -> statuses = EnumSet.of(ComplaintStatus.RESOLVED, ComplaintStatus.DISMISSED);
            case "all" -> statuses = EnumSet.allOf(ComplaintStatus.class);
            default -> {
                tab = "open";
                statuses = EnumSet.of(ComplaintStatus.OPEN, ComplaintStatus.IN_REVIEW);
            }
        }
        model.addAttribute("complaints", complaints.list(admin.getId(), statuses, ReportFilters.page(params), PAGE_SIZE));
        model.addAttribute("tab", tab);
        model.addAttribute("pagerBase", ReportFilters.pagerBase("/admin/complaints", Map.of("tab", tab)));
        return "admin/complaints";
    }

    @GetMapping("/admin/complaints/{id}")
    public String detail(@AuthenticationPrincipal MealRelayUserDetails admin, @PathVariable Long id, Model model) {
        model.addAttribute("detail", complaints.detail(admin.getId(), id));
        return "admin/complaint-detail";
    }

    @PostMapping("/admin/complaints/{id}/review")
    public String review(@AuthenticationPrincipal MealRelayUserDetails admin, @PathVariable Long id,
                         @RequestParam(required = false) String status, @RequestParam(required = false) String note,
                         RedirectAttributes redirect) {
        try {
            ComplaintStatus target = status == null ? null : ComplaintStatus.valueOf(status.trim().toUpperCase(Locale.ROOT));
            complaints.review(admin.getId(), id, target, note);
            redirect.addFlashAttribute("success", "Complaint updated.");
        } catch (IllegalArgumentException e) {
            redirect.addFlashAttribute("error", "Please choose what to do with the complaint.");
        } catch (InvalidComplaintException e) {
            redirect.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/admin/complaints/" + id;
    }
}
