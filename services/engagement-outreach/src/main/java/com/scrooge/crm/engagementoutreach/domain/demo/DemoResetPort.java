package com.scrooge.crm.engagementoutreach.domain.demo;

import java.util.Map;
import java.util.Optional;

/** Wipes the outreach data and reloads the demo seed, so a demo can be run again from the start. */
public interface DemoResetPort {

    /** What was loaded, by table. Empty where resetting is not allowed (outside demo mode). */
    Optional<Map<String, Integer>> reset();
}
