package com.devpulse.local;

import com.devpulse.domain.Activity;
import com.devpulse.scoring.RecommendationEngine;
import com.devpulse.scoring.RecommendationEngine.Recommendation;
import com.devpulse.workspace.RepositorySnapshot;
import com.devpulse.workspace.Workspace;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

public final class DashboardView {
    private final RecommendationEngine engine;

    public DashboardView(RecommendationEngine engine) {
        this.engine = engine;
    }

    public String render(SessionManager.Session session, Workspace workspace, String path,
                         Map<String, String> query, String storage, boolean oauthConfigured) {
        List<Activity> activities = workspace.repositories().stream().flatMap(repository -> repository.activities().stream()).toList();
        List<Recommendation> all = engine.rank(activities);
        List<Recommendation> active = all.stream().filter(item -> !hidden(workspace, item.activity().id())).toList();
        long hiddenCount = all.size() - active.size();
        String current = path.equals("/") ? "Overview" : switch (path) {
            case "/repositories" -> "Repositories";
            case "/insights" -> "Scoring insights";
            case "/settings" -> "Settings";
            case "/archive" -> "Handled tasks";
            default -> "Task details";
        };
        StringBuilder body = new StringBuilder();
        body.append("<!doctype html><html lang='en'><head><meta charset='utf-8'><meta name='viewport' content='width=device-width,initial-scale=1'>")
                .append("<title>DevPulse · ").append(current).append("</title><link rel='stylesheet' href='/app.css'></head><body>")
                .append("<a class='skip' href='#content'>Skip to content</a><aside class='sidebar'><a class='brand' href='/'><span class='brand-mark'>◈</span> DevPulse</a>")
                .append("<div class='workspace-label'>WORKSPACE</div><nav>");
        nav(body, "/", "Overview", "▦", path, 0);
        nav(body, "/repositories", "Repositories", "▤", path, 0);
        nav(body, "/insights", "Scoring insights", "▥", path, 0);
        nav(body, "/archive", "Handled tasks", "✓", path, hiddenCount);
        nav(body, "/settings", "Settings", "⚙", path, 0);
        String avatar = session.demo() ? "D"
                : (session.login == null || session.login.isBlank() ? "G"
                : escape(session.login.substring(0, 1).toUpperCase(java.util.Locale.ROOT)));
        body.append("</nav><div class='sidebar-bottom'><div class='avatar'>")
                .append(avatar)
                .append("</div><div><strong>").append(escape(session.login)).append("</strong><small>")
                .append(session.demo() ? "Local demo" : "GitHub connected")
                .append("</small></div></div></aside><div class='page'><header class='topbar'><div>Workspace <span>/</span> <strong>")
                .append(current).append("</strong></div><span class='mode-tag'>")
                .append(session.demo() ? "Sample data" : "GitHub workspace")
                .append("</span></header><main id='content'>");
        String notice = session.notice;
        session.notice = "";
        if (!notice.isEmpty()) {
            body.append("<div class='notice' role='status'>").append(escape(notice)).append("</div>");
        }
        for (RepositorySnapshot repository : workspace.repositories()) {
            for (String warning : repository.warnings()) {
                body.append("<div class='notice warning'>").append(escape(repository.name())).append(" · ")
                        .append(escape(warning)).append("</div>");
            }
        }
        switch (path) {
            case "/" -> overview(body, session, workspace, active, hiddenCount, query);
            case "/repositories" -> repositories(body, session, workspace);
            case "/insights" -> insights(body, active);
            case "/settings" -> settings(body, session, storage, oauthConfigured);
            case "/archive" -> archive(body, session, workspace, all);
            case "/task" -> task(body, session, workspace, all, query.getOrDefault("id", ""));
            default -> throw new IllegalArgumentException("Unknown page.");
        }
        body.append("<footer><span>DevPulse</span> Explainable priorities · Weighted model v1</footer></main></div></body></html>");
        return body.toString();
    }

    private void nav(StringBuilder body, String href, String title, String icon, String current, long badge) {
        body.append("<a href='").append(href).append("' ");
        if (current.equals(href)) {
            body.append("class='selected' aria-current='page'");
        }
        body.append("><span aria-hidden='true'>").append(icon).append("</span>").append(title);
        if (badge > 0) {
            body.append("<b class='nav-badge'>").append(badge).append("</b>");
        }
        body.append("</a>");
    }

    private boolean hidden(Workspace workspace, String id) {
        Workspace.TaskState state = workspace.states().get(id);
        return state != null && state.hidden(Instant.now());
    }

    private void heading(StringBuilder body, String eyebrow, String title, String subtitle) {
        body.append("<div class='page-heading'><div><p class='eyebrow'>").append(eyebrow)
                .append("</p><h1>").append(title).append("</h1><p>").append(subtitle).append("</p></div>")
                .append("<div class='heading-actions'><a class='button secondary' href='/api/recommendations'>View JSON</a>")
                .append("<a class='button secondary' href='/api/recommendations?download=1'>Export JSON</a></div></div>");
    }

    private void overview(StringBuilder body, SessionManager.Session session, Workspace workspace,
                          List<Recommendation> active, long hiddenCount, Map<String, String> query) {
        heading(body, "YOUR WORK, IN FOCUS", "Know what to work on next.", "A clear priority queue, with the reasoning behind every recommendation.");
        if (session.demo()) {
            body.append("<div class='demo-banner'><span>You're exploring the demo workspace. All activities below are sample data.</span><a href='/settings'>Connect GitHub</a></div>");
        }
        body.append("<section class='stats' aria-label='Workspace summary'>");
        stat(body, "Open pull requests", active.stream().filter(item -> item.activity().kind().equals("Pull request")).count(), "Awaiting your next move", "purple");
        stat(body, "Pending issues", active.stream().filter(item -> item.activity().kind().equals("Issue")).count(), "Across your repositories", "blue");
        stat(body, "Failing CI tasks", active.stream().filter(item -> item.activity().failed()).count(), "Builds that need attention", "red");
        stat(body, "Review requests", active.stream().filter(item -> item.activity().reviewRequested()).count(), "Help keep work moving", "amber");
        body.append("</section>");
        String search = query.getOrDefault("q", "");
        String repository = query.getOrDefault("repo", "");
        String type = query.getOrDefault("type", "");
        String priority = query.getOrDefault("priority", "");
        boolean hasFilters = !search.isEmpty() || !repository.isEmpty() || !type.isEmpty() || !priority.isEmpty();
        List<Recommendation> filtered = active.stream()
                .filter(item -> (item.activity().title() + " " + item.activity().repository()).toLowerCase(java.util.Locale.ROOT)
                        .contains(search.toLowerCase(java.util.Locale.ROOT)))
                .filter(item -> repository.isEmpty() || item.activity().repository().equals(repository))
                .filter(item -> type.isEmpty() || item.activity().kind().equals(type))
                .filter(item -> priority.isEmpty() || item.priority().equals(priority)).toList();
        Recommendation focus = hasFilters
                ? (filtered.isEmpty() ? null : filtered.getFirst())
                : (active.isEmpty() ? null : active.getFirst());
        if (focus != null) {
            body.append("<section class='focus-card'><div class='focus-copy'><p class='eyebrow'>")
                    .append(hasFilters ? "TOP MATCHING ACTION" : "RECOMMENDED NEXT ACTION").append("</p><h2>")
                    .append(escape(focus.activity().title())).append("</h2><p>").append(escape(focus.activity().repository()))
                    .append(" · ").append(age(focus.activity())).append(" old</p>");
            scoreStack(body, focus);
            body.append("<div class='signal-tags'>");
            focus.factors().stream().filter(factor -> factor.points() > 0).forEach(factor -> body.append("<span>")
                    .append(escape(factor.factor())).append(" +").append(factor.points()).append("</span>"));
            body.append("</div><a class='button' href='/task?id=").append(url(focus.activity().id())).append("'>See recommendation</a></div>")
                    .append("<div class='hero-score'><strong>").append(focus.score()).append("</strong><span>out of 100</span><b>")
                    .append(focus.priority()).append(" priority</b></div></section>");
        }
        body.append("<div class='section-heading'><div><h2>Your priority queue <span class='count'>").append(filtered.size())
                .append("</span></h2><p>Highest priority first. Expand any task to see its signals.</p></div><a class='text-link' href='/archive'>Handled tasks");
        if (hiddenCount > 0) {
            body.append(" (").append(hiddenCount).append(")");
        }
        body.append("</a></div>");
        if (!workspace.repositories().isEmpty()) {
            body.append("<div class='repo-switcher' role='navigation' aria-label='Repository switcher'>");
            repoPill(body, "", "All repositories", active.size(), repository.isEmpty(), search, type, priority);
            for (RepositorySnapshot repo : workspace.repositories()) {
                long count = active.stream().filter(item -> item.activity().repository().equals(repo.name())).count();
                repoPill(body, repo.name(), repo.name(), count, repo.name().equals(repository), search, type, priority);
            }
            body.append("</div>");
        }
        body.append("<form class='filters' method='get' action='/'><input aria-label='Search tasks' name='q' placeholder='Search tasks or repositories…' value='")
                .append(escape(search)).append("'>");
        select(body, "repo", "All repositories", workspace.repositories().stream().map(RepositorySnapshot::name).toList(), repository);
        select(body, "type", "All activity", List.of("Pull request", "Issue", "Failed build"), type);
        select(body, "priority", "All priorities", List.of("High", "Medium", "Low"), priority);
        body.append("<button class='secondary'>Apply</button>");
        if (hasFilters) {
            body.append("<a class='clear' href='/'>Clear</a>");
        }
        body.append("</form>");
        if (filtered.isEmpty()) {
            body.append("<div class='empty'><h3>Your queue is clear.</h3><p>Adjust your filters, restore a handled task, or sync a repository.</p><a class='button secondary' href='/repositories'>Manage repositories</a></div>");
        }
        for (Recommendation recommendation : filtered) {
            card(body, session, recommendation, false, true);
        }
    }

    private void repoPill(StringBuilder body, String repoValue, String label, long count, boolean selected,
                          String search, String type, String priority) {
        StringBuilder href = new StringBuilder("/?");
        if (!repoValue.isEmpty()) {
            href.append("repo=").append(url(repoValue)).append("&");
        }
        if (!search.isEmpty()) {
            href.append("q=").append(url(search)).append("&");
        }
        if (!type.isEmpty()) {
            href.append("type=").append(url(type)).append("&");
        }
        if (!priority.isEmpty()) {
            href.append("priority=").append(url(priority)).append("&");
        }
        String link = href.toString();
        if (link.endsWith("&") || link.endsWith("?")) {
            link = link.substring(0, link.length() - 1);
        }
        if (link.isEmpty()) {
            link = "/";
        }
        body.append("<a class='repo-pill").append(selected ? " selected" : "").append("'")
                .append(selected ? " aria-current='true'" : "").append(" href='").append(link).append("'>")
                .append(escape(label)).append("<span>").append(count).append("</span></a>");
    }

    private void stat(StringBuilder body, String title, long value, String caption, String color) {
        body.append("<div class='stat'><span class='stat-icon ").append(color).append("' aria-hidden='true'>")
                .append(color.equals("red") ? "!" : color.equals("purple") ? "⑂" : color.equals("blue") ? "○" : "◷")
                .append("</span><span class='stat-label'>").append(title).append("</span><strong>").append(value)
                .append("</strong><small>").append(caption).append("</small></div>");
    }

    private void select(StringBuilder body, String name, String label, List<String> options, String selected) {
        body.append("<select name='").append(name).append("' aria-label='").append(label).append("'><option value=''>")
                .append(label).append("</option>");
        for (String option : options) {
            body.append("<option value='").append(escape(option)).append("'").append(option.equals(selected) ? " selected" : "")
                    .append(">").append(escape(option)).append("</option>");
        }
        body.append("</select>");
    }

    private void card(StringBuilder body, SessionManager.Session session, Recommendation recommendation,
                      boolean handled, boolean showDetails) {
        Activity activity = recommendation.activity();
        body.append("<article class='task-card'><div class='task-row'><span class='task-icon' aria-hidden='true'>")
                .append(activity.failed() ? "!" : activity.kind().equals("Pull request") ? "⑂" : "○")
                .append("</span><div class='task-copy'><div class='task-meta'><span>").append(escape(activity.repository()))
                .append("</span><span>·</span><span>").append(age(activity)).append(" old</span>");
        if (activity.recentCommits() > 0) {
            body.append("<span>·</span><span>").append(activity.recentCommits()).append(" recent commits</span>");
        }
        body.append("</div><h3><a href='/task?id=").append(url(activity.id())).append("'>")
                .append(escape(activity.title())).append("</a></h3><div class='task-meta'><span>")
                .append(escape(activity.kind())).append("</span>");
        if (activity.failed()) {
            body.append("<span class='badge-chip red-text'>CI failing</span>");
        }
        if (activity.reviewRequested()) {
            body.append("<span class='badge-chip review-text'>Review requested</span>");
        }
        if (activity.critical()) {
            body.append("<span class='badge-chip critical-text'>Critical</span>");
        }
        body.append("</div>");
        scoreStack(body, recommendation);
        body.append("</div><div class='task-right'><span class='priority ")
                .append(recommendation.priority().toLowerCase(java.util.Locale.ROOT)).append("'>")
                .append(recommendation.priority()).append("</span><div class='task-score'><strong>")
                .append(recommendation.score()).append("</strong><span>/100</span></div></div></div>");
        if (showDetails) {
            body.append("<details><summary>Why this priority?</summary>");
            factors(body, recommendation);
            body.append("</details>");
        }
        body.append("<div class='task-actions'>");
        if (!activity.url().isBlank()) {
            body.append("<a class='button secondary small' target='_blank' rel='noopener noreferrer' href='")
                    .append(escape(activity.url())).append("'>Open on GitHub</a>");
        }
        if (handled) {
            action(body, session, activity.id(), "restore", "Restore to queue");
        } else {
            action(body, session, activity.id(), "done", "Mark handled");
            action(body, session, activity.id(), "snooze", "Snooze for 24h");
        }
        body.append("</div></article>");
    }

    private void scoreStack(StringBuilder body, Recommendation recommendation) {
        StringBuilder summary = new StringBuilder();
        recommendation.factors().stream().filter(factor -> factor.points() > 0).forEach(factor -> {
            if (!summary.isEmpty()) {
                summary.append(", ");
            }
            summary.append(factor.factor()).append(" +").append(factor.points());
        });
        body.append("<div class='score-stack' role='img' aria-label='Score breakdown: ")
                .append(summary.isEmpty() ? "0 points" : escape(summary.toString())).append("'>");
        recommendation.factors().stream().filter(factor -> factor.points() > 0).forEach(factor -> {
            int pct = Math.min(100, Math.max(0, factor.points()));
            body.append("<span class='stack-seg ").append(factorClass(factor.factor())).append(" w-")
                    .append(pct).append("' title='").append(escape(factor.factor())).append(": +")
                    .append(factor.points()).append(" / ").append(factor.maximum()).append("'></span>");
        });
        body.append("</div>");
    }

    private String factorClass(String factorName) {
        return switch (factorName) {
            case "CI failure" -> "seg-ci";
            case "Task age" -> "seg-age";
            case "Review requested" -> "seg-review";
            case "Repository activity" -> "seg-activity";
            case "Critical severity" -> "seg-severity";
            default -> "seg-other";
        };
    }

    private void action(StringBuilder body, SessionManager.Session session, String id, String action, String label) {
        body.append(form("/task/action", session)).append(hiddenInput("id", id)).append(hiddenInput("action", action))
                .append("<button class='text-button'>").append(label).append("</button></form>");
    }

    private void factors(StringBuilder body, Recommendation recommendation) {
        body.append("<div class='factor-grid'>");
        recommendation.factors().forEach(factor -> body.append("<div class='factor'><div><span class='factor-name'><i class='dot ")
                .append(factorClass(factor.factor())).append("' aria-hidden='true'></i>")
                .append(escape(factor.factor())).append("</span><strong>+").append(factor.points())
                .append(" / ").append(factor.maximum()).append("</strong></div><progress class='")
                .append(factorClass(factor.factor())).append("' aria-label='").append(escape(factor.factor()))
                .append("' value='").append(factor.points()).append("' max='").append(factor.maximum())
                .append("'></progress><p>").append(escape(factor.reason())).append("</p></div>"));
        body.append("</div><div class='factor-total'>Total contribution <strong>").append(recommendation.score())
                .append(" / 100</strong></div>");
    }

    private void repositories(StringBuilder body, SessionManager.Session session, Workspace workspace) {
        heading(body, "CONNECTED WORK", "Your repositories", "Sync activity and manage the repositories included in your queue.");
        if (session.demo()) {
            body.append("<div class='demo-banner'><span>Sample repositories are available for exploring the dashboard.</span><a href='/settings'>Connect GitHub for live sync</a></div>");
        } else {
            body.append(form("/repositories/sync", session)).append("<div class='connect-form'><label for='repo-name'>Add or refresh a repository</label><div><input id='repo-name' name='name' placeholder='owner/repository' required maxlength='200' pattern='[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+'><button>Sync repository</button></div><small>Sync reads GitHub activity. It can take a minute for larger repositories.</small></div></form>");
        }
        body.append("<div class='repository-grid'>");
        for (RepositorySnapshot repository : workspace.repositories()) {
            body.append("<article class='repository-card'><span class='repo-symbol' aria-hidden='true'>▤</span><h2>")
                    .append(escape(repository.name())).append("</h2><p>").append(repository.activities().size())
                    .append(" activities collected</p><p class='muted'>Last synced <time datetime='").append(repository.syncedAt())
                    .append("'>").append(escape(repository.syncedAt().toString())).append("</time></p><a class='button secondary small' href='/?repo=")
                    .append(url(repository.name())).append("'>View queue</a>");
            if (!session.demo()) {
                body.append(form("/repositories/sync", session)).append(hiddenInput("name", repository.name()))
                        .append("<button class='text-button'>Sync now</button></form>");
            }
            body.append(form("/repositories/remove", session)).append(hiddenInput("name", repository.name()))
                    .append("<button class='text-button danger'>Remove from workspace</button></form></article>");
        }
        body.append("</div>");
        if (workspace.repositories().isEmpty()) {
            body.append("<div class='empty'><h3>No repositories yet.</h3><p>Add a repository above to build your first priority queue.</p></div>");
        }
    }

    private void insights(StringBuilder body, List<Recommendation> active) {
        heading(body, "UNDERSTAND THE SIGNALS", "Every score has a reason.", "A deterministic weighted model makes recommendations easy to inspect and explain.");
        body.append("<div class='insights-grid'><section class='panel'><h2>Priority distribution</h2><p>Based on the active tasks in your workspace.</p>");
        for (String priority : List.of("High", "Medium", "Low")) {
            long count = active.stream().filter(item -> item.priority().equals(priority)).count();
            body.append("<div class='distribution'><div><span>").append(priority).append("</span><strong>").append(count)
                    .append(" tasks</strong></div><progress value='").append(count).append("' max='")
                    .append(Math.max(1, active.size())).append("' aria-label='").append(priority).append(" priority count'></progress></div>");
        }
        body.append("</section><section class='panel'><h2>How priorities are assigned</h2><div class='threshold'><span class='priority high'>High</span><strong>60–100</strong></div><div class='threshold'><span class='priority medium'>Medium</span><strong>30–59</strong></div><div class='threshold'><span class='priority low'>Low</span><strong>0–29</strong></div><p>Scores represent urgency signals. They are heuristic values, with no trained machine-learning model.</p></section></div>")
                .append("<section class='panel'><h2>The scoring model</h2><div class='table-wrap'><table><thead><tr><th>Factor</th><th>Maximum</th><th>Rule</th></tr></thead><tbody>")
                .append("<tr><td>CI failure</td><td>30</td><td>A failed latest workflow run attached to the task</td></tr>")
                .append("<tr><td>Task age</td><td>25</td><td>5 points per complete day since creation</td></tr>")
                .append("<tr><td>Review requested</td><td>15</td><td>An outstanding individual or team review request</td></tr>")
                .append("<tr><td>Repository activity</td><td>20</td><td>1 point per commit in the last 7 days</td></tr>")
                .append("<tr><td>Critical severity</td><td>10</td><td>A critical or priority:critical label</td></tr>")
                .append("</tbody></table></div><p>Every factor is bounded, and the displayed contributions add exactly to the final score. Tasks with equal scores use a stable ID ordering.</p></section>")
                .append("<section class='panel'><h2>Reading the results</h2><p>Recommendations cover repository activity and can include tasks owned by teammates. Review-request points indicate that a review is pending, without measuring the request's exact waiting time. CI inspection uses the latest run per workflow and branch within a 30-day window. Data reflects the last successful sync.</p></section>");
    }

    private void settings(StringBuilder body, SessionManager.Session session, String storage, boolean oauthConfigured) {
        heading(body, "YOUR WORKSPACE", "Settings & connections", "Manage your GitHub connection and local demonstration data.");
        body.append("<section class='panel'><div class='connection-heading'><span class='repo-symbol'>⑂</span><div><h2>GitHub</h2><p>")
                .append(session.demo() ? "Connect your account to sync repository activity." : "Connected as " + escape(session.login))
                .append("</p></div></div>");
        if (session.demo() && oauthConfigured) {
            body.append("<a class='button' href='/auth/github'>Connect with GitHub</a>");
        } else if (session.demo()) {
            body.append("<div class='notice'>GitHub login needs this project's OAuth application credentials.</div><ol class='setup-list'><li>Create a GitHub OAuth app in your GitHub developer settings.</li><li>Use <code>http://localhost:8080</code> as the homepage and <code>http://localhost:8080/auth/callback</code> as the callback for this launcher.</li><li>Set <code>GITHUB_CLIENT_ID</code> and <code>GITHUB_CLIENT_SECRET</code> in your local environment, then restart DevPulse.</li></ol>");
        } else {
            body.append(form("/auth/logout", session)).append("<button class='secondary'>Disconnect this session</button></form><p class='muted'>Your saved snapshots remain available when you reconnect.</p>");
        }
        body.append("</section><section class='panel'><h2>Storage</h2><p>").append(escape(storage))
                .append("</p><p>Task states and repository snapshots are saved between restarts. OAuth tokens remain in server memory and expire with your local session.</p></section>");
        if (session.demo()) {
            body.append("<section class='panel'><h2>Sample workspace</h2><p>Reset the nine sample activities and restore their original task states.</p>")
                    .append(form("/demo/reset", session)).append("<button class='secondary'>Reset demo data</button></form></section>");
        }
    }

    private void archive(StringBuilder body, SessionManager.Session session, Workspace workspace, List<Recommendation> all) {
        heading(body, "SPACE TO FOCUS", "Handled & snoozed", "Restore a task whenever it needs your attention again. Snoozes expire after 24 hours.");
        List<Recommendation> hidden = all.stream().filter(item -> hidden(workspace, item.activity().id())).toList();
        if (hidden.isEmpty()) {
            body.append("<div class='empty'><h3>No handled tasks yet.</h3><p>Mark a task handled or snooze it from your priority queue.</p><a class='button secondary' href='/'>View priority queue</a></div>");
        }
        for (Recommendation item : hidden) {
            Workspace.TaskState state = workspace.states().get(item.activity().id());
            body.append("<p class='archive-label'>").append(state.status().equals("done") ? "Handled in DevPulse" : "Snoozed until " + state.until()).append("</p>");
            card(body, session, item, true, true);
        }
    }

    private void task(StringBuilder body, SessionManager.Session session, Workspace workspace,
                      List<Recommendation> all, String id) {
        Recommendation recommendation = all.stream().filter(item -> item.activity().id().equals(id)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Task not found in this workspace."));
        body.append("<a class='back-link' href='/'>← Back to priority queue</a>");
        heading(body, "RECOMMENDATION DETAILS", "Understand your next action.", "Inspect the evidence, then decide how to handle the task.");
        Workspace.TaskState state = workspace.states().get(id);
        boolean isHidden = state != null && state.hidden(Instant.now());
        if (isHidden) {
            body.append("<div class='notice warning' role='status'>")
                    .append(state.status().equals("done") ? "Handled in DevPulse · Restore below to return to your queue."
                            : "Snoozed until " + escape(state.until().toString()) + " · Restore below to return to your queue.")
                    .append("</div>");
        }
        card(body, session, recommendation, isHidden, false);
        body.append("<section class='panel'><h2>Score breakdown</h2>");
        factors(body, recommendation);
        body.append("<p class='muted'>Marking a task handled changes your DevPulse queue. GitHub remains the source of the actual issue or pull-request status.</p></section>");
    }

    public static String form(String action, SessionManager.Session session) {
        return "<form action='" + action + "' method='post'>" + hiddenInput("csrf", session.csrf);
    }

    public static String hiddenInput(String name, String value) {
        return "<input type='hidden' name='" + name + "' value='" + escape(value) + "'>";
    }

    public static String escape(String value) {
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&#39;");
    }

    public static String url(String value) {
        return GitHubGateway.encode(value);
    }

    private String age(Activity activity) {
        long hours = Math.max(0, Duration.between(activity.createdAt(), Instant.now()).toHours());
        return hours >= 24 ? (hours / 24) + "d" : hours + "h";
    }
}
