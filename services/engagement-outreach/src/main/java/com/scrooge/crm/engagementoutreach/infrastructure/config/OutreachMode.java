package com.scrooge.crm.engagementoutreach.infrastructure.config;

/**
 * How the service gets its answers about users and clients.
 *
 * <ul>
 *   <li>{@code DEMO}: a local roster stands in for User Management and the seed's client owners for
 *       Client Management, and audit events are logged. Refused on AWS. Tokens are still validated
 *       in full.</li>
 *   <li>{@code INTEGRATED}: User Management decides every request, Client Management decides every
 *       read of a client's history and every write, and audit events go to the shared audit store,
 *       all with machine tokens and failing closed. Needs every {@code crm.outreach.integration.*}
 *       setting.</li>
 * </ul>
 */
public enum OutreachMode {
    DEMO,
    INTEGRATED
}
