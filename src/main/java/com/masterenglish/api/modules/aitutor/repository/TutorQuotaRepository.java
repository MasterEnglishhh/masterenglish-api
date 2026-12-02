package com.masterenglish.api.modules.aitutor.repository;

import com.masterenglish.api.modules.aitutor.entity.TutorQuota;
import org.springframework.data.jpa.repository.*;
import org.springframework.stereotype.Repository;

@Repository
public interface TutorQuotaRepository extends JpaRepository<TutorQuota, Integer> {
    @Query(value = "SELECT * FROM ai_quota_policies WHERE id=1 FOR UPDATE", nativeQuery = true)
    TutorQuota lockPolicy();
}
