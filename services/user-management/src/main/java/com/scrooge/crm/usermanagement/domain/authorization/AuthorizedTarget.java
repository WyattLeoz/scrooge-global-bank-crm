package com.scrooge.crm.usermanagement.domain.authorization;

import com.scrooge.crm.usermanagement.domain.user.*;

import com.scrooge.crm.usermanagement.domain.*;
import com.scrooge.crm.usermanagement.domain.session.*;

/**
 * The locked, re-checked rows a mutation may now change, within the transaction that locked them.
 *
 * @param actor the acting user, as currently committed
 * @param target the affected user; the same instance as {@code actor} when acting on oneself
 */
public record AuthorizedTarget(CrmUser actor, CrmUser target) {
}
