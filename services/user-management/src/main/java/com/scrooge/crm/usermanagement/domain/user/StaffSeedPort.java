package com.scrooge.crm.usermanagement.domain.user;

import java.util.List;

/** The non-root staff a fresh environment should invite automatically. Empty when none are configured. */
public interface StaffSeedPort {

    List<NewUser> staff();
}
