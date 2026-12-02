package com.masterenglish.api.modules.notifications.repository;

import com.masterenglish.api.modules.notifications.entity.ReminderRule;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface ReminderRuleRepository extends JpaRepository<ReminderRule, UUID> {

    Optional<ReminderRule> findByCode(String code);

    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_READ)
    @org.springframework.data.jpa.repository.Query(
            "select rule from ReminderRule rule where rule.id=:id")
    Optional<ReminderRule> findForDispatch(UUID id);
}
