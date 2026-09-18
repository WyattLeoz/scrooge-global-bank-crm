package com.scrooge.crm.usermanagement.domain.user;

import com.scrooge.crm.usermanagement.domain.*;

import com.scrooge.crm.usermanagement.domain.authorization.Actor;
import com.scrooge.crm.usermanagement.domain.authorization.ActorAuthorizationException;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationCheckService;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationDecision;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationSnapshot;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizedTarget;
import com.scrooge.crm.usermanagement.domain.authorization.MutationAuthorizationService;
import com.scrooge.crm.usermanagement.domain.authorization.OperationNotPermittedException;
import com.scrooge.crm.usermanagement.domain.authorization.UserOperation;
import com.scrooge.crm.usermanagement.domain.authorization.UserPermissionPolicy;

import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The user directory and direct profile reads.
 *
 * <p>Reads decide with the Actor's role from this request's entry check and take no lock: a read
 * changes nothing, so there is no commit for a concurrent demotion to slip before.
 *
 * <p>Permission is decided before any lookup, so a caller who may not read another user cannot
 * tell an existing ID from an unknown one. A deleted user is filtered by the repository query and
 * surfaces as the same {@link UserNotFoundException} as an unknown ID.
 */
@Service
@Transactional(readOnly = true)
public class UserDirectoryService {

    /** Total, so a page boundary never repeats or skips a user between requests. */
    static final Sort DIRECTORY_ORDER = Sort.by("lastName", "firstName", "id");

    private final CrmUserRepository users;
    private final UserPermissionPolicy permissions;

    public UserDirectoryService(CrmUserRepository users, UserPermissionPolicy permissions) {
        this.users = users;
        this.permissions = permissions;
    }

    /** A page of non-deleted users, disabled ones included with their status. */
    public Page<CrmUser> list(Actor actor, int page, int size) {
        if (!permissions.permits(actor.role(), UserOperation.LIST_USERS)) {
            throw new OperationNotPermittedException(UserOperation.LIST_USERS);
        }
        return users.findDirectory(PageRequest.of(page, size, DIRECTORY_ORDER));
    }

    public CrmUser view(Actor actor, UUID userId) {
        if (!permissions.permitsViewing(actor.role(), actor.userId(), userId)) {
            throw new OperationNotPermittedException(UserOperation.VIEW_USER);
        }
        return users.findInDirectoryById(userId).orElseThrow(() -> new UserNotFoundException(userId));
    }

    /** Not found only if the account was deleted after this request's entry check. */
    public CrmUser viewOwnProfile(Actor actor) {
        if (!permissions.permits(actor.role(), UserOperation.VIEW_OWN_PROFILE)) {
            throw new OperationNotPermittedException(UserOperation.VIEW_OWN_PROFILE);
        }
        return users.findInDirectoryById(actor.userId()).orElseThrow(() -> new UserNotFoundException(actor.userId()));
    }
}
