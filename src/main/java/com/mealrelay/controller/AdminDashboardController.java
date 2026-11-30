package com.mealrelay.controller;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mealrelay.config.AppProperties;
import com.mealrelay.dto.Analytics.AdminDashboard;
import com.mealrelay.dto.Analytics.DayPoint;
import com.mealrelay.dto.Analytics.DeliveryRow;
import com.mealrelay.dto.Analytics.Filter;
import com.mealrelay.dto.Analytics.StatusRow;
import com.mealrelay.entity.DonationStatus;
import com.mealrelay.entity.QuantityUnit;
import com.mealrelay.exception.InvalidFilterException;
import com.mealrelay.security.MealRelayUserDetails;
import com.mealrelay.service.AnalyticsService;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.data.domain.Page;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * The administrator's dashboard and the confirmed-deliveries report. URL access is limited to ADMIN by
 * SecurityConfig and again by {@link AnalyticsService}. Filters come from the query string and are validated; a bad
 * value shows a message and the unfiltered figures instead of an error page.
 */
@Controller
public class AdminDashboardController {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final int REPORT_PAGE_SIZE = 20;

    private final AnalyticsService analytics;
    private final ZoneId timeZone;

    public AdminDashboardController(AnalyticsService analytics, AppProperties properties) {
        this.analytics = analytics;
        this.timeZone = properties.timeZone();
    }

    @ModelAttribute("timeZone")
    String timeZone() {
        return timeZone.getId();
    }

    @ModelAttribute("statuses")
    DonationStatus[] statuses() {
        return DonationStatus.values();
    }

    @ModelAttribute("units")
    QuantityUnit[] units() {
        return QuantityUnit.values();
    }

    @GetMapping("/admin/home")
    public String dashboard(@AuthenticationPrincipal MealRelayUserDetails admin, @RequestParam Map<String, String> params,
                            Model model) {
        Filter filter = parseOrNone(params, model);
        AdminDashboard dashboard;
        try {
            dashboard = analytics.adminDashboard(admin.getId(), filter);
        } catch (InvalidFilterException e) {
            model.addAttribute("error", e.getMessage());
            filter = Filter.none();
            dashboard = analytics.adminDashboard(admin.getId(), filter);
        }
        model.addAttribute("filter", filter);
        model.addAttribute("dashboard", dashboard);
        model.addAttribute("chartJson", chartJson(dashboard));
        return "admin/home";
    }

    @GetMapping("/admin/deliveries")
    public String deliveries(@AuthenticationPrincipal MealRelayUserDetails admin, @RequestParam Map<String, String> params,
                             Model model) {
        Filter filter = parseOrNone(params, model);
        int page = ReportFilters.page(params);
        Page<DeliveryRow> rows;
        try {
            rows = analytics.deliveryReport(admin.getId(), filter, page, REPORT_PAGE_SIZE);
        } catch (InvalidFilterException e) {
            model.addAttribute("error", e.getMessage());
            filter = Filter.none();
            rows = analytics.deliveryReport(admin.getId(), filter, 0, REPORT_PAGE_SIZE);
        }
        model.addAttribute("filter", filter);
        model.addAttribute("rows", rows);
        model.addAttribute("pagerBase", ReportFilters.pagerBase("/admin/deliveries", params));
        return "admin/deliveries";
    }

    private static Filter parseOrNone(Map<String, String> params, Model model) {
        try {
            return ReportFilters.parse(params);
        } catch (InvalidFilterException e) {
            model.addAttribute("error", e.getMessage());
            return Filter.none();
        }
    }

    /**
     * The data for the two charts, as JSON placed in the page as a data block (not executable code). The characters
     * that could close the block early are written as unicode escapes.
     */
    private String chartJson(AdminDashboard d) {
        Map<String, Object> data = new LinkedHashMap<>();
        List<StatusRow> rows = d.byStatus();
        data.put("status", Map.of("labels", rows.stream().map(r -> r.status().getLabel()).toList(),
                "values", rows.stream().map(StatusRow::donations).toList()));
        List<DayPoint> days = d.deliveredPerDay();
        data.put("daily", Map.of("unit", d.filter().chartUnit().getLabel(),
                "labels", days.stream().map(p -> p.day().toString()).toList(),
                "received", days.stream().map(p -> p.received().stripTrailingZeros().toPlainString()).toList(),
                "deliveries", days.stream().map(DayPoint::deliveries).toList()));
        try {
            return JSON.writeValueAsString(data).replace("<", "\\u003c").replace(">", "\\u003e").replace("&", "\\u0026");
        } catch (JsonProcessingException e) {
            return "{}";
        }
    }
}
