package com.scrooge.crm.usermanagement.domain.emailchange;

import com.scrooge.crm.usermanagement.domain.Problem;
import com.scrooge.crm.usermanagement.domain.ProblemException;

/**
 * A redeemed verification outcome whose state change must commit before returning HTTP 409.
 *
 * <p>Its own type, rather than a plain {@link ProblemException}, so that
 * {@code noRollbackFor} can name exactly these outcomes and no other refusal.
 */
public class EmailChangeVerificationException extends ProblemException {
    public EmailChangeVerificationException(Problem problem) {
        super(problem);
    }
}
