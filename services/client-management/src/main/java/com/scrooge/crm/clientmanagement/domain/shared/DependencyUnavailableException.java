package com.scrooge.crm.clientmanagement.domain.shared;

public class DependencyUnavailableException extends RuntimeException {

    public DependencyUnavailableException(String dependency) {
        super(dependency + " is temporarily unavailable");
    }

    public DependencyUnavailableException(String dependency, Throwable cause) {
        super(dependency + " is temporarily unavailable", cause);
    }
}

