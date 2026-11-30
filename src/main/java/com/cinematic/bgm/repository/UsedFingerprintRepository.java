package com.cinematic.bgm.repository;

import com.cinematic.bgm.entity.UsedFingerprintEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;

public interface UsedFingerprintRepository extends JpaRepository<UsedFingerprintEntity, Long> {
    boolean existsByFingerprintHash(String fingerprintHash);

    @Query("SELECT u.fingerprint FROM UsedFingerprintEntity u")
    List<String> findAllFingerprints();

    @Query("SELECT u.fingerprintHash FROM UsedFingerprintEntity u")
    List<String> findAllFingerprintHashes();
}
