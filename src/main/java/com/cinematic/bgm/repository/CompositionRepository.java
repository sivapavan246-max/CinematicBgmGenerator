package com.cinematic.bgm.repository;

import com.cinematic.bgm.entity.CompositionEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface CompositionRepository extends JpaRepository<CompositionEntity, Long> {
    List<CompositionEntity> findByUserIdOrderByCreatedAtDesc(Long userId);
    Optional<CompositionEntity> findByIdAndUserId(Long id, Long userId);
    List<CompositionEntity> findByUserIdAndBatchIdOrderByIdAsc(Long userId, String batchId);
    List<CompositionEntity> findByUserIdAndFavouriteTrueOrderByCreatedAtDesc(Long userId);
    List<CompositionEntity> findByUserIdAndSelectedTrueOrderByCreatedAtDesc(Long userId);
}
