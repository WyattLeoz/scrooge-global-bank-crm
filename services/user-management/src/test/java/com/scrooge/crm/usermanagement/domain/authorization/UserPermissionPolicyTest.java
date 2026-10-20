package com.scrooge.crm.usermanagement.domain.authorization;

import com.scrooge.crm.usermanagement.domain.user.AccountStatus;
import com.scrooge.crm.usermanagement.domain.user.CredentialTransitionType;
import com.scrooge.crm.usermanagement.domain.user.CrmEmailReservation;
import com.scrooge.crm.usermanagement.domain.user.CrmEmailReservationRepository;
import com.scrooge.crm.usermanagement.domain.user.CrmUser;
import com.scrooge.crm.usermanagement.domain.user.CrmUserRepository;
import com.scrooge.crm.usermanagement.domain.user.EmailUnavailableException;
import com.scrooge.crm.usermanagement.domain.user.NewUser;
import com.scrooge.crm.usermanagement.domain.user.Role;
import com.scrooge.crm.usermanagement.domain.user.UserDeletedException;
import com.scrooge.crm.usermanagement.domain.user.UserDirectoryService;
import com.scrooge.crm.usermanagement.domain.user.UserInvitationService;
import com.scrooge.crm.usermanagement.domain.user.UserLifecycleService;
import com.scrooge.crm.usermanagement.domain.user.UserName;
import com.scrooge.crm.usermanagement.domain.user.UserNotFoundException;
import com.scrooge.crm.usermanagement.domain.user.UserNotPendingException;
import com.scrooge.crm.usermanagement.domain.user.UserProfileService;
import com.scrooge.crm.usermanagement.domain.user.UserStatusConflictException;

import com.scrooge.crm.usermanagement.domain.*;
import com.scrooge.crm.usermanagement.domain.session.CrmSession;
import com.scrooge.crm.usermanagement.domain.session.CrmSessionRepository;
import com.scrooge.crm.usermanagement.domain.session.LogoutService;
import com.scrooge.crm.usermanagement.domain.session.SessionActivity;
import com.scrooge.crm.usermanagement.domain.session.SessionIdentity;
import com.scrooge.crm.usermanagement.domain.session.SessionLifecycleService;
import com.scrooge.crm.usermanagement.domain.session.SessionPolicy;
import com.scrooge.crm.usermanagement.domain.session.SessionStatus;
import com.scrooge.crm.usermanagement.domain.session.SessionTerminationReason;
import com.scrooge.crm.usermanagement.domain.session.SessionValidity;

import static com.scrooge.crm.usermanagement.domain.authorization.UserOperation.COMPLETE_PROMOTION;
import static com.scrooge.crm.usermanagement.domain.authorization.UserOperation.COMPLETE_PROMOTION_REPLAY;
import static com.scrooge.crm.usermanagement.domain.authorization.UserOperation.CANCEL_PROMOTION;
import static com.scrooge.crm.usermanagement.domain.authorization.UserOperation.DELETE_USER;
import static com.scrooge.crm.usermanagement.domain.authorization.UserOperation.DISABLE_USER;
import static com.scrooge.crm.usermanagement.domain.authorization.UserOperation.ENABLE_USER;
import static com.scrooge.crm.usermanagement.domain.authorization.UserOperation.INITIATE_PASSWORD_RESET;
import static com.scrooge.crm.usermanagement.domain.authorization.UserOperation.REQUEST_EMAIL_CHANGE;
import static com.scrooge.crm.usermanagement.domain.authorization.UserOperation.RESEND_INVITATION;
import static com.scrooge.crm.usermanagement.domain.authorization.UserOperation.START_MFA_RECOVERY;
import static com.scrooge.crm.usermanagement.domain.authorization.UserOperation.START_PROMOTION;
import static com.scrooge.crm.usermanagement.domain.authorization.UserOperation.TRANSFER_PROMOTION_CLIENTS;
import static com.scrooge.crm.usermanagement.domain.authorization.UserOperation.UPDATE_USER_NAME;
import static com.scrooge.crm.usermanagement.domain.authorization.UserOperation.VIEW_USER;
import static java.util.Map.entry;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * The whole permission matrix, allow and deny, for every operation and every actor/target pairing.
 *
 * <p>The expectations below are written out independently from the confirmed spec paragraphs
 * rather than derived from the policy's own helpers, so a wrong rule cannot agree with itself.
 * Every combination not listed as allowed is asserted to be denied, which is what gives each
 * allow rule its matching deny cases.
 */
class UserPermissionPolicyTest {

    private static final UserPermissionPolicy POLICY = new UserPermissionPolicy();
    private static final UUID ACTOR = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID OTHER = UUID.fromString("22222222-2222-2222-2222-222222222222");

    /** Root on an Admin or an Agent, and an Admin on an Agent. */
    private static final Set<String> ADMINISTERED = Set.of("ROOT_ADMIN>ADMIN", "ROOT_ADMIN>AGENT", "ADMIN>AGENT");

    /** {@code ACTOR>TARGET} acts on another user; {@code ROLE=self} acts on one's own account. */
    private static final Map<UserOperation, Set<String>> ALLOWED = Map.ofEntries(
            entry(VIEW_USER, Set.of("ROOT_ADMIN=self", "ADMIN=self", "AGENT=self",
                    "ROOT_ADMIN>ADMIN", "ROOT_ADMIN>AGENT", "ADMIN>ROOT_ADMIN", "ADMIN>ADMIN", "ADMIN>AGENT")),
            entry(UPDATE_USER_NAME, Set.of("ROOT_ADMIN=self", "ADMIN=self", "AGENT=self",
                    "ROOT_ADMIN>ADMIN", "ROOT_ADMIN>AGENT", "ADMIN>AGENT")),
            entry(DISABLE_USER, ADMINISTERED),
            entry(ENABLE_USER, ADMINISTERED),
            entry(DELETE_USER, ADMINISTERED),
            entry(INITIATE_PASSWORD_RESET, ADMINISTERED),
            entry(START_MFA_RECOVERY, ADMINISTERED),
            entry(RESEND_INVITATION, ADMINISTERED),
            entry(START_PROMOTION, Set.of("ROOT_ADMIN>AGENT")),
            entry(COMPLETE_PROMOTION, Set.of("ROOT_ADMIN>AGENT")),
            entry(COMPLETE_PROMOTION_REPLAY, Set.of("ROOT_ADMIN>ADMIN")),
            entry(CANCEL_PROMOTION, Set.of("ROOT_ADMIN>AGENT")),
            entry(TRANSFER_PROMOTION_CLIENTS, Set.of("ROOT_ADMIN>AGENT")),
            entry(REQUEST_EMAIL_CHANGE, Set.of("ROOT_ADMIN=self", "ROOT_ADMIN>ADMIN", "ROOT_ADMIN>AGENT", "ADMIN>AGENT")));

    static Stream<Arguments> targetedCases() {
        List<Arguments> cases = new ArrayList<>();
        for (UserOperation operation : UserOperation.values()) {
            if (operation.targetKind() != UserOperation.TargetKind.USER) {
                continue;
            }
            for (Role actor : Role.values()) {
                cases.add(Arguments.of(operation, actor, actor, true, ALLOWED.get(operation).contains(actor + "=self")));
                for (Role target : Role.values()) {
                    if (actor == Role.ROOT_ADMIN && target == Role.ROOT_ADMIN) {
                        continue; // exactly one root exists, so root never acts on another root
                    }
                    cases.add(Arguments.of(operation, actor, target, false,
                            ALLOWED.get(operation).contains(actor + ">" + target)));
                }
            }
        }
        return cases.stream();
    }

    @Test
    void everyTargetedOperationHasWrittenExpectations() {
        assertThat(ALLOWED.keySet()).containsExactlyInAnyOrderElementsOf(Arrays.stream(UserOperation.values())
                .filter(operation -> operation.targetKind() == UserOperation.TargetKind.USER)
                .toList());
    }

    @ParameterizedTest(name = "{0}: {1} on {2} (self={3}) permitted={4}")
    @MethodSource("targetedCases")
    void targetedOperationsFollowTheConfirmedMatrix(
            UserOperation operation, Role actor, Role target, boolean self, boolean expected) {
        assertThat(POLICY.permits(actor, ACTOR, operation, target, self ? ACTOR : OTHER)).isEqualTo(expected);
    }

    @ParameterizedTest(name = "{0} may be performed by {1}: {2}")
    @MethodSource("untargetedCases")
    void untargetedOperationsFollowTheConfirmedMatrix(UserOperation operation, Role actor, boolean expected) {
        assertThat(POLICY.permits(actor, operation)).isEqualTo(expected);
    }

    static Stream<Arguments> untargetedCases() {
        List<Arguments> cases = new ArrayList<>();
        for (UserOperation operation : UserOperation.values()) {
            for (Role actor : Role.values()) {
                switch (operation.targetKind()) {
                    // Directory and audit reads: Admins and root only, never Agents.
                    case NONE -> cases.add(Arguments.of(operation, actor, actor != Role.AGENT));
                    // Own profile, own name, own password, own logout: everyone, root included.
                    case SELF -> cases.add(Arguments.of(operation, actor, true));
                    default -> {
                    }
                }
            }
        }
        return cases.stream();
    }

    @ParameterizedTest(name = "{0} creating {1}: {2}")
    @MethodSource("creationCases")
    void creationFollowsTheConfirmedMatrix(Role actor, Role requested, boolean expected) {
        assertThat(POLICY.permitsCreating(actor, requested)).isEqualTo(expected);
    }

    static Stream<Arguments> creationCases() {
        Set<String> allowed = Set.of("ROOT_ADMIN>ADMIN", "ROOT_ADMIN>AGENT", "ADMIN>AGENT");
        List<Arguments> cases = new ArrayList<>();
        for (Role actor : Role.values()) {
            for (Role requested : Role.values()) {
                cases.add(Arguments.of(actor, requested, allowed.contains(actor + ">" + requested)));
            }
        }
        return cases.stream();
    }

    @Test
    void noOrdinaryOperationDisablesDeletesResetsOrRecoversRoot() {
        for (UserOperation operation : List.of(DISABLE_USER, ENABLE_USER, DELETE_USER, INITIATE_PASSWORD_RESET,
                START_MFA_RECOVERY, RESEND_INVITATION, START_PROMOTION, CANCEL_PROMOTION, TRANSFER_PROMOTION_CLIENTS)) {
            assertThat(POLICY.permits(Role.ADMIN, ACTOR, operation, Role.ROOT_ADMIN, OTHER)).as("admin: %s", operation).isFalse();
            assertThat(POLICY.permits(Role.ROOT_ADMIN, ACTOR, operation, Role.ROOT_ADMIN, ACTOR)).as("root self: %s", operation).isFalse();
        }
    }

    @ParameterizedTest(name = "{0} viewing (self={1}) permitted={2}")
    @MethodSource("viewingCases")
    void viewingAUserIsDecidedWithoutTheTargetsRole(Role actor, boolean self, boolean expected) {
        assertThat(POLICY.permitsViewing(actor, ACTOR, self ? ACTOR : OTHER)).isEqualTo(expected);
    }

    /**
     * Must agree with VIEW_USER for every target role, which is what lets a read refuse before
     * looking the target up.
     */
    static Stream<Arguments> viewingCases() {
        List<Arguments> cases = new ArrayList<>();
        for (Role actor : Role.values()) {
            cases.add(Arguments.of(actor, true, ALLOWED.get(VIEW_USER).contains(actor + "=self")));
            boolean everyTarget = Arrays.stream(Role.values())
                    .filter(target -> !(actor == Role.ROOT_ADMIN && target == Role.ROOT_ADMIN))
                    .allMatch(target -> ALLOWED.get(VIEW_USER).contains(actor + ">" + target));
            boolean noTarget = Arrays.stream(Role.values())
                    .noneMatch(target -> ALLOWED.get(VIEW_USER).contains(actor + ">" + target));
            assertThat(everyTarget || noTarget).as("VIEW_USER must not depend on the target role for %s", actor).isTrue();
            cases.add(Arguments.of(actor, false, everyTarget));
        }
        return cases.stream();
    }

    @Test
    void anOperationIsRefusedThroughTheWrongOverload() {
        assertThatIllegalArgumentException().isThrownBy(() -> POLICY.permits(Role.ROOT_ADMIN, DISABLE_USER));
        assertThatIllegalArgumentException().isThrownBy(() -> POLICY.permits(Role.ROOT_ADMIN, UserOperation.CREATE_USER));
        assertThatIllegalArgumentException().isThrownBy(
                () -> POLICY.permits(Role.ROOT_ADMIN, ACTOR, UserOperation.LIST_USERS, Role.AGENT, OTHER));
    }
}
