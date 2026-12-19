package com.berthline.notification.api;

import com.berthline.notification.application.NotificationService;
import com.berthline.notification.infrastructure.NotificationStore.Notification;
import com.berthline.shared.web.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Notifications", description = "My in-app notifications (emails are simulated)")
@RestController
@RequestMapping("/api/v1/notifications")
public class NotificationController {

    private final NotificationService notifications;

    NotificationController(NotificationService notifications) {
        this.notifications = notifications;
    }

    @Operation(summary = "My notifications, newest first")
    @GetMapping
    public PageResponse<Notification> mine(@AuthenticationPrincipal Jwt jwt,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(50) int size) {
        return notifications.mine(userId(jwt), page, size);
    }

    @Operation(summary = "How many of my notifications are unread")
    @GetMapping("/unread-count")
    public Map<String, Long> unread(@AuthenticationPrincipal Jwt jwt) {
        return notifications.unread(userId(jwt));
    }

    @Operation(summary = "Mark one notification as read")
    @PostMapping("/{id}/read")
    public ResponseEntity<Void> read(@AuthenticationPrincipal Jwt jwt, @PathVariable long id) {
        notifications.markRead(userId(jwt), id);
        return ResponseEntity.noContent().build();
    }

    @Operation(summary = "Mark all my notifications as read")
    @PostMapping("/read-all")
    public Map<String, Integer> readAll(@AuthenticationPrincipal Jwt jwt) {
        return notifications.markAllRead(userId(jwt));
    }

    private static long userId(Jwt jwt) {
        return Long.parseLong(jwt.getSubject());
    }
}
