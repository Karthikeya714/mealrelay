package com.mealrelay.controller;

import com.mealrelay.security.MealRelayUserDetails;
import com.mealrelay.service.NotificationService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

/** Puts the signed-in user's unread count in every page's model, for the badge in the navigation bar. */
@ControllerAdvice
public class NotificationCountAdvice {

    private static final Logger log = LoggerFactory.getLogger(NotificationCountAdvice.class);

    private final NotificationService notificationService;

    public NotificationCountAdvice(NotificationService notificationService) {
        this.notificationService = notificationService;
    }

    /** @return the number of unread notifications, or null for a visitor who is not signed in */
    @ModelAttribute("unreadNotifications")
    Long unreadNotifications(@AuthenticationPrincipal MealRelayUserDetails user) {
        if (user == null) {
            return null;
        }
        try {
            return notificationService.unreadCount(user.getId());
        } catch (RuntimeException e) {
            // a badge must never break the page it sits on
            log.warn("Could not count unread notifications: {}", e.toString());
            return null;
        }
    }
}
