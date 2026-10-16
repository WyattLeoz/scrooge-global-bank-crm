package com.scrooge.crm.clientrequest.domain;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;

public interface RequestCaseRepository extends JpaRepository<RequestCase, UUID>, JpaSpecificationExecutor<RequestCase> {

    Optional<RequestCase> findByCaseNumber(String caseNumber);

    @Query(value = "select nextval('client_request.case_number_seq')", nativeQuery = true)
    long nextCaseSequence();
}