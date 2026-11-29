package com.mealrelay.repository;

import com.mealrelay.entity.Notification;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface NotificationRepository extends JpaRepository<Notification, Long> {

    List<Notification> findByRecipientIdAndReadAtIsNull(Long recipientId);
}
