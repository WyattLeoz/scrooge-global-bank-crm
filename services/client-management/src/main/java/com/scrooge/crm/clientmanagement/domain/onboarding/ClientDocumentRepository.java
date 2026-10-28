package com.scrooge.crm.clientmanagement.domain.onboarding;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ClientDocumentRepository extends JpaRepository<ClientDocument, UUID> {

    List<ClientDocument> findByClientIdOrderByUploadedAtDesc(UUID clientId);

    Optional<ClientDocument> findByStoredS3Key(String storedS3Key);
}
