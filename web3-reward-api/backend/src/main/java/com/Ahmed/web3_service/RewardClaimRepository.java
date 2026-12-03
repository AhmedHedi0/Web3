package com.Ahmed.web3_service;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;

import java.util.List;
import java.util.Optional;

public interface RewardClaimRepository extends JpaRepository<RewardClaim, Long> {
    Optional<RewardClaim> findByUserId(Long userId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<RewardClaim> findFirstByStatusInOrderByIdAsc(List<RewardClaim.Status> statuses);
}