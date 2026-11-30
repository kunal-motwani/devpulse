package com.devpulse.local;

import com.devpulse.domain.Activity;
import com.devpulse.workspace.RepositorySnapshot;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

public final class GitHubGateway {
    private static final String API = "https://api.github.com";
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NEVER).build();
    private final Map<String, Instant> rateLimitedUntil = new ConcurrentHashMap<>();

    public String exchangeCode(String code, String clientId, String secret, String redirect) {
        String form = "client_id=" + encode(clientId) + "&client_secret=" + encode(secret)
                + "&code=" + encode(code) + "&redirect_uri=" + encode(redirect);
        HttpRequest request = HttpRequest.newBuilder(URI.create("https://github.com/login/oauth/access_token"))
                .timeout(Duration.ofSeconds(20)).header("Accept", "application/json")
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form)).build();
        Map<String, Object> result = Json.object(Json.parse(send(request).body()));
        String token = Json.text(result, "access_token");
        if (token.isBlank()) {
            throw new GitHubException(401, "GitHub did not authorize this login. Please try connecting again.");
        }
        return token;
    }

    public Map<String, Object> user(String token) {
        return Json.object(get("/user", token));
    }

    private HttpResponse<String> send(HttpRequest request) {
        try {
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.body().length() > 16 * 1024 * 1024) {
                throw new GitHubException(502, "GitHub response exceeded the supported size.");
            }
            return response;
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new GitHubException(503, "GitHub request was interrupted. Please retry.");
        } catch (IOException exception) {
            throw new GitHubException(502, "GitHub is unreachable. Check your internet connection and retry.");
        }
    }

    private Object get(String path, String token) {
        Instant blocked = rateLimitedUntil.get(token);
        if (blocked != null && blocked.isAfter(Instant.now())) {
            throw new GitHubException(429, "GitHub rate limit reached. Retry after " + blocked + ".");
        }
        HttpRequest request = HttpRequest.newBuilder(URI.create(API + path))
                .timeout(Duration.ofSeconds(25)).header("Authorization", "Bearer " + token)
                .header("Accept", "application/vnd.github+json").header("X-GitHub-Api-Version", "2022-11-28")
                .header("User-Agent", "DevPulse-Academic-Project").build();
        HttpResponse<String> response = send(request);
        if (response.statusCode() == 429 || (response.statusCode() == 403
                && (response.headers().firstValue("x-ratelimit-remaining").orElse("1").equals("0")
                || response.headers().firstValue("retry-after").isPresent()))) {
            long seconds = parseLong(response.headers().firstValue("retry-after").orElse("60"), 60);
            long reset = parseLong(response.headers().firstValue("x-ratelimit-reset").orElse("0"), 0);
            Instant until = Instant.ofEpochSecond(Math.max(Instant.now().getEpochSecond() + seconds, reset));
            rateLimitedUntil.put(token, until);
            throw new GitHubException(429, "GitHub rate limit reached. Retry after " + until + ".");
        }
        if (response.statusCode() == 401) {
            throw new GitHubException(401, "GitHub authorization has expired. Disconnect and reconnect your account.");
        }
        if (response.statusCode() == 403 || response.statusCode() == 404) {
            throw new GitHubException(403, "GitHub denied access. Check the repository name and your account permissions.");
        }
        if (response.statusCode() >= 300) {
            throw new GitHubException(502, "GitHub returned HTTP " + response.statusCode() + ". Your saved data is retained.");
        }
        return Json.parse(response.body());
    }

    private long parseLong(String value, long fallback) {
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException exception) {
            return fallback;
        }
    }

    private List<Object> pages(String path, String token, String container, List<String> warnings) {
        List<Object> results = new ArrayList<>();
        for (int page = 1; page <= 10; page++) {
            Object data = get(path + (path.contains("?") ? "&" : "?") + "per_page=100&page=" + page, token);
            List<Object> items = Json.array(container.isEmpty() ? data : Json.object(data).get(container));
            results.addAll(items);
            if (items.size() < 100) {
                return results;
            }
        }
        warnings.add("A retrieval limit of 1,000 records was reached. This snapshot may be incomplete.");
        return results;
    }

    public RepositorySnapshot sync(String name, String token) {
        if (!name.matches("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+")) {
            throw new IllegalArgumentException("Enter the repository as owner/name.");
        }
        Map<String, Object> metadata = Json.object(get("/repos/" + name, token));
        String canonical = Json.text(metadata, "full_name");
        String base = "/repos/" + canonical;
        List<String> warnings = new ArrayList<>();
        List<Object> issues = pages(base + "/issues?state=open", token, "", warnings);
        List<Object> pulls = pages(base + "/pulls?state=open", token, "", warnings);
        List<Object> commits = pages(base + "/commits?since=" + Instant.now().minus(7, ChronoUnit.DAYS), token, "", warnings);
        List<Object> runs;
        try {
            runs = pages(base + "/actions/runs?created=%3E%3D" + Instant.now().minus(30, ChronoUnit.DAYS)
                    .toString().substring(0, 10), token, "workflow_runs", warnings);
        } catch (GitHubException exception) {
            if (exception.status() != 403) {
                throw exception;
            }
            runs = List.of();
            warnings.add("Workflow data is unavailable for this repository. CI factors are unknown and scored as zero.");
        }
        Map<String, Map<String, Object>> latestRuns = new HashMap<>();
        for (Object item : runs) {
            Map<String, Object> run = Json.object(item);
            String key = Json.text(run, "workflow_id") + ":" + Json.text(run, "head_branch");
            Map<String, Object> previous = latestRuns.get(key);
            if (previous == null || Json.text(run, "created_at").compareTo(Json.text(previous, "created_at")) > 0) {
                latestRuns.put(key, run);
            }
        }
        Map<String, Map<String, Object>> pullByNumber = new HashMap<>();
        for (Object item : pulls) {
            Map<String, Object> pull = Json.object(item);
            pullByNumber.put(Json.text(pull, "number"), pull);
        }
        Set<String> linkedRuns = new HashSet<>();
        List<Activity> activities = new ArrayList<>();
        for (Object item : issues) {
            Map<String, Object> issue = Json.object(item);
            Map<String, Object> pull = pullByNumber.get(Json.text(issue, "number"));
            boolean isPull = issue.containsKey("pull_request");
            boolean review = pull != null && (!Json.array(pull.getOrDefault("requested_reviewers", List.of())).isEmpty()
                    || !Json.array(pull.getOrDefault("requested_teams", List.of())).isEmpty());
            boolean failed = false;
            if (pull != null) {
                String sha = Json.text(Json.object(pull.get("head")), "sha");
                for (Map<String, Object> run : latestRuns.values()) {
                    if (sha.equals(Json.text(run, "head_sha")) && Json.text(run, "conclusion").equals("failure")) {
                        failed = true;
                        linkedRuns.add(Json.text(run, "id"));
                    }
                }
            }
            boolean critical = Json.array(issue.getOrDefault("labels", List.of())).stream()
                    .map(label -> Json.text(Json.object(label), "name").toLowerCase(java.util.Locale.ROOT))
                    .anyMatch(label -> label.equals("critical") || label.equals("priority:critical"));
            activities.add(new Activity(canonical + ":issue:" + Json.text(issue, "id"), canonical,
                    Json.text(issue, "title"), isPull ? "Pull request" : "Issue",
                    Instant.parse(Json.text(issue, "created_at")), failed, review, critical,
                    commits.size(), Json.text(issue, "html_url")));
        }
        for (Map<String, Object> run : latestRuns.values()) {
            if (Json.text(run, "conclusion").equals("failure") && !linkedRuns.contains(Json.text(run, "id"))) {
                activities.add(new Activity(canonical + ":run:" + Json.text(run, "id"), canonical,
                        "Fix " + Json.text(run, "name") + " on " + Json.text(run, "head_branch"), "Failed build",
                        Instant.parse(Json.text(run, "created_at")), true, false, false,
                        commits.size(), Json.text(run, "html_url")));
            }
        }
        return new RepositorySnapshot(canonical, Instant.now(), activities, warnings);
    }

    public static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
