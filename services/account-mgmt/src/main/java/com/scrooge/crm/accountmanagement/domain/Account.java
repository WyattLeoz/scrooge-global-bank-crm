package com.scrooge.crm.accountmanagement.domain;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.UUID;

@Entity
@Table(name = "bank_account")
public class Account {
	@Id
	private UUID accountId;
	private UUID clientId;
	private String accountType;
	private String accountStatus;
	private LocalDate openingDate;
	@Column(precision = 19, scale = 4)
	private BigDecimal initialDeposit;
	@Column(length = 3)
	private String currency;
	private String branchId;
	private Instant createdAt;
	private Instant deletedAt;
	@Version
	private long recordVersion;

	protected Account() {
	}

	public Account(UUID accountId, UUID clientId, String accountType, String accountStatus, LocalDate openingDate,
			BigDecimal initialDeposit, String currency, String branchId, Instant createdAt) {
		this.accountId = accountId;
		this.clientId = clientId;
		this.accountType = accountType;
		this.accountStatus = accountStatus;
		this.openingDate = openingDate;
		this.initialDeposit = initialDeposit;
		this.currency = currency;
		this.branchId = branchId;
		this.createdAt = createdAt;
	}

	public void delete(Instant at) {
		if (deletedAt == null)
			deletedAt = at;
	}

	public UUID accountId() {
		return accountId;
	}

	public UUID clientId() {
		return clientId;
	}

	public String accountType() {
		return accountType;
	}

	public String accountStatus() {
		return accountStatus;
	}

	public LocalDate openingDate() {
		return openingDate;
	}

	public BigDecimal initialDeposit() {
		return initialDeposit;
	}

	public String currency() {
		return currency;
	}

	public String branchId() {
		return branchId;
	}

	public Instant createdAt() {
		return createdAt;
	}

	public Instant deletedAt() {
		return deletedAt;
	}

	public long recordVersion() {
		return recordVersion;
	}
}
