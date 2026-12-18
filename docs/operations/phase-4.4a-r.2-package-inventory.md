# Phase 4.4A-R.2 package inventory

The pinned linux/amd64 image was scanned locally with Trivy 0.77.0 on 2026-12-18 at 12:48 IST. The image used Eclipse Temurin 21.0.13.1+2 and Alpine 3.24.4. The [phase ledger](../status/phase-4.4a-r.2.md) contains the runtime probes and exact resource cleanup. Public package and vulnerability metadata supplied the only scanner inputs outside the built image.

| Identity | SHA-256 |
| --- | --- |
| Pinned Temurin base index | `5d7689f47d670aca766b9503a70bccc2d73b4eb9221ae8f714ae958313c4ce70` |
| Built image index | `44f085689ee0c61c23fa6715192207f3a19b93797832c62e168fc8a694774509` |
| Built linux/amd64 manifest | `632c9f7b53dd2ba57f356a493499659d78433e91dd0dcc38f2a8345fa0d1f95d` |
| Image configuration | `4c68be872b546603c0dc291347672c869a4a29d4ad4bf77f35efb6764f9f08f3` |
| Scanned archive | `193d26324ed138d9f92ea9dab104f6ca4e38ed16f8423b5f890c777a7b253b90` |
| Executable application JAR | `60d5c7c608ac069f873176ea12479ec897934fafe5c5a8ed822204e715039af2` |

The advisory database v2 was updated 2026-12-18 01:19:06 UTC. The Java index v1 was updated 2026-12-18 01:05:16 UTC. Authentication was unnecessary for the offline local scan. The result contained zero findings at each severity, with no issue-specific dispositions. Scanner coverage follows the indexed distributions and artifacts. Vendor binaries outside that package inventory require separate vendor review. [Trivy release](https://github.com/aquasecurity/trivy/releases/tag/v0.77.0) · [Temurin release](https://github.com/adoptium/temurin21-binaries/releases/tag/jdk-21.0.13.1%2B2).

```powershell
trivy image --input <local-image.tar> --cache-dir <local-db-cache> --scanners vuln --skip-db-update --skip-java-db-update --offline-scan --list-all-pkgs --ignore-unfixed=false --severity UNKNOWN,LOW,MEDIUM,HIGH,CRITICAL --format json --output <local-report.json>
```

## Alpine packages

Trivy enumerated all 73 installed Alpine packages in the exported image.

| Package | Installed version | Source package |
| --- | --- | --- |
| `acl-libs` | `2.3.2-r1` | `acl` |
| `alpine-baselayout` | `3.7.2-r1` | `alpine-baselayout` |
| `alpine-baselayout-data` | `3.7.2-r1` | `alpine-baselayout` |
| `alpine-keys` | `2.6-r0` | `alpine-keys` |
| `alpine-release` | `3.24.4-r0` | `alpine-base` |
| `apk-tools` | `3.0.9-r0` | `apk-tools` |
| `brotli-libs` | `1.2.1-r0` | `brotli` |
| `busybox` | `1.37.0-r35` | `busybox` |
| `busybox-binsh` | `1.37.0-r35` | `busybox` |
| `ca-certificates` | `20261020-r0` | `ca-certificates` |
| `ca-certificates-bundle` | `20261020-r0` | `ca-certificates` |
| `coreutils` | `9.11-r0` | `coreutils` |
| `coreutils-env` | `9.11-r0` | `coreutils` |
| `coreutils-fmt` | `9.11-r0` | `coreutils` |
| `coreutils-sha512sum` | `9.11-r0` | `coreutils` |
| `encodings` | `1.1.0-r0` | `encodings` |
| `fontconfig` | `2.17.1-r1` | `fontconfig` |
| `font-dejavu` | `2.37-r6` | `font-dejavu` |
| `freetype` | `2.14.3-r0` | `freetype` |
| `gdbm` | `1.26-r0` | `gdbm` |
| `gmp` | `6.3.0-r4` | `gmp` |
| `gnupg` | `2.4.9-r1` | `gnupg` |
| `gnupg-dirmngr` | `2.4.9-r1` | `gnupg` |
| `gnupg-gpgconf` | `2.4.9-r1` | `gnupg` |
| `gnupg-keyboxd` | `2.4.9-r1` | `gnupg` |
| `gnupg-utils` | `2.4.9-r1` | `gnupg` |
| `gnupg-wks-client` | `2.4.9-r1` | `gnupg` |
| `gnutls` | `3.8.14-r0` | `gnutls` |
| `gpg` | `2.4.9-r1` | `gnupg` |
| `gpg-agent` | `2.4.9-r1` | `gnupg` |
| `gpgsm` | `2.4.9-r1` | `gnupg` |
| `gpgv` | `2.4.9-r1` | `gnupg` |
| `gpg-wks-server` | `2.4.9-r1` | `gnupg` |
| `libapk` | `3.0.9-r0` | `apk-tools` |
| `libassuan` | `3.0.2-r0` | `libassuan` |
| `libattr` | `2.5.2-r2` | `attr` |
| `libbz2` | `1.0.8-r6` | `bzip2` |
| `libcrypto3` | `3.5.10-r0` | `openssl` |
| `libexpat` | `2.11.0-r0` | `expat` |
| `libffi` | `3.5.2-r1` | `libffi` |
| `libfontenc` | `1.1.10-r0` | `libfontenc` |
| `libgcrypt` | `1.12.2-r0` | `libgcrypt` |
| `libgpg-error` | `1.61-r0` | `libgpg-error` |
| `libidn2` | `2.3.8-r0` | `libidn2` |
| `libintl` | `1.0-r0` | `gettext` |
| `libksba` | `1.7.0-r0` | `libksba` |
| `libldap` | `2.6.15-r0` | `openldap` |
| `libncursesw` | `6.6_p20260516-r0` | `ncurses` |
| `libpng` | `1.6.59-r0` | `libpng` |
| `libsasl` | `2.1.28-r9` | `cyrus-sasl` |
| `libssl3` | `3.5.10-r0` | `openssl` |
| `libtasn1` | `4.21.0-r0` | `libtasn1` |
| `libunistring` | `1.4.2-r0` | `libunistring` |
| `mkfontscale` | `1.2.4-r0` | `mkfontscale` |
| `musl` | `1.2.6-r3` | `musl` |
| `musl-locales` | `0.1.0-r1` | `musl-locales` |
| `musl-locales-lang` | `0.1.0-r1` | `musl-locales` |
| `musl-utils` | `1.2.6-r3` | `musl` |
| `ncurses-terminfo-base` | `6.6_p20260516-r0` | `ncurses` |
| `nettle` | `3.10.2-r0` | `nettle` |
| `npth` | `1.8-r0` | `npth` |
| `openssl` | `3.5.10-r0` | `openssl` |
| `p11-kit` | `0.26.2-r0` | `p11-kit` |
| `p11-kit-trust` | `0.26.2-r0` | `p11-kit` |
| `pinentry` | `1.3.2-r0` | `pinentry` |
| `scanelf` | `1.3.9-r1` | `pax-utils` |
| `skalibs-libs` | `2.15.0.0-r0` | `skalibs` |
| `sqlite-libs` | `3.54.1-r1` | `sqlite` |
| `ssl_client` | `1.37.0-r35` | `busybox` |
| `tzdata` | `2026f-r0` | `tzdata` |
| `utmps-libs` | `0.1.3.3-r0` | `utmps` |
| `zlib` | `1.4-r0` | `zlib` |
| `zstd-libs` | `1.5.7-r2` | `zstd` |

## Packaged Maven libraries

The executable JAR contains the 62 entries below under `BOOT-INF/lib/`. Trivy indexed those entries and the GMIE application artifact. The packaged Kafka client is `org.apache.kafka:kafka-clients:4.3.2`.

- `checker-qual-3.55.1.jar`
- `classmate-1.7.3.jar`
- `commons-logging-1.3.6.jar`
- `flyway-core-12.4.0.jar`
- `flyway-database-postgresql-12.4.0.jar`
- `HdrHistogram-2.2.2.jar`
- `hibernate-validator-9.1.6.Final.jar`
- `jackson-annotations-2.21.jar`
- `jackson-core-3.1.8.jar`
- `jackson-databind-3.1.8.jar`
- `jakarta.annotation-api-3.0.0.jar`
- `jakarta.validation-api-3.1.1.jar`
- `jboss-logging-3.6.3.Final.jar`
- `jspecify-1.0.1.jar`
- `jul-to-slf4j-2.0.20.jar`
- `kafka-clients-4.3.2.jar`
- `log4j-api-2.25.5.jar`
- `log4j-to-slf4j-2.25.5.jar`
- `logback-classic-1.5.38.jar`
- `logback-core-1.5.38.jar`
- `lz4-java-1.11.4.jar`
- `micrometer-commons-1.17.3.jar`
- `micrometer-core-1.17.3.jar`
- `micrometer-jakarta9-1.17.3.jar`
- `micrometer-observation-1.17.3.jar`
- `micrometer-registry-prometheus-1.17.3.jar`
- `postgresql-42.7.14.jar`
- `prometheus-metrics-config-1.7.0.jar`
- `prometheus-metrics-core-1.7.0.jar`
- `prometheus-metrics-exposition-formats-1.7.0.jar`
- `prometheus-metrics-exposition-textformats-1.7.0.jar`
- `prometheus-metrics-model-1.7.0.jar`
- `prometheus-metrics-tracer-common-1.7.0.jar`
- `slf4j-api-2.0.20.jar`
- `snakeyaml-2.6.jar`
- `snappy-java-1.1.10.11.jar`
- `spring-aop-7.0.11.jar`
- `spring-beans-7.0.11.jar`
- `spring-boot-4.1.3.jar`
- `spring-boot-actuator-4.1.3.jar`
- `spring-boot-actuator-autoconfigure-4.1.3.jar`
- `spring-boot-autoconfigure-4.1.3.jar`
- `spring-boot-health-4.1.3.jar`
- `spring-boot-http-converter-4.1.3.jar`
- `spring-boot-jackson-4.1.3.jar`
- `spring-boot-jarmode-tools-4.1.3.jar`
- `spring-boot-micrometer-metrics-4.1.3.jar`
- `spring-boot-micrometer-observation-4.1.3.jar`
- `spring-boot-servlet-4.1.3.jar`
- `spring-boot-tomcat-4.1.3.jar`
- `spring-boot-validation-4.1.3.jar`
- `spring-boot-webmvc-4.1.3.jar`
- `spring-boot-web-server-4.1.3.jar`
- `spring-context-7.0.11.jar`
- `spring-core-7.0.11.jar`
- `spring-expression-7.0.11.jar`
- `spring-web-7.0.11.jar`
- `spring-webmvc-7.0.11.jar`
- `tomcat-embed-core-11.0.30.jar`
- `tomcat-embed-el-11.0.30.jar`
- `tomcat-embed-websocket-11.0.30.jar`
- `zstd-jni-1.5.6-10.jar`
