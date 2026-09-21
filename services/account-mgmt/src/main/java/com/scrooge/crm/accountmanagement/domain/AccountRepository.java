package com.scrooge.crm.accountmanagement.domain;
import java.util.*;
import org.springframework.data.domain.*;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;
public interface AccountRepository extends JpaRepository<Account, UUID> {
	Page<Account> findByClientIdAndDeletedAtIsNull(UUID clientId, Pageable pageable);
	long countByClientIdAndDeletedAtIsNull(UUID clientId);
	@Query("select a from Account a where a.accountId=:id")
	Optional<Account> findIncludingDeleted(@Param("id") UUID id);
}
