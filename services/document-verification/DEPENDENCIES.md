# Application dependencies

The service uses the same Spring Boot 4.1.1 / Java 25 / AWS SDK 2.54.17 baseline as the adjacent services. It builds independently; the root Maven aggregator is not changed. This service overrides the managed Tomcat version to 11.0.26 and the Jackson 3 BOM to 3.1.7 to address the predeployment scan findings. The Java container uses the Ubuntu 24.04 (noble) Temurin base.

| Direct dependency family | License |
| --- | --- |
| Spring Boot / Spring Framework / Spring Security | Apache-2.0 |
| AWS SDK for Java v2 | Apache-2.0 |
| Jackson | Apache-2.0 |
| Flyway community PostgreSQL migration runtime | Apache-2.0 |
| PostgreSQL JDBC | BSD-2-Clause |
| Apache Maven Wrapper 3.3.4 | Apache-2.0 |

The Maven wrapper script is derived from Apache's pinned `maven-wrapper-3.3.4` source, commit `524486aff97d0748926a977665d5befb3251ff17`. Its original header is preserved; LICENSE and NOTICE are retained in LICENSES/. The build distribution is Maven 3.9.11. Dependency notices remain inside the packaged dependency JARs. Container base images carry their own retained license files. Generate a transitive dependency SBOM and review vulnerability/license findings before publishing images.

Model source and weight rights are separately tracked in THIRD_PARTY_NOTICES.md; they are not covered by these application dependency licenses.
