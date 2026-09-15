# Client Management service

Requires Java 25, Maven 3.9+, and PostgreSQL 17. Production secrets are supplied through the later Secrets Manager adapter; the local profile contains synthetic local-only database credentials.

The local profile imports the ignored `.env` file. Configure the Cognito issuer, JWKS URI, and allowed frontend app-client ID there. The default custom scopes are:

- `client-management/clients.read`
- `client-management/clients.write`
- `client-management/internal.access`

Create these scopes on a Cognito resource server and allow the appropriate scopes on each app client. Access tokens must have `token_use=access`; ID tokens are rejected.

Validation follows the official [Amazon Cognito JWT verification guidance](https://docs.aws.amazon.com/cognito/latest/developerguide/amazon-cognito-user-pools-using-tokens-verifying-a-jwt.html), [Cognito access-token claim reference](https://docs.aws.amazon.com/cognito/latest/developerguide/amazon-cognito-user-pools-using-the-access-token.html), and [Spring Security resource-server JWT guidance](https://docs.spring.io/spring-security/reference/servlet/oauth2/resource-server/jwt.html). Cognito identifies the issuing app client in an access token with `client_id`; an optional `aud` is a separate resource-binding claim and is not substituted for that check.

```powershell
docker compose up -d postgres
mvn spring-boot:run -Dspring-boot.run.profiles=local
mvn verify
```

The API base path is `/api/v1`; business endpoints begin in Phase 2.
