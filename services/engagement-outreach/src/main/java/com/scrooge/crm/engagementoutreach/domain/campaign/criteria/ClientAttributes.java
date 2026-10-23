package com.scrooge.crm.engagementoutreach.domain.campaign.criteria;

import com.scrooge.crm.engagementoutreach.domain.campaign.Product;
import com.scrooge.crm.engagementoutreach.domain.client.ClientProfileSnapshot;
import com.scrooge.crm.engagementoutreach.domain.client.DepositBand;
import com.scrooge.crm.engagementoutreach.domain.engagement.EngagementResult;
import com.scrooge.crm.engagementoutreach.domain.engagement.EngagementState;
import com.scrooge.crm.engagementoutreach.domain.time.BusinessCalendar;
import java.time.Instant;
import java.time.LocalDate;
import java.time.Period;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * One client's values for every {@link CriteriaField}, computed once per evaluation.
 *
 * @param monthsSinceLastContact whole months since the last activity (reach, inbound contact,
 *     or the relationship start for a client never contacted)
 * @param convertedProducts products of the campaigns the client CONVERTED in
 */
public record ClientAttributes(
        int ageYears,
        int tenureMonths,
        EngagementState engagementState,
        Set<String> accountTypes,
        int activeAccountCount,
        DepositBand depositBand,
        int monthsSinceLastContact,
        Set<Product> convertedProducts) {

    public ClientAttributes {
        Objects.requireNonNull(engagementState, "engagementState");
        Objects.requireNonNull(depositBand, "depositBand");
        accountTypes = Set.copyOf(accountTypes);
        convertedProducts = Set.copyOf(convertedProducts);
    }

    /** Ages, tenure and months are counted on SGT dates, with the same month rule as engagement. */
    public static ClientAttributes of(ClientProfileSnapshot snapshot, EngagementResult engagement,
            Set<Product> convertedProducts, BusinessCalendar calendar, Instant now) {
        LocalDate today = calendar.dateOf(now);
        return new ClientAttributes(
                Period.between(snapshot.getDateOfBirth(), today).getYears(),
                (int) calendar.wholeMonthsBetween(snapshot.getRelationshipStart(), today),
                engagement.state(),
                Set.copyOf(snapshot.getAccountTypes()),
                snapshot.getActiveAccountCount(),
                DepositBand.fromAmount(snapshot.getTotalInitialDeposit()),
                (int) calendar.wholeMonthsBetween(engagement.lastActivityAt(), now),
                convertedProducts);
    }

    /** The same client with a different set of converted products. */
    public ClientAttributes withConvertedProducts(Set<Product> products) {
        return new ClientAttributes(ageYears, tenureMonths, engagementState, accountTypes, activeAccountCount,
                depositBand, monthsSinceLastContact, products);
    }

    /** NUMBER fields, and ORDINAL fields as their position in the vocabulary. */
    int number(CriteriaField field) {
        return switch (field) {
            case AGE_YEARS -> ageYears;
            case TENURE_MONTHS -> tenureMonths;
            case ACTIVE_ACCOUNT_COUNT -> activeAccountCount;
            case MONTHS_SINCE_LAST_CONTACT -> monthsSinceLastContact;
            case DEPOSIT_BAND -> depositBand.ordinal();
            default -> throw new IllegalArgumentException(field + " is not a number");
        };
    }

    /** ONE_OF fields. */
    String value(CriteriaField field) {
        if (field != CriteriaField.ENGAGEMENT_STATE) {
            throw new IllegalArgumentException(field + " is not a single named value");
        }
        return engagementState.name();
    }

    /** SET fields. */
    Set<String> values(CriteriaField field) {
        return switch (field) {
            case ACCOUNT_TYPES -> accountTypes;
            case CONVERTED_PRODUCTS -> convertedProducts.stream().map(Enum::name).collect(Collectors.toUnmodifiableSet());
            default -> throw new IllegalArgumentException(field + " is not a set");
        };
    }
}
