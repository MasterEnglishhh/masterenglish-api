package com.masterenglish.api.modules.admin.repository;

import com.masterenglish.api.modules.admin.entity.FeatureFlag;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface FeatureFlagRepository extends JpaRepository<FeatureFlag, String> {

    @org.springframework.data.jpa.repository.Query(
            value = "SELECT enabled FROM feature_flags WHERE key='ai_tutor_chat' FOR SHARE",
            nativeQuery = true)
    boolean lockTutorFlag();

    List<FeatureFlag> findAllByOrderByCategoryAscKeyAsc();
}
