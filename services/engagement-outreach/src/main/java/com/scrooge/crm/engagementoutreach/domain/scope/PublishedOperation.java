package com.scrooge.crm.engagementoutreach.domain.scope;

import java.lang.annotation.*;

/** A client-dependent service boundary: entity, coherent generation and freshness apply together. */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
public @interface PublishedOperation { }
