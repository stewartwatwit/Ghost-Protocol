package com.ghostprotocol.backend.guardian;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface LinkedDestinyAccountRepository extends JpaRepository<LinkedDestinyAccount, Long> {

    Optional<LinkedDestinyAccount> findByDestinyMembershipIdAndMembershipType(
            String destinyMembershipId, Integer membershipType);

    List<LinkedDestinyAccount> findByUserId(Long userId);
}
