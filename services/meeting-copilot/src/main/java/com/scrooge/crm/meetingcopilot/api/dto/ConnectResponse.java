package com.scrooge.crm.meetingcopilot.api.dto;

/**
 * Where to send the Agent's browser to grant access. The URL carries the one-time {@code state} and the PKCE
 * challenge by design - it is the Agent's own browser URL for the length of the handshake - but never a
 * secret: the binding value travels in a cookie and the PKCE verifier never leaves the server.
 */
public record ConnectResponse(String authorizationUrl) {
}
