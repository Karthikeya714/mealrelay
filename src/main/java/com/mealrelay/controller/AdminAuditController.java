package com.mealrelay.controller;

import com.mealrelay.exception.InvalidFilterException;
import com.mealrelay.security.MealRelayUserDetails;
import com.mealrelay.service.AdminAuditService;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.data.domain.Page;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

/** Read-only view of the audit log for administrators. */
@Controller
public class AdminAuditController {

    private static final int PAGE_SIZE = 30;

    private final AdminAuditService audit;

    public AdminAuditController(AdminAuditService audit) {
        this.audit = audit;
    }

    @GetMapping("/admin/audit")
    public String search(@AuthenticationPrincipal MealRelayUserDetails admin, @RequestParam Map<String, String> params,
                         Model model) {
        String action = params.getOrDefault("action", "");
        String entityType = params.getOrDefault("entityType", "");
        String actor = params.getOrDefault("actor", "");
        boolean adminsOnly = "on".equals(params.get("adminsOnly"));
        model.addAttribute("action", action);
        model.addAttribute("entityType", entityType);
        model.addAttribute("actor", actor);
        model.addAttribute("adminsOnly", adminsOnly);
        model.addAttribute("from", params.getOrDefault("from", ""));
        model.addAttribute("to", params.getOrDefault("to", ""));
        Map<String, String> keep = new LinkedHashMap<>(params);
        keep.remove("page");
        model.addAttribute("pagerBase", ReportFilters.pagerBase("/admin/audit", keep));
        try {
            model.addAttribute("rows", audit.search(admin.getId(), action, entityType, actor, adminsOnly,
                    date(params.get("from")), date(params.get("to")), ReportFilters.page(params), PAGE_SIZE));
        } catch (InvalidFilterException e) {
            model.addAttribute("error", e.getMessage());
            model.addAttribute("rows", Page.empty());
        }
        return "admin/audit";
    }

    private static LocalDate date(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(value.trim());
        } catch (DateTimeParseException e) {
            throw new InvalidFilterException("Dates must look like 2026-11-30.");
        }
    }
}
