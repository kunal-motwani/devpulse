package com.devpulse.github;

import com.devpulse.domain.Activity;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

@Component
public class GitHubClient {
    private static final Logger LOG = LoggerFactory.getLogger(GitHubClient.class);
    private final RestClient client;

    public GitHubClient() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(8000);
        factory.setReadTimeout(15000);
        client = RestClient.builder()
                .baseUrl("https://api.github.com")
                .requestFactory(factory)
                .defaultHeader(HttpHeaders.ACCEPT, "application/vnd.github+json")
                .defaultHeader(HttpHeaders.USER_AGENT, "DevPulse-Application/1.0 (Java 21)")
                .defaultHeader("X-GitHub-Api-Version", "2022-11-28")
                .build();
    }

    public static String normalizeRepositoryName(String input) {
        if (input == null) return "";
        String trimmed = input.trim();
        // Remove protocol and domain if present
        if (trimmed.startsWith("https://github.com/")) {
            trimmed = trimmed.substring("https://github.com/".length());
        } else if (trimmed.startsWith("http://github.com/")) {
            trimmed = trimmed.substring("http://github.com/".length());
        } else if (trimmed.startsWith("github.com/")) {
            trimmed = trimmed.substring("github.com/".length());
        }
        // Remove trailing query or fragment
        int qIdx = trimmed.indexOf('?');
        if (qIdx >= 0) {
            trimmed = trimmed.substring(0, qIdx);
        }
        int hashIdx = trimmed.indexOf('#');
        if (hashIdx >= 0) {
            trimmed = trimmed.substring(0, hashIdx);
        }
        if (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        if (trimmed.endsWith(".git")) {
            trimmed = trimmed.substring(0, trimmed.length() - 4);
        }
        return trimmed.trim();
    }

    public void verifyRepositoryExists(String repository, String token) {
        try {
            var request = client.get().uri("/repos/" + repository);
            if (token != null && !token.isBlank()) {
                request.headers(headers -> headers.setBearerAuth(token.trim()));
            }
            request.retrieve().toBodilessEntity();
        } catch (RestClientResponseException ex) {
            int code = ex.getStatusCode().value();
            if (code == 404) {
                throw new IllegalArgumentException("Repository '" + repository + "' was not found on GitHub. Please check the spelling (owner/repo), or connect a GitHub Token if it is a private repository.");
            } else if (code == 401) {
                throw new IllegalArgumentException("GitHub authentication failed (401 Unauthorized). Your token may be expired or invalid.");
            } else if (code == 403) {
                String body = ex.getResponseBodyAsString();
                if (body != null && body.toLowerCase().contains("rate limit")) {
                    throw new IllegalArgumentException("GitHub API rate limit exceeded for unauthenticated requests (60/hr). Connect a Personal Access Token in DevPulse to increase your limit to 5,000 requests/hour.");
                }
                throw new IllegalArgumentException("Access to repository '" + repository + "' was denied (403 Forbidden). Connect a token with repo access if this is private.");
            }
            throw new IllegalArgumentException("GitHub API returned HTTP " + code + ": " + ex.getStatusText());
        } catch (Exception ex) {
            throw new IllegalArgumentException("Could not connect to GitHub API: " + ex.getMessage(), ex);
        }
    }

    public GitHubUser getUser(String token) {
        if (token == null || token.isBlank()) {
            throw new IllegalArgumentException("Token cannot be blank.");
        }
        try {
            ResponseEntity<JsonNode> response = client.get()
                    .uri("/user")
                    .headers(headers -> headers.setBearerAuth(token.trim()))
                    .retrieve()
                    .toEntity(JsonNode.class);

            JsonNode body = response.getBody();
            if (body == null) {
                throw new IllegalArgumentException("GitHub returned empty user profile.");
            }

            int remaining = parseHeaderInt(response.getHeaders().getFirst("x-ratelimit-remaining"), 5000);
            long reset = parseHeaderLong(response.getHeaders().getFirst("x-ratelimit-reset"), Instant.now().plusSeconds(3600).getEpochSecond());

            return new GitHubUser(
                    body.path("login").asText("github-user"),
                    body.path("name").asText(body.path("login").asText("Developer")),
                    body.path("avatar_url").asText("https://github.githubassets.com/images/modules/logos_page/GitHub-Mark.png"),
                    body.path("public_repos").asInt(0),
                    remaining,
                    reset
            );
        } catch (RestClientResponseException ex) {
            LOG.warn("GitHub user verification failed with status {}: {}", ex.getStatusCode(), ex.getStatusText());
            if (ex.getStatusCode().value() == 401) {
                throw new IllegalArgumentException("Invalid GitHub token. Please verify your token has 'repo' or 'public_repo' scope.");
            }
            throw new IllegalArgumentException("GitHub API error (" + ex.getStatusCode().value() + "): " + ex.getStatusText());
        }
    }

    public List<RepositoryInfo> listRepositories(String token) {
        if (token == null || token.isBlank()) {
            return List.of();
        }
        try {
            JsonNode repos = client.get()
                    .uri("/user/repos?per_page=100&sort=updated&affiliation=owner,collaborator,organization_member")
                    .headers(headers -> headers.setBearerAuth(token.trim()))
                    .retrieve()
                    .body(JsonNode.class);

            List<RepositoryInfo> list = new ArrayList<>();
            if (repos != null && repos.isArray()) {
                for (JsonNode repo : repos) {
                    Instant updated = Instant.now();
                    try {
                        String updatedStr = repo.path("updated_at").asText();
                        if (!updatedStr.isEmpty()) {
                            updated = Instant.parse(updatedStr);
                        }
                    } catch (Exception ignored) {
                    }

                    list.add(new RepositoryInfo(
                            repo.path("full_name").asText(),
                            repo.path("name").asText(),
                            repo.path("description").asText(""),
                            repo.path("private").asBoolean(false),
                            repo.path("open_issues_count").asInt(0),
                            repo.path("default_branch").asText("main"),
                            updated
                    ));
                }
            }
            return List.copyOf(list);
        } catch (Exception ex) {
            LOG.warn("Could not list user repositories: {}", ex.getMessage());
            return List.of();
        }
    }

    public Snapshot fetch(String repositoryInput, String token) {
        String repository = normalizeRepositoryName(repositoryInput);
        if (!repository.matches("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+")) {
            throw new IllegalArgumentException("Enter a repository as 'owner/name' (e.g. facebook/react) or full GitHub URL.");
        }
        
        // Check if repository exists and is accessible
        verifyRepositoryExists(repository, token);

        String base = "/repos/" + repository;

        // 1. Fetch open issues
        JsonNode issues = safeGet(base + "/issues?state=open&per_page=100", token);

        // 2. Batch fetch open PRs to avoid N+1 requests
        JsonNode pulls = safeGet(base + "/pulls?state=open&per_page=100", token);
        Map<Integer, Boolean> prReviewMap = new HashMap<>();
        if (pulls != null && pulls.isArray()) {
            for (JsonNode pull : pulls) {
                int number = pull.path("number").asInt();
                boolean hasReviewers = !pull.path("requested_reviewers").isEmpty()
                        || !pull.path("requested_teams").isEmpty();
                prReviewMap.put(number, hasReviewers);
            }
        }

        // 3. Fetch recent commits (last 7 days)
        JsonNode commits = safeGet(base + "/commits?per_page=100&since="
                + Instant.now().minus(7, ChronoUnit.DAYS), token);
        int commitCount = (commits != null && commits.isArray()) ? commits.size() : 0;

        // 4. Fetch recent workflow runs
        JsonNode runs = safeGet(base + "/actions/runs?per_page=50", token);

        List<Activity> activities = new ArrayList<>();

        if (issues != null && issues.isArray()) {
            for (JsonNode issue : issues) {
                boolean pullRequest = issue.has("pull_request");
                int number = issue.path("number").asInt();
                boolean review = pullRequest && prReviewMap.getOrDefault(number, false);

                boolean critical = false;
                for (JsonNode label : issue.path("labels")) {
                    String name = label.path("name").asText();
                    if (name.equalsIgnoreCase("critical")
                            || name.equalsIgnoreCase("priority:critical")
                            || name.equalsIgnoreCase("p0")
                            || name.equalsIgnoreCase("bug:critical")) {
                        critical = true;
                    }
                }

                Instant createdAt = Instant.now();
                try {
                    createdAt = Instant.parse(issue.path("created_at").asText());
                } catch (Exception ignored) {
                }

                activities.add(new Activity(
                        repository + ":issue:" + issue.path("id").asText(),
                        repository,
                        issue.path("title").asText("Untitled Issue"),
                        pullRequest ? "Pull request" : "Issue",
                        createdAt,
                        false,
                        review,
                        critical,
                        commitCount,
                        issue.path("html_url").asText("")
                ));
            }
        }

        // Deduplicate failed workflow runs by workflow name
        Set<String> seenFailedWorkflows = new HashSet<>();
        if (runs != null && runs.has("workflow_runs")) {
            for (JsonNode run : runs.path("workflow_runs")) {
                if ("failure".equals(run.path("conclusion").asText())) {
                    String workflowName = run.path("name").asText("CI Workflow");
                    if (seenFailedWorkflows.add(workflowName)) {
                        Instant createdAt = Instant.now();
                        try {
                            createdAt = Instant.parse(run.path("created_at").asText());
                        } catch (Exception ignored) {
                        }

                        activities.add(new Activity(
                                repository + ":run:" + run.path("id").asText(),
                                repository,
                                "Fix " + workflowName + " failure",
                                "Failed build",
                                createdAt,
                                true,
                                false,
                                false,
                                commitCount,
                                run.path("html_url").asText("")
                        ));
                    }
                }
            }
        }

        boolean incomplete = (issues != null && issues.size() == 100)
                || (runs != null && runs.path("total_count").asInt(0) > 50);

        return new Snapshot(List.copyOf(activities), incomplete);
    }

    private JsonNode safeGet(String path, String token) {
        try {
            var request = client.get().uri(path);
            if (token != null && !token.isBlank()) {
                request.headers(headers -> headers.setBearerAuth(token.trim()));
            }
            return request.retrieve().body(JsonNode.class);
        } catch (Exception ex) {
            LOG.warn("Non-fatal retrieval warning for {}: {}", path, ex.getMessage());
            return null;
        }
    }

    private static int parseHeaderInt(String value, int defaultValue) {
        if (value == null || value.isBlank()) return defaultValue;
        try { return Integer.parseInt(value.trim()); } catch (Exception e) { return defaultValue; }
    }

    private static long parseHeaderLong(String value, long defaultValue) {
        if (value == null || value.isBlank()) return defaultValue;
        try { return Long.parseLong(value.trim()); } catch (Exception e) { return defaultValue; }
    }

    public record GitHubUser(
            String login,
            String name,
            String avatarUrl,
            int publicRepos,
            int remainingRateLimit,
            long rateLimitResetEpochSeconds
    ) {}

    public record RepositoryInfo(
            String fullName,
            String name,
            String description,
            boolean isPrivate,
            int openIssuesCount,
            String defaultBranch,
            Instant updatedAt
    ) {}

    public record Snapshot(List<Activity> activities, boolean incomplete) {}
}
