package com.scrooge.crm.usermanagement.domain;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface IdentityCommandOutboxRepository extends JpaRepository<IdentityCommandOutbox, UUID> {}
