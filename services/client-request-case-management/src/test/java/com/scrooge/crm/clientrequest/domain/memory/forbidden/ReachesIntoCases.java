package com.scrooge.crm.clientrequest.domain.memory.forbidden;

import com.scrooge.crm.clientrequest.domain.CaseService;

/** A Client Memory class that calls Case Desk's service directly, which the module rule must refuse. Test only. */
public class ReachesIntoCases {

    private final CaseService cases;

    public ReachesIntoCases(CaseService cases) {
        this.cases = cases;
    }

    public Object cases() {
        return cases;
    }
}
