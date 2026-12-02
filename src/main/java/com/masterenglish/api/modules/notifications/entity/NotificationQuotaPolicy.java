package com.masterenglish.api.modules.notifications.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;

@Entity
@Getter
@Table(name = "notification_quota_policy")
public class NotificationQuotaPolicy {
    @Id private Short id;

    @Column(name = "user_daily_email_limit", nullable = false)
    private int userDailyEmailLimit;

    @Column(name = "user_daily_in_app_limit", nullable = false)
    private int userDailyInAppLimit;

    @Column(name = "global_daily_email_limit", nullable = false)
    private int globalDailyEmailLimit;

    public void change(int email, int inApp, int global) {
        userDailyEmailLimit = email;
        userDailyInAppLimit = inApp;
        globalDailyEmailLimit = global;
    }
}
