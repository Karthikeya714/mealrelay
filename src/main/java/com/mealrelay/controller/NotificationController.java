package com.mealrelay.controller;

import com.mealrelay.config.AppProperties;
import com.mealrelay.dto.NotificationView;
import com.mealrelay.security.MealRelayUserDetails;
import com.mealrelay.service.NotificationService;
import java.time.ZoneId;
import java.util.Map;
import org.springframework.data.domain.Page;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * The notification center, for every signed-in role. A person can only ever see and change their own
 * notifications: the user comes from the session, never from the request.
 */
@Controller
@RequestMapping("/notifications")
public class NotificationController {

    private final NotificationService notificationService;
    private final ZoneId timeZone;

    public NotificationController(NotificationService notificationService, AppProperties properties) {
        this.notificationService = notificationService;
        this.timeZone = properties.timeZone();
    }

    @ModelAttribute("timeZone")
    String timeZone() {
        return timeZone.getId();
    }

    @GetMapping
    public String list(@AuthenticationPrincipal MealRelayUserDetails user,
                       @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size,
                       Model model) {
        Page<NotificationView> notifications = notificationService.list(user.getId(), page, size);
        model.addAttribute("page", notifications);
        model.addAttribute("unread", notificationService.unreadCount(user.getId()));
        return "notifications";
    }

    /**
     * The signed-in user's unread count, for the bell in the navigation bar to refresh itself. It reveals only the
     * user's own number. A visitor who is not signed in is redirected to the sign-in page like everywhere else.
     */
    @GetMapping(value = "/unread-count", produces = "application/json")
    @ResponseBody
    public Map<String, Long> unreadCount(@AuthenticationPrincipal MealRelayUserDetails user) {
        return Map.of("count", notificationService.unreadCount(user.getId()));
    }

    @PostMapping("/{id}/read")
    public String markRead(@AuthenticationPrincipal MealRelayUserDetails user, @PathVariable Long id,
                           @RequestParam(defaultValue = "0") int page, RedirectAttributes redirect) {
        notificationService.markRead(user.getId(), id);
        return "redirect:/notifications?page=" + Math.max(page, 0);
    }

    @PostMapping("/read-all")
    public String markAllRead(@AuthenticationPrincipal MealRelayUserDetails user, RedirectAttributes redirect) {
        int marked = notificationService.markAllRead(user.getId());
        redirect.addFlashAttribute("success", marked == 0 ? "You have no unread notifications."
                : marked + " notification(s) marked as read.");
        return "redirect:/notifications";
    }
}
