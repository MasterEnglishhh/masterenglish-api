package com.masterenglish.api.modules.notifications.repository;

import com.masterenglish.api.modules.notifications.entity.NotificationQuotaPolicy;
import jakarta.persistence.LockModeType;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

@Repository
public interface NotificationQuotaRepository extends JpaRepository<NotificationQuotaPolicy, Short> {
    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("select policy from NotificationQuotaPolicy policy where policy.id=1")
    NotificationQuotaPolicy lockPolicyForReservation();

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select policy from NotificationQuotaPolicy policy where policy.id=1")
    NotificationQuotaPolicy lockPolicyForUpdate();

    @Modifying
    @Query(
            value =
                    """
        INSERT INTO notification_user_quota_usage(quota_day,user_id,in_app_count)
        VALUES (:day,:learner,1)
        ON CONFLICT (quota_day,user_id) DO UPDATE
          SET in_app_count=notification_user_quota_usage.in_app_count+1
          WHERE notification_user_quota_usage.in_app_count < :limit
        """,
            nativeQuery = true)
    int reserveInApp(LocalDate day, UUID learner, int limit);

    @Query(
            value =
                    """
        SELECT email_count FROM notification_user_quota_usage
        WHERE quota_day=:day AND user_id=:learner
        """,
            nativeQuery = true)
    Optional<Integer> userEmailUsage(LocalDate day, UUID learner);

    @Modifying
    @Query(
            value =
                    """
        INSERT INTO notification_global_email_usage(quota_day,email_count)
        VALUES (:day,1)
        ON CONFLICT (quota_day) DO UPDATE
          SET email_count=notification_global_email_usage.email_count+1
          WHERE notification_global_email_usage.email_count < :limit
        """,
            nativeQuery = true)
    int reserveGlobalEmail(LocalDate day, int limit);

    @Modifying
    @Query(
            value =
                    """
        INSERT INTO notification_user_quota_usage(quota_day,user_id,email_count)
        VALUES (:day,:learner,1)
        ON CONFLICT (quota_day,user_id) DO UPDATE
          SET email_count=notification_user_quota_usage.email_count+1
        """,
            nativeQuery = true)
    int incrementUserEmail(LocalDate day, UUID learner);

    @Query(
            value =
                    """
        SELECT (SELECT COALESCE(sum(in_app_count),0) FROM notification_user_quota_usage WHERE quota_day=:day) AS inAppCreated,
               (SELECT COALESCE(max(email_count),0) FROM notification_global_email_usage WHERE quota_day=:day) AS emailDispatches
        """,
            nativeQuery = true)
    UsageRow usage(LocalDate day);

    interface UsageRow {
        long getInAppCreated();

        long getEmailDispatches();
    }
}
