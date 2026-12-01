package com.devpulse.web;

import com.devpulse.domain.Activity;
import com.devpulse.github.GitHubClient;
import com.devpulse.scoring.RecommendationEngine;
import com.devpulse.storage.SnapshotRepository;
import com.devpulse.sync.SyncService;
import jakarta.servlet.http.HttpSession;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientService;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
public class DashboardController {
    private static final Logger LOG = LoggerFactory.getLogger(DashboardController.class);
    private static final String SESSION_TOKEN = "DEVPULSE_GITHUB_TOKEN";
    private static final String SESSION_USER = "DEVPULSE_GITHUB_USER";

    private final RecommendationEngine engine;
    private final SnapshotRepository repository;
    private final GitHubClient github;
    private final SyncService syncService;
    private final boolean oauthEnabled;
    private final boolean webhookSecretConfigured;
    private final ObjectProvider<OAuth2AuthorizedClientService> clientServiceProvider;

    public DashboardController(RecommendationEngine engine,
                               SnapshotRepository repository,
                               GitHubClient github,
                               SyncService syncService,
                               Environment environment,
                               ObjectProvider<OAuth2AuthorizedClientService> clientServiceProvider,
                               @Value("${devpulse.webhook.secret:}") String webhookSecret) {
        this.engine = engine;
        this.repository = repository;
        this.github = github;
        this.syncService = syncService;
        this.oauthEnabled = environment.acceptsProfiles(Profiles.of("github"));
        this.webhookSecretConfigured = webhookSecret != null && !webhookSecret.isBlank();
        this.clientServiceProvider = clientServiceProvider;
    }

    private UserSession resolveSession(OAuth2User oauthUser, HttpSession session) {
        // 1. Check OAuth user
        if (oauthUser != null) {
            String token = null;
            OAuth2AuthorizedClientService service = clientServiceProvider.getIfAvailable();
            if (service != null) {
                OAuth2AuthorizedClient client = service.loadAuthorizedClient("github", oauthUser.getName());
                if (client != null && client.getAccessToken() != null) {
                    token = client.getAccessToken().getTokenValue();
                }
            }
            String login = oauthUser.getAttribute("login") != null ? oauthUser.getAttribute("login").toString() : "github-user";
            String avatar = oauthUser.getAttribute("avatar_url") != null ? oauthUser.getAttribute("avatar_url").toString() : "";
            String name = oauthUser.getAttribute("name") != null ? oauthUser.getAttribute("name").toString() : login;
            String owner = "github:" + (oauthUser.getAttribute("id") != null ? oauthUser.getAttribute("id").toString() : login);
            if (token != null) {
                syncService.registerOwnerToken(owner, token);
            }
            return new UserSession(owner, login, name, avatar, token, "OAuth2 App", true);
        }

        // 2. Check Session PAT
        if (session != null) {
            String token = (String) session.getAttribute(SESSION_TOKEN);
            GitHubClient.GitHubUser user = (GitHubClient.GitHubUser) session.getAttribute(SESSION_USER);
            if (token != null && user != null) {
                return new UserSession("pat:" + user.login(), user.login(), user.name(), user.avatarUrl(), token, "Personal Access Token", false);
            }
        }

        // 3. Fallback to Demo session
        return new UserSession("demo", "Demo Developer", "Demo Workspace", "", null, "Sample Data", false);
    }

    private List<Activity> getDemoActivities() {
        Instant now = Instant.now();
        return List.of(
                new Activity("demo-1", "devpulse/payment-api", "Fix payment webhook pipeline failure", "Failed build",
                        now.minus(4, ChronoUnit.HOURS), true, false, true, 24, "https://github.com/octocat/Hello-World/actions"),
                new Activity("demo-2", "devpulse/auth-service", "Review OAuth2 refresh token rotation PR #84", "Pull request",
                        now.minus(18, ChronoUnit.HOURS), false, true, true, 19, "https://github.com/octocat/Hello-World/pull/84"),
                new Activity("demo-3", "devpulse/web-dashboard", "Critical: Memory leak on WebSocket disconnect #142", "Issue",
                        now.minus(2, ChronoUnit.DAYS), false, false, true, 12, "https://github.com/octocat/Hello-World/issues/142"),
                new Activity("demo-4", "devpulse/core-sdk", "Review Java 21 virtual threads executor PR #53", "Pull request",
                        now.minus(3, ChronoUnit.DAYS), false, true, false, 8, "https://github.com/octocat/Hello-World/pull/53"),
                new Activity("demo-5", "devpulse/ci-runner", "Fix Docker alpine build cache failure", "Failed build",
                        now.minus(5, ChronoUnit.DAYS), true, false, false, 15, "https://github.com/octocat/Hello-World/actions"),
                new Activity("demo-6", "devpulse/docs", "Update API authentication tutorial", "Issue",
                        now.minus(6, ChronoUnit.DAYS), false, false, false, 3, "https://github.com/octocat/Hello-World/issues/12")
        );
    }

    private List<Activity> loadActivities(UserSession userSession) {
        if (userSession.isDemo()) {
            List<Activity> persisted = repository.findByOwner("demo");
            if (persisted.isEmpty()) {
                return getDemoActivities();
            }
            return persisted;
        }
        return repository.findByOwner(userSession.ownerId());
    }

    @GetMapping("/")
    public String dashboard(@AuthenticationPrincipal OAuth2User oauthUser,
                            HttpSession session,
                            @RequestParam(defaultValue = "") String query,
                            @RequestParam(defaultValue = "") String repo,
                            @RequestParam(defaultValue = "") String type,
                            @RequestParam(defaultValue = "") String priority,
                            @RequestParam(defaultValue = "queue") String tab,
                            Model model) {

        UserSession userSession = resolveSession(oauthUser, session);
        Instant now = Instant.now();

        // Load activities and task states
        List<Activity> allActivities = loadActivities(userSession);
        Map<String, SnapshotRepository.TaskStateRecord> taskStates = repository.getTaskStates(userSession.ownerId());

        // Separate active vs handled/snoozed
        List<Activity> activeActivities = new ArrayList<>();
        List<Activity> handledActivities = new ArrayList<>();

        for (Activity act : allActivities) {
            SnapshotRepository.TaskStateRecord state = taskStates.get(act.id());
            if (state != null && state.isDone()) {
                handledActivities.add(act);
            } else if (state != null && state.isSnoozed(now)) {
                handledActivities.add(act);
            } else {
                activeActivities.add(act);
            }
        }

        // Rank with recommendation engine
        List<RecommendationEngine.Recommendation> allRanked = engine.rank(activeActivities, now);
        List<RecommendationEngine.Recommendation> handledRanked = engine.rank(handledActivities, now);

        // Apply filters
        List<RecommendationEngine.Recommendation> filtered = allRanked.stream()
                .filter(item -> {
                    if (!query.isBlank()) {
                        String text = (item.activity().title() + " " + item.activity().repository()).toLowerCase(Locale.ROOT);
                        if (!text.contains(query.toLowerCase(Locale.ROOT))) return false;
                    }
                    if (!repo.isBlank() && !item.activity().repository().equalsIgnoreCase(repo)) {
                        return false;
                    }
                    if (!type.isBlank() && !item.activity().kind().equalsIgnoreCase(type)) {
                        return false;
                    }
                    if (!priority.isBlank() && !item.priority().equalsIgnoreCase(priority)) {
                        return false;
                    }
                    return true;
                })
                .toList();

        // Repositories for filter dropdown (both persisted and active)
        List<String> persistedRepos = repository.listRepositoriesByOwner(userSession.ownerId());
        List<String> userRepos = new ArrayList<>(persistedRepos);
        for (Activity act : allActivities) {
            if (!userRepos.contains(act.repository())) {
                userRepos.add(act.repository());
            }
        }
        userRepos.sort(String::compareToIgnoreCase);

        // Calculate summary metrics
        long highCount = allRanked.stream().filter(r -> "High".equalsIgnoreCase(r.priority())).count();
        long ciFailCount = allRanked.stream().filter(r -> r.activity().failed()).count();
        long reviewCount = allRanked.stream().filter(r -> r.activity().reviewRequested()).count();
        long criticalCount = allRanked.stream().filter(r -> r.activity().critical()).count();
        int averageScore = allRanked.isEmpty() ? 0 : (int) Math.round(allRanked.stream().mapToInt(RecommendationEngine.Recommendation::score).average().orElse(0));

        // If user has token, list accessible repos for 1-click sync
        List<GitHubClient.RepositoryInfo> accessibleRepos = List.of();
        if (userSession.token() != null) {
            accessibleRepos = github.listRepositories(userSession.token());
        }

        model.addAttribute("userSession", userSession);
        model.addAttribute("recommendations", filtered);
        model.addAttribute("handledList", handledRanked);
        model.addAttribute("activeCount", allRanked.size());
        model.addAttribute("handledCount", handledRanked.size());
        model.addAttribute("highCount", highCount);
        model.addAttribute("ciFailCount", ciFailCount);
        model.addAttribute("reviewCount", reviewCount);
        model.addAttribute("criticalCount", criticalCount);
        model.addAttribute("averageScore", averageScore);
        model.addAttribute("userRepos", userRepos);
        model.addAttribute("accessibleRepos", accessibleRepos);
        model.addAttribute("query", query);
        model.addAttribute("selectedRepo", repo);
        model.addAttribute("selectedType", type);
        model.addAttribute("selectedPriority", priority);
        model.addAttribute("currentTab", tab);
        model.addAttribute("oauthEnabled", oauthEnabled);
        model.addAttribute("autoSyncEnabled", syncService.isAutoSyncEnabled());
        model.addAttribute("autoSyncIntervalMin", Math.max(1L, syncService.getIntervalMs() / 60_000L));
        model.addAttribute("lastAutoSyncAt", syncService.getLastAutoSyncAt() != null ? syncService.getLastAutoSyncAt().toString() : "Pending");
        model.addAttribute("lastAutoSyncSummary", syncService.getLastAutoSyncSummary());
        model.addAttribute("webhookSecretConfigured", webhookSecretConfigured);
        model.addAttribute("totalWebhookDeliveries", syncService.getTotalWebhookDeliveries());
        model.addAttribute("syncEvents", syncService.getRecentEvents(20));

        return "dashboard";
    }

    @PostMapping("/connect-token")
    public String connectToken(@RequestParam("token") String rawToken,
                               @AuthenticationPrincipal OAuth2User oauthUser,
                               HttpSession session,
                               RedirectAttributes redirect) {
        String token = rawToken != null ? rawToken.trim() : "";
        if (token.isBlank()) {
            redirect.addFlashAttribute("error", "Please provide a valid GitHub Personal Access Token or repository name.");
            return "redirect:/";
        }

        // Smart detection: Did the user paste a repository URL or owner/repo instead of a token?
        if (token.startsWith("http://") || token.startsWith("https://")
                || (token.contains("/") && !token.startsWith("ghp_") && !token.startsWith("github_pat_"))) {
            String repoCandidate = GitHubClient.normalizeRepositoryName(token);
            if (repoCandidate.matches("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+")) {
                LOG.info("Detected repository name in token box ('{}'). Syncing as public repository.", repoCandidate);
                return sync(repoCandidate, oauthUser, session, redirect);
            }
        }

        try {
            GitHubClient.GitHubUser user = github.getUser(token);
            session.setAttribute(SESSION_TOKEN, token);
            session.setAttribute(SESSION_USER, user);
            syncService.registerOwnerToken("pat:" + user.login(), token);
            LOG.info("User {} connected via Personal Access Token ({} remaining API requests)", user.login(), user.remainingRateLimit());
            redirect.addFlashAttribute("notice", "Connected as " + user.login() + "! Ready to sync your repositories.");
        } catch (Exception ex) {
            LOG.warn("Failed to connect GitHub token: {}", ex.getMessage());
            redirect.addFlashAttribute("error", "GitHub Token Error: " + ex.getMessage());
        }
        return "redirect:/";
    }

    @PostMapping("/disconnect")
    public String disconnect(@AuthenticationPrincipal OAuth2User oauthUser, HttpSession session, RedirectAttributes redirect) {
        UserSession current = resolveSession(oauthUser, session);
        syncService.removeOwnerToken(current.ownerId());
        if (session != null) {
            session.invalidate();
        }
        redirect.addFlashAttribute("notice", "Disconnected from GitHub. You are now in demo mode.");
        return "redirect:/";
    }

    @PostMapping("/reset-demo")
    public String resetDemo(HttpSession session, RedirectAttributes redirect) {
        repository.clearOwner("demo");
        redirect.addFlashAttribute("notice", "Workspace reset to default sample data.");
        return "redirect:/";
    }

    @PostMapping("/sync")
    public String sync(@RequestParam("name") String rawName,
                       @AuthenticationPrincipal OAuth2User oauthUser,
                       HttpSession session,
                       RedirectAttributes redirect) {

        UserSession userSession = resolveSession(oauthUser, session);
        String token = userSession.token();
        String name = GitHubClient.normalizeRepositoryName(rawName);

        if (name.isBlank() || !name.matches("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+")) {
            redirect.addFlashAttribute("error", "Please enter a valid repository as 'owner/repo' (e.g. facebook/react or spring-projects/spring-boot).");
            return "redirect:/";
        }

        try {
            GitHubClient.Snapshot snapshot = syncService.syncRepository(userSession.ownerId(), name, token, "MANUAL", "manual_sync");
            LOG.info("Synced repository {} for owner {} ({} items)", name, userSession.ownerId(), snapshot.activities().size());

            if (snapshot.activities().isEmpty()) {
                redirect.addFlashAttribute("notice", "Connected " + name + " successfully! (0 open issues or failing CI runs found right now).");
            } else if (snapshot.incomplete()) {
                redirect.addFlashAttribute("notice", "Synced " + name + " (" + snapshot.activities().size() + " items, partial snapshot reached rate limit).");
            } else {
                redirect.addFlashAttribute("notice", "Successfully connected and synced " + name + " (" + snapshot.activities().size() + " prioritized tasks in queue).");
            }
        } catch (Exception ex) {
            LOG.warn("Sync failed for {}: {}", name, ex.getMessage());
            redirect.addFlashAttribute("error", "Failed to sync " + name + ": " + ex.getMessage());
            return "redirect:/";
        }

        return "redirect:/?repo=" + name;
    }

    @PostMapping("/automation/toggle")
    public String toggleAutoSync(RedirectAttributes redirect) {
        boolean nextState = !syncService.isAutoSyncEnabled();
        syncService.setAutoSyncEnabled(nextState);
        redirect.addFlashAttribute("notice", "Scheduled background auto-sync " + (nextState ? "enabled." : "paused."));
        return "redirect:/?tab=automation";
    }

    @PostMapping("/automation/sync-all")
    public String syncAllNow(RedirectAttributes redirect) {
        int refreshed = syncService.syncAllTracked("AUTO_SYNC", "manual_trigger");
        if (refreshed == 0) {
            redirect.addFlashAttribute("notice", "No tracked repositories in database yet. Sync a repository first.");
        } else {
            redirect.addFlashAttribute("notice", "Background Virtual Thread sync completed: refreshed " + refreshed + " repository snapshot(s).");
        }
        return "redirect:/?tab=automation";
    }

    @PostMapping("/automation/simulate-webhook")
    public String simulateWebhook(@RequestParam("repoName") String rawRepoName,
                                  @RequestParam(value = "eventType", defaultValue = "workflow_run") String eventType,
                                  RedirectAttributes redirect) {
        String name = GitHubClient.normalizeRepositoryName(rawRepoName);
        if (name.isBlank() || !name.matches("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+")) {
            redirect.addFlashAttribute("error", "Enter a valid repository as 'owner/repo' to test webhook delivery.");
            return "redirect:/?tab=automation";
        }
        String deliveryId = "sim-" + UUID.randomUUID().toString().substring(0, 8);
        List<String> owners = syncService.handleWebhookEvent(eventType, name, deliveryId, false);
        redirect.addFlashAttribute("notice", "Processed GitHub webhook (" + eventType + ") for " + name
                + " [delivery=" + deliveryId + "] across " + owners.size() + " workspace(s).");
        return "redirect:/?tab=automation";
    }

    @PostMapping("/repositories/remove")
    public String removeRepository(@RequestParam("name") String name,
                                   @AuthenticationPrincipal OAuth2User oauthUser,
                                   HttpSession session,
                                   RedirectAttributes redirect) {

        UserSession userSession = resolveSession(oauthUser, session);
        repository.deleteRepository(userSession.ownerId(), name);
        redirect.addFlashAttribute("notice", "Removed repository " + name + " from your workspace.");
        return "redirect:/";
    }

    @PostMapping("/task/action")
    public String taskAction(@RequestParam("id") String taskId,
                             @RequestParam("action") String action,
                             @AuthenticationPrincipal OAuth2User oauthUser,
                             HttpSession session,
                             RedirectAttributes redirect) {

        UserSession userSession = resolveSession(oauthUser, session);
        Instant now = Instant.now();

        if ("done".equalsIgnoreCase(action)) {
            repository.setTaskState(userSession.ownerId(), taskId, "done", null);
            redirect.addFlashAttribute("notice", "Task marked as handled.");
        } else if ("snooze".equalsIgnoreCase(action)) {
            Instant expiresAt = now.plus(24, ChronoUnit.HOURS);
            repository.setTaskState(userSession.ownerId(), taskId, "snoozed", expiresAt);
            redirect.addFlashAttribute("notice", "Task snoozed for 24 hours.");
        } else if ("restore".equalsIgnoreCase(action)) {
            repository.setTaskState(userSession.ownerId(), taskId, "restore", null);
            redirect.addFlashAttribute("notice", "Task restored to active priority queue.");
        }

        return "redirect:/";
    }

    @GetMapping(value = "/api/health", produces = "application/json")
    @ResponseBody
    public Map<String, Object> health(@AuthenticationPrincipal OAuth2User oauthUser,
                                      HttpSession session) {
        UserSession userSession = resolveSession(oauthUser, session);
        Map<String, Object> map = new HashMap<>();
        map.put("status", "UP");
        map.put("runtime", "Spring Boot 3.4.5 (Java 21)");
        map.put("connected", !userSession.isDemo());
        map.put("connectionType", userSession.authType());
        map.put("user", userSession.username());
        map.put("timestamp", Instant.now().toString());
        return map;
    }

    @GetMapping("/api/recommendations")
    public ResponseEntity<List<RecommendationEngine.Recommendation>> export(
            @AuthenticationPrincipal OAuth2User oauthUser,
            HttpSession session,
            @RequestParam(defaultValue = "true") boolean download) {

        UserSession userSession = resolveSession(oauthUser, session);
        List<RecommendationEngine.Recommendation> ranked = engine.rank(loadActivities(userSession), Instant.now());

        ResponseEntity.BodyBuilder builder = ResponseEntity.ok();
        if (download) {
            builder.header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=devpulse.json");
        }
        return builder.body(ranked);
    }

    public record UserSession(
            String ownerId,
            String username,
            String displayName,
            String avatarUrl,
            String token,
            String authType,
            boolean isOAuth
    ) {
        public boolean isDemo() {
            return token == null || token.isBlank();
        }
    }
}
