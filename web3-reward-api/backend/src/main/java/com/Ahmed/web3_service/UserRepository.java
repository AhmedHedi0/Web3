package com.Ahmed.web3_service;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface UserRepository extends JpaRepository<User, Long> {
    // Ignores case because users registered before checksum normalization are stored as typed;
    // findFirst because such a wallet can exist once per letter case.
    Optional<User> findFirstByWalletAddressIgnoreCaseOrderByIdAsc(String walletAddress);
}