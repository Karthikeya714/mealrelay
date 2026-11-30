package com.mealrelay.controller;

import com.mealrelay.dto.Analytics.Activity;
import com.mealrelay.dto.Analytics.DeliveryRow;
import com.mealrelay.dto.Analytics.Filter;
import com.mealrelay.entity.DonationStatus;
import com.mealrelay.exception.InvalidFilterException;
import com.mealrelay.security.MealRelayUserDetails;
import com.mealrelay.service.AnalyticsService;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.data.domain.Page;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

/** A donor's, recipient's or volunteer's own history. The service decides whose figures these are. */
@Controller
public class ActivityController {

    private static final int PAGE_SIZE = 10;

    private final AnalyticsService analytics;

    public ActivityController(AnalyticsService analytics) {
        this.analytics = analytics;
    }

    @GetMapping("/activity")
    public String mine(@AuthenticationPrincipal MealRelayUserDetails user, @RequestParam Map<String, String> params, Model model) {
        Filter filter;
        try {
            filter = ReportFilters.parse(params);
        } catch (InvalidFilterException e) {
            model.addAttribute("error", e.getMessage());
            filter = Filter.none();
        }
        Activity activity;
        Page<DeliveryRow> deliveries;
        try {
            activity = analytics.myActivity(user.getId(), filter);
            deliveries = analytics.myDeliveries(user.getId(), filter, ReportFilters.page(params), PAGE_SIZE);
        } catch (InvalidFilterException e) {
            model.addAttribute("error", e.getMessage());
            filter = Filter.none();
            activity = analytics.myActivity(user.getId(), filter);
            deliveries = analytics.myDeliveries(user.getId(), filter, 0, PAGE_SIZE);
        }
        model.addAttribute("filter", filter);
        model.addAttribute("activity", activity);
        model.addAttribute("deliveries", deliveries);
        model.addAttribute("statuses", DonationStatus.values());
        Map<String, String> keep = new LinkedHashMap<>(params);
        keep.remove("page");
        model.addAttribute("pagerBase", ReportFilters.pagerBase("/activity", keep));
        return "activity";
    }
}
