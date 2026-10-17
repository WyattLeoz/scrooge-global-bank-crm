"""Cognito pre token generation (V2): add API scopes to staff access tokens.

The frontend signs in with USER_PASSWORD_AUTH, and Cognito never puts custom
scopes in tokens issued by that flow. Client Management requires them, so this
adds the configured scopes to every user sign-in and refresh. Machine clients
(client credentials) never invoke a V2 trigger and keep their own scopes.
Staff authorization itself stays in User Management's live checks.
"""
import os

SCOPES = os.environ.get("SCOPES", "").split()


def handler(event, _context):
    event["response"]["claimsAndScopeOverrideDetails"] = {
        "accessTokenGeneration": {"scopesToAdd": SCOPES},
    }
    return event
