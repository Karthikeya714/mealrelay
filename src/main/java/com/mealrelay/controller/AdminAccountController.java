package com.mealrelay.controller;

import com.mealrelay.entity.Role;
import com.mealrelay.exception.InvalidAccountActionException;
import com.mealrelay.security.MealRelayUserDetails;
import com.mealrelay.service.AccountAdminService;
import com.mealrelay.service.AccountAdminService.State;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/** Admin pages for suspending and reactivating accounts. The rules (who may be suspended) live in the service. */
@Controller
public class AdminAccountController {

    private static final int PAGE_SIZE = 20;

    private final AccountAdminService accounts;

    public AdminAccountController(AccountAdminService accounts) {
        this.accounts = accounts;
    }

    @GetMapping("/admin/users")
    public String list(@RequestParam Map<String, String> params, Model model) {
        Role role = parse(Role.class, params.get("role"));
        State state = parse(State.class, params.get("state"));
        State shown = state == null ? State.ALL : state;
        String search = params.getOrDefault("q", "").trim();
        if (search.length() > 100) {
            search = search.substring(0, 100);
        }
        model.addAttribute("users", accounts.list(role, shown, search.toLowerCase(Locale.ROOT),
                ReportFilters.page(params), PAGE_SIZE));
        model.addAttribute("role", role);
        model.addAttribute("state", shown);
        model.addAttribute("q", search);
        model.addAttribute("roles", Role.values());
        model.addAttribute("states", State.values());
        Map<String, String> keep = new LinkedHashMap<>();
        keep.put("role", role == null ? "" : role.name());
        keep.put("state", state == null ? "" : state.name());
        keep.put("q", search);
        model.addAttribute("pagerBase", ReportFilters.pagerBase("/admin/users", keep));
        return "admin/users";
    }

    @PostMapping("/admin/users/{id}/suspend")
    public String suspend(@PathVariable Long id, @RequestParam(required = false) String reason,
                          @AuthenticationPrincipal MealRelayUserDetails admin, RedirectAttributes redirect) {
        return act(redirect, () -> accounts.suspend(admin.getId(), id, reason), "Account suspended.");
    }

    @PostMapping("/admin/users/{id}/reactivate")
    public String reactivate(@PathVariable Long id, @AuthenticationPrincipal MealRelayUserDetails admin,
                             RedirectAttributes redirect) {
        return act(redirect, () -> accounts.reactivate(admin.getId(), id), "Account reactivated.");
    }

    private String act(RedirectAttributes redirect, Runnable action, String success) {
        try {
            action.run();
            redirect.addFlashAttribute("success", success);
        } catch (InvalidAccountActionException e) {
            redirect.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/admin/users";
    }

    private static <E extends Enum<E>> E parse(Class<E> type, String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Enum.valueOf(type, value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
