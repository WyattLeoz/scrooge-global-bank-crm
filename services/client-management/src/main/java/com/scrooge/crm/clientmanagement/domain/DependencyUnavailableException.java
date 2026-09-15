package com.scrooge.crm.clientmanagement.domain;

public class DependencyUnavailableException extends RuntimeException {

    public DependencyUnavailableException(String dependency) {
        super(dependency + " is temporarily unavailable");
    }
}

