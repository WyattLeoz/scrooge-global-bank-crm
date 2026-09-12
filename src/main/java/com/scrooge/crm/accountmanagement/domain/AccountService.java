package com.scrooge.crm.accountmanagement.domain;
import java.math.BigDecimal;import java.time.*;import java.util.UUID;import org.springframework.data.domain.*;import org.springframework.stereotype.Service;import org.springframework.transaction.annotation.Transactional;
import static com.scrooge.crm.accountmanagement.domain.ClientAuthorizationPort.ClientAction.*;
@Service
public class AccountService {
  private final AccountRepository accounts; private final AuditOutboxRepository audits; private final ClientAuthorizationPort clients; private final TransactionReferencePort transactions; private final Clock clock;
  public AccountService(AccountRepository a,AuditOutboxRepository o,ClientAuthorizationPort c,TransactionReferencePort t,Clock clock){accounts=a;audits=o;clients=c;transactions=t;this.clock=clock;}
  @Transactional public Account create(CreateCommand c,ClientAuthorizationPort.Actor actor,String correlationId,String operationId){
    clients.authorize(c.clientId(),actor,CREATE_ACCOUNT,correlationId);
    var prior=audits.findByOperationIdAndActionAndActorSubject(operationId,"ACCOUNT_CREATED",actor.subject());
    if(prior.isPresent()){if(!prior.get().clientId().equals(c.clientId()))throw new AccountException("idempotency-conflict","Idempotency key was used for another request");return active(prior.get().accountId());}
    var id=UUID.randomUUID(); var now=clock.instant(); var account=new Account(id,c.clientId(),c.accountType(),c.accountStatus(),c.openingDate(),c.initialDeposit(),c.currency(),c.branchId(),now); accounts.save(account); audits.save(event(operationId,correlationId,actor,c.clientId(),id,"ACCOUNT_CREATED",now)); return account;
  }
  @Transactional(readOnly=true) public Page<Account> list(UUID clientId,Pageable page,ClientAuthorizationPort.Actor actor,String correlationId){clients.authorize(clientId,actor,READ_ACCOUNTS,correlationId);return accounts.findByClientIdAndDeletedAtIsNull(clientId,page);}
  @Transactional(readOnly=true) public Account get(UUID id,ClientAuthorizationPort.Actor actor,String correlationId){var a=active(id);clients.authorize(a.clientId(),actor,READ_ACCOUNTS,correlationId);return a;}
  @Transactional public void delete(UUID id,ClientAuthorizationPort.Actor actor,String correlationId,String operationId){var a=accounts.findIncludingDeleted(id).orElseThrow(this::notFound);clients.authorize(a.clientId(),actor,DELETE_ACCOUNT,correlationId);if(a.deletedAt()!=null)return;if(transactions.hasReferences(id,actor.accessToken(),correlationId))throw new AccountException("dependent-transactions","Account cannot be deleted while transaction references exist");var now=clock.instant();a.delete(now);audits.save(event(operationId,correlationId,actor,a.clientId(),id,"ACCOUNT_DELETED",now));}
  private Account active(UUID id){return accounts.findById(id).filter(a->a.deletedAt()==null).orElseThrow(this::notFound);} private AccountException notFound(){return new AccountException("account-not-found","Account is unavailable");}
  private AuditOutbox event(String op,String corr,ClientAuthorizationPort.Actor actor,UUID client,UUID account,String action,Instant at){return new AuditOutbox(UUID.randomUUID(),op,corr,actor.subject(),client,account,action,"SUCCESS",at);}
  public record CreateCommand(UUID clientId,String accountType,String accountStatus,LocalDate openingDate,BigDecimal initialDeposit,String currency,String branchId){}
}
