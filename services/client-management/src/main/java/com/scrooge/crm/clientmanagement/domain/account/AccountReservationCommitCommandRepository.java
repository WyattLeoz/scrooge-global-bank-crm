package com.scrooge.crm.clientmanagement.domain.account;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AccountReservationCommitCommandRepository
    extends JpaRepository<AccountReservationCommitCommand, UUID> {

    List<AccountReservationCommitCommand> findByCompletedAtIsNullOrderByCreatedAtAsc();

    boolean existsByReservationId(UUID reservationId);
}
