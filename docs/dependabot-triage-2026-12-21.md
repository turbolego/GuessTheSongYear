# Dependabot alert triage — 2026-12-21

Eight open Dependabot alerts on `main` (1 critical, 4 high, 3 moderate) were
triaged and verified **resolved on main**. None of the vulnerable version
ranges is reachable in the app's resolved dependency graph.

## Verification method

Local Gradle 9.9.4 resolution (JDK 25, matching CI) of
`:app:dependencies --configuration debugRuntimeClasspath` and
`debugUnitTestRuntimeClasspath`:

```
+--- org.bouncycastle:bcprov-jdk18on:1.87
+--- org.bouncycastle:bcpkix-jdk18on:1.87
+--- org.bouncycastle:bcutil-jdk18on:1.87
```

- `org.jdom:jdom2`, `org.bitbucket.b_c:jose4j`, `org.apache.httpcomponents:httpclient`,
  `org.apache.commons:commons-lang3` and `com.google.guava:guava` are **absent**
  from both resolved classpaths — the `constraints` block in
  `app/build.gradle.kts` pins them defensively, but nothing currently requests them.
- Bouncy Castle `bcprov/bcpkix/bcutil-jdk18on` all resolve to **1.87**
  (direct `implementation` + `constraints` + `resolutionStrategy` floor of 1.84).

## Per-alert result

| Alert | Severity | Package (GHSA) | Fixed in | Status on main |
|-------|----------|----------------|----------|----------------|
| #59 | critical | `bcprov-jdk18on` / `bc-fips` (GHSA-9pwp-9qqc-pr26, name-constraints bypass) | 1.85 | resolves to **1.87** ✓ |
| #58 | high | `bcprov-jdk18on` lazy-ASN.1 (GHSA-qp49-qgx5-5m26) | 1.85 | resolves to **1.87** ✓ |
| #23 | moderate | `bcpkix-jdk18on` risky crypto (GHSA-wg6q-6289-32hp) | 1.84 | resolves to **1.87** ✓ |
| #17 | high | `jdom2` XXE (GHSA-2363-cqg2-863c) | 2.0.6.1 | **not in graph** (constraint 2.0.6.1) ✓ |
| #19 | high | `jose4j` DoS (GHSA-3677-xxcr-wjqv) | 0.9.6 | **not in graph** (constraint 0.9.7) ✓ |
| #66 | high | `guava` CompactHashMap deser. (GHSA-xxph-c9ww-hj94) | > 33.7.1-jre | **not in graph** (constraint 33.8.0-jre) ✓ |
| #42 | moderate | `httpclient` XSS (GHSA-7r82-7xv7-xcpj) | 4.5.13 | **not in graph** (constraint 4.5.14) ✓ |
| #43 | moderate | `commons-lang3` recursion DoS (GHSA-j288-q9x7-2f5v) | 3.18.0 | **not in graph** (constraint 3.22.0) ✓ |

## Disposition

- The Bouncy Castle alerts should auto-close as *fixed* on the next Dependabot
  re-scan; the five not-in-graph alerts need a manual **dismissal** in the UI
  (the `dependabot/alerts` update API requires the `security_events` scope, which
  the automation token lacks; only `state: open|dismissed` is API-writable,
  `fixed` is reserved for GitHub's own detection).
- Rationale recorded here so the dismissals are reversible and auditable.
