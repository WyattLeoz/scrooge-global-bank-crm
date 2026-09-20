package com.scrooge.crm.clientmanagement.infrastructure.config;

import java.util.Set;
import java.util.TreeSet;

public final class ApplicationRouteCoverage {

    private ApplicationRouteCoverage() {
    }

    public static Set<String> undocumented(Set<String> applicationRoutes, Set<String> documentedRoutes) {
        var missing = new TreeSet<>(applicationRoutes);
        missing.removeAll(documentedRoutes);
        return Set.copyOf(missing);
    }
}
