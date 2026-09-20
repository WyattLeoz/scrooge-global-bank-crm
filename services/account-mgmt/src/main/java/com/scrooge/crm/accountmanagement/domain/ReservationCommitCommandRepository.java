package com.scrooge.crm.accountmanagement.domain;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ReservationCommitCommandRepository extends JpaRepository<ReservationCommitCommand, UUID> {
	List<ReservationCommitCommand> findTop50ByCompletedAtIsNullOrderByCreatedAtAsc();
}
