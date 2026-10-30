package com.scrooge.crm.engagementoutreach.infrastructure.workflow;

import com.scrooge.crm.engagementoutreach.domain.workflow.EmailDeliveryPort;

import software.amazon.awssdk.services.sesv2.SesV2Client;
import software.amazon.awssdk.services.sesv2.model.*;

/**
 * Transport adapter only, deliberately NOT a Spring bean. Live wiring awaits recipient/sender
 * ownership contract and approved SES infrastructure. Supply a client with SDK retries disabled.
 * Before calling, a future live dispatcher MUST commit an UNKNOWN reservation, then reconcile the
 * receipt separately. Never wrap this remote call in the capture runner's database transaction or
 * automatically retry UNKNOWN.
 */
public final class SesEmailAdapter implements EmailDeliveryPort {
    private final SesV2Client client;

    public SesEmailAdapter(SesV2Client client) {
        this.client = client;
    }

    public Receipt send(Message m) {
        if (m.recipient() == null || m.sender() == null || m.replyTo() == null)
            return new Receipt(Status.FAILED, null);
        try {
            var response =
                    client.sendEmail(
                            r ->
                                    r.fromEmailAddress(m.sender())
                                            .replyToAddresses(m.replyTo())
                                            .destination(d -> d.toAddresses(m.recipient()))
                                            .content(
                                                    c ->
                                                            c.simple(
                                                                    e ->
                                                                            e.subject(
                                                                                            t ->
                                                                                                    t.data(
                                                                                                                    m
                                                                                                                            .subject())
                                                                                                            .charset(
                                                                                                                    "UTF-8"))
                                                                                    .body(
                                                                                            b ->
                                                                                                    b
                                                                                                            .text(
                                                                                                                    t ->
                                                                                                                            t.data(
                                                                                                                                            m
                                                                                                                                                    .body())
                                                                                                                                    .charset(
                                                                                                                                            "UTF-8")))))
                                            .emailTags(
                                                    MessageTag.builder()
                                                            .name("workflow-message")
                                                            .value(m.logicalId().toString())
                                                            .build()));
            return response.messageId() == null
                    ? new Receipt(Status.UNKNOWN, null)
                    : new Receipt(Status.ACCEPTED, response.messageId());
        } catch (SesV2Exception e) {
            // Explicit client errors are rejected; timeouts and server errors may have accepted the
            // email.
            return new Receipt(
                    e.statusCode() >= 400 && e.statusCode() < 500 && e.statusCode() != 408
                            ? Status.FAILED
                            : Status.UNKNOWN,
                    null);
        } catch (RuntimeException e) {
            return new Receipt(Status.UNKNOWN, null);
        }
    }
}
