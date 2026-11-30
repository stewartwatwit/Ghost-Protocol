package com.ghostprotocol.backend.auth;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface UserRepository extends JpaRepository<User, Long> {

    Optional<User> findByBungieMembershipId(String bungieMembershipId);
}
