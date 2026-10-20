package com.scrooge.crm.clientmanagement.domain.shared;

/** Serialization boundary for metadata that has already been reduced to its safe audit/event form. */
public interface SanitizedJson {
    String write(Object value);

    Object read(String value);
}
