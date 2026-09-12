package com.scrooge.crm.usermanagement.domain;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface EmailChangeRequestRepository extends JpaRepository<EmailChangeRequest, UUID> {}
