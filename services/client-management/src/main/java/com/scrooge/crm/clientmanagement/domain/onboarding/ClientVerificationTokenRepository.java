package com.scrooge.crm.clientmanagement.domain.onboarding;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ClientVerificationTokenRepository extends JpaRepository<ClientVerificationToken, UUID> {

    Optional<ClientVerificationToken> findByTokenHash(String tokenHash);

    Optional<ClientVerificationToken> findTopByClientIdOrderByCreatedAtDesc(UUID clientId);

    List<ClientVerificationToken> findByClientIdAndUsedAtIsNull(UUID clientId);
}
