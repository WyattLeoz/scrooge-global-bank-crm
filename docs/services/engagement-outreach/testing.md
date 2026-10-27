# Outreach testing

The [load directory](../../../services/engagement-outreach/load) holds local load tooling. Consult each script's options and the service test configuration before a run; use disposable test databases and explicitly selected endpoints.

These tools and any historical results do not establish deployed functionality, live-provider acceptance or current performance. Run service integration checks first and record the exact revision, environment, workload and measured results for any new run. Do not tune fixtures merely to reproduce an old score.

See the [specification](spec.md) for quality targets and the [accepted contract](checkpoint-2-contract.md) for snapshot, isolation and freshness requirements.

## Service checks

From `services/engagement-outreach/`, use Java 25 and Docker and run `./mvnw verify`. This does not establish real Cognito, shared audit, Aurora or deployed UI acceptance.

The required `RealClientManagementHttpIT` and optional `StageDGatewayIT` build Client Management through its own POM; Maven must be on PATH. Build output is in the temporary fixture directory's `build.log` and is included in assertion failures. A fixture build error is separate from Hikari warnings emitted while a test database is shutting down.
