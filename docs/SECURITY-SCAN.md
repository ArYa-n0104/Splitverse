# Dependency and security scan

Run on 18 December 2026 against the code in this folder.

| Check | Tool | Result |
|---|---|---|
| Front-end packages (all, including dev) | `npm audit` | **0 known vulnerabilities** |
| Browser-test packages (`e2e/`) | `npm audit` | **0 known vulnerabilities** |
| Java libraries inside the built jar (Spring Boot, Lettuce, AWS SDK and the rest) | Trivy (`trivy image`, Java jar scanner) | **0 known vulnerabilities** |
| OS packages in the runtime image (`eclipse-temurin:21-jre-noble`, Ubuntu 24.04, after `apt-get upgrade` and Tesseract) | Trivy | **0 critical, 0 high.** 101 medium and 19 low, none with a fixed version from Ubuntu yet (mostly Tesseract's own libraries, libxml2, GnuTLS and Perl) |
| `pom.xml` and `package-lock.json` | OSV-Scanner | Could not finish: the build sandbox could not reach the OSV and deps.dev APIs. Run `osv-scanner scan source -r .` on a normal network. |

## What changed since the first scan

The first version ran on Alpine, where Trivy found 19 high and 22 medium findings, all with fixes, but the sandbox couldn't reach Alpine's mirror to apply them. Reading receipts needs Tesseract, which is far better supported on glibc, so the runtime moved to the Ubuntu 24.04 JRE image. Its Dockerfile runs `apt-get upgrade` at build time, and this time the build ran end to end. Every high finding is gone. What's left are medium and low issues that Ubuntu hasn't shipped fixes for; rebuilding the image regularly picks those up as they land.

The app never feeds untrusted input to libxml2, GnuTLS or Perl. Tesseract does read untrusted images, which is why the server re-decodes every upload with Java first, hands Tesseract a clean PNG it wrote itself, and runs it with no shell, a 20 second timeout, two at a time and a private temp folder (see the README's security table).

After `docker compose build`, check with:

```bash
docker run --rm -v /var/run/docker.sock:/var/run/docker.sock aquasec/trivy image splitmint-app
```

## Checks built into the code and tests

See the Security table in the README and `ApiSecurityTest`. Those tests send real HTTP requests to a running app and Postgres. They cover CSRF, access between users, lockout, 2FA replay, single-use links, upload type checks and CSV formula injection.

## Re-running the scans

```bash
cd frontend && npm audit
osv-scanner scan source -r .
docker compose build && trivy image splitmint-app
```
