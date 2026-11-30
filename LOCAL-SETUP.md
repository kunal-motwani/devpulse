# Run DevPulse locally

## Java launcher

Double-click `start-local.cmd` on Windows, or run `./start-local.sh` on Linux/macOS. A JDK 21 or later must be on PATH. Open http://localhost:8080 after the terminal prints the startup message. Keep that terminal open while using the application. Ctrl+C stops the server.

This launcher includes the complete local dashboard, filters, task details, explanations, repository management, handled tasks, 24-hour snoozes, settings and JSON export. It uses the same Activity model and scoring rules as the Spring backend. Pages are rendered in Java. Sample data is labelled. Task actions change the DevPulse workspace only.

Snapshots are stored in `data/workspaces` using Java serialization with an input filter and atomic replacement. OAuth tokens stay in server memory. Deleting or replacing application data is unnecessary for normal operation. The data directory is excluded from the deliverable archive.

## Spring Boot and JavaFX dependencies

Double-click `install-dependencies.cmd` in a normal Windows terminal with internet access. The script installs Java 21 and Maven within `tools`, checks download hashes, fetches the Spring, OAuth, Thymeleaf, JDBC, PostgreSQL, test and JavaFX dependencies, runs backend tests and builds both modules. It stops on a failed download or build and reports the actual error.

Maven 3.10.2 is included in the updated project archive. Its SHA-512 digest was checked against Apache's published checksum. Spring and JavaFX dependencies have not been downloaded in the restricted execution environment. No successful Spring build is claimed.

Run `start-spring.cmd` after installation completes. Use only one runtime on port 8080 at a time. The Spring runtime currently has the earlier dashboard implementation and a smaller feature set than the JDK launcher. Use JDK 21 for this Spring Boot 3.4 project. The available local JDK 26 compiled the standalone launcher, but is outside the verified compatibility range for this Spring Boot line.

## GitHub connection

For the Java launcher, set `GITHUB_CLIENT_ID` and `GITHUB_CLIENT_SECRET` in the environment before starting it. Register the callback `http://localhost:8080/auth/callback`. Then open Settings and connect GitHub. Add repositories in `owner/repository` format.

For Spring Boot, use profile `github` and callback `http://localhost:8080/login/oauth2/code/github`. Set `DATABASE_URL`, `DATABASE_USER` and `DATABASE_PASSWORD` for PostgreSQL as described in README.md. Credentials belong in your local environment.

The standalone launcher can use PostgreSQL when `DATABASE_URL` starts with `jdbc:postgresql:` and the PostgreSQL JDBC driver is placed in `lib`. With no database URL, it uses file storage. The two runtime persistence formats are separate.

## Verification performed

`test-local.ps1` compiled the local application and passed 53 assertions covering bounded scoring, contribution totals, threshold boundaries, JSON parsing, output escaping, native serialization, persistence across store reloads, user isolation, concurrent saves, request handlers, search, exports, task actions, CSRF rejection, OAuth-state rejection and invalid routes.

These checks invoke handlers in process. A real localhost connection could not be verified from the restricted execution environment. The server printed its startup message, but browser and terminal connections timed out. Permission to start the process outside that environment was rejected. The server should be started in your own terminal for a browser-accessible session.

Live GitHub OAuth, real GitHub sync, PostgreSQL, JavaFX rendering and the full Spring Boot build remain unverified. The GitHub adapter supports pagination up to 1,000 records per collection, reports incomplete data, respects observed rate-limit headers and links latest failing workflows to PR head commits. Scores cover repository work, including teammates' work. Exact review-request age, repeated-failure weighting, webhooks, schema migrations, deployment monitoring and production load testing remain future work.
