# User Management

User Management owns CRM staff, sessions, current authorization decisions and the shared audit store. Cognito handles staff authentication; CRM account/session state determines current access. Agents work their own clients, Admins manage staff and read client data across their entity, and Root Admin sets up admins.

## Architecture and contracts

The Java 25 / Spring Boot application separates `api`, `domain` and `infrastructure` packages. PostgreSQL stores service-owned state and Flyway manages schema changes. Infrastructure adapters handle Cognito and shared audit storage. See the [source](../../../services/user-management/src/main/java/com/scrooge/crm/usermanagement) and [OpenAPI contract](../../../services/user-management/openapi/user-management-v1.yaml).

## Guides

- [Setup](setup.md)
- [API and integrations](api.md)
- [Testing](testing.md)
- [Shared audit contract and delivery](audit.md)
