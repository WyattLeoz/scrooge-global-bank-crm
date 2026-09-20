package com.scrooge.crm.accountmanagement.domain;
import java.util.UUID;
public interface TransactionReferencePort {
	boolean hasReferences(UUID accountId, String accessToken, String correlationId);
}
