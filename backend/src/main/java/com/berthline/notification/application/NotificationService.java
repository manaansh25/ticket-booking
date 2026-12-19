package com.berthline.notification.application;

import com.berthline.notification.infrastructure.NotificationStore;
import com.berthline.notification.infrastructure.NotificationStore.Notification;
import com.berthline.shared.error.ApiException;
import com.berthline.shared.error.CommonError;
import com.berthline.shared.web.PageResponse;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class NotificationService {

    private final NotificationStore store;

    NotificationService(NotificationStore store) {
        this.store = store;
    }

    @Transactional(readOnly = true)
    public PageResponse<Notification> mine(long userId, int page, int size) {
        return PageResponse.of(store.page(userId, page, size), page, size, store.count(userId));
    }

    @Transactional(readOnly = true)
    public Map<String, Long> unread(long userId) {
        return Map.of("unread", store.unread(userId));
    }

    /** Someone else's notification is reported as not found. */
    @Transactional
    public void markRead(long userId, long id) {
        if (!store.markRead(userId, id)) {
            throw new ApiException(CommonError.NOT_FOUND, "No such notification.");
        }
    }

    @Transactional
    public Map<String, Integer> markAllRead(long userId) {
        return Map.of("marked", store.markAllRead(userId));
    }
}
