# DevPulse · Developer Work Prioritization Engine & Desktop Workspace

DevPulse is an industry-grade, developer-first work prioritization platform engineered in **100% pure Java 21**, powered by **Spring Boot 3.4.5**, **JavaFX 21**, **Thymeleaf**, and **PostgreSQL / H2**.

It synthesizes live GitHub signals — pull requests, open issues, commit velocity, and GitHub Actions CI build failures — into a mathematically scored priority queue (0–100 urgency index) with full explainability.

---

## 🚀 Key Capabilities

- **Zero-Token Public Repository Syncing**: Connect any public GitHub repository (e.g. `facebook/react`, `spring-projects/spring-boot`, or `octocat/Hello-World`) without needing a GitHub account or API key.
- **Private Repository & OAuth2 Integration**: Optional personal access tokens (classic & fine-grained) or native GitHub OAuth2 app login for private repositories and 5,000 req/hr rate limits.
- **Explainable Mathematical Heuristic Engine**:
  $$\text{Score} = \min(100, \text{CI Failure}[0..30] + \text{Age}[0..25] + \text{Commit Velocity}[0..20] + \text{Review Waiting}[0..15] + \text{Critical Severity}[0..10])$$
- **Task Management**: Mark tasks handled (`✓ Done`) or snooze for 24 hours (`⏱ Snooze`).
- **REST & JSON API**: Clean `/api/recommendations` and `/api/health` endpoints with downloadable JSON export.
- **Native JavaFX Desktop Client**: High-performance desktop application with master-detail navigation, search filters, and JSON/CSV data export.
- **Production-Ready Multi-Stage Docker & Compose**: Hardened container image running Adoptium Temurin 21 JRE, ZGC garbage collection, non-root user (`UID 10001`), and PostgreSQL 16 persistence.

---

## 🛠️ Quick Start (Local Run)

### 1. Start the Spring Boot Web Server
Double-click `start-spring.cmd` (or run in PowerShell):
```powershell
.\start-spring.ps1
```
Open **[http://localhost:8080](http://localhost:8080)** in your browser.

### 2. Launch the JavaFX Desktop Client
Double-click `start-desktop.cmd` (or run in PowerShell):
```powershell
.\start-desktop.ps1
```
The desktop client will open and connect to the local DevPulse backend at `http://localhost:8080`.

---

## 🧪 Comprehensive Verification Suite

Run all 53 automated integration assertions, JUnit tests, package build, and desktop compilation in one command:
```powershell
.\verify-all.ps1
```

---

## 🐳 Production Deployment (Docker + PostgreSQL)

1. Copy `.env.example` to `.env`:
   ```bash
   cp .env.example .env
   ```
2. Start the multi-container stack:
   ```bash
   docker compose up --build -d
   ```
3. Check container logs:
   ```bash
   docker compose logs -f app
   ```
4. Access the web dashboard at `http://localhost:8080`.

---

## 📁 Project Structure

```
devpulse/
├── src/main/java/com/devpulse/
│   ├── DevPulseApplication.java       # Spring Boot main class
│   ├── config/SecurityConfig.java     # Spring Security (PermitAll / OAuth2)
│   ├── domain/Activity.java           # Core record model
│   ├── github/GitHubClient.java       # Resilient GitHub API client
│   ├── scoring/RecommendationEngine.java # Mathematical prioritization heuristic
│   ├── storage/SnapshotRepository.java# ANSI SQL persistence (H2 & PostgreSQL)
│   └── web/DashboardController.java   # Thymeleaf & REST endpoints
├── src/main/resources/
│   ├── schema.sql                     # ANSI SQL table schemas
│   ├── static/style.css               # Developer-first dark theme CSS
│   └── templates/dashboard.html       # Thymeleaf dashboard with quick-sync bar
├── desktop/                           # JavaFX 21 desktop client module
│   ├── pom.xml                        # JavaFX Maven configuration
│   └── src/main/java/com/devpulse/desktop/DesktopApplication.java
├── tools/                             # Self-contained JDK 21 & Maven 3.10.2
├── Dockerfile                         # Multi-stage Adoptium 21 container build
├── compose.yaml                       # PostgreSQL 16 + DevPulse container stack
├── start-spring.cmd / .ps1            # 1-click web launcher
├── start-desktop.cmd / .ps1           # 1-click desktop launcher
└── verify-all.ps1                     # Complete test & compile verification
```

hi

