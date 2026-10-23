package com.scrooge.crm.usermanagement.domain;

/**
 * The domain refused a request for a reason it reports to the caller as one {@link Problem}.
 *
 * <p>The message reaches operational logs, never the caller: the problem's name plus, at most, a
 * server-minted identifier or a fixed classification. Never an email, a payload or provider error
 * text - a cause is carried for its class only.
 */
public class ProblemException extends RuntimeException {

    private final Problem problem;

    public ProblemException(Problem problem) {
        super(problem.name());
        this.problem = problem;
    }

    /** @param context a log-safe identifier or classification, such as a user ID */
    public ProblemException(Problem problem, Object context) {
        super(problem.name() + ": " + context);
        this.problem = problem;
    }

    public ProblemException(Problem problem, Throwable cause) {
        super(problem.name(), cause);
        this.problem = problem;
    }

    public Problem problem() {
        return problem;
    }
}
