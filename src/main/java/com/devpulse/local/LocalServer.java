package com.devpulse.local;

import com.devpulse.domain.Activity;
import com.devpulse.scoring.RecommendationEngine;
import com.devpulse.workspace.FileWorkspaceStore;
import com.devpulse.workspace.JdbcWorkspaceStore;
import com.devpulse.workspace.RepositorySnapshot;
import com.devpulse.workspace.Workspace;
import com.devpulse.workspace.WorkspaceService;
import com.devpulse.workspace.WorkspaceStore;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.logging.Level;
import java.util.logging.Logger;

public final class LocalServer {
    private static final Logger LOG = Logger.getLogger(LocalServer.class.getName());
    private static final Set<String> PAGES = Set.of("/", "/repositories", "/insights", "/settings", "/archive", "/task");
    private final SessionManager sessions = new SessionManager();
    private final RecommendationEngine engine = new RecommendationEngine();
    private final DashboardView view = new DashboardView(engine);
    private final GitHubGateway github = new GitHubGateway();
    private final Set<String> syncing = ConcurrentHashMap.newKeySet();
    private final WorkspaceService workspaces;
    private final WorkspaceStore store;
    private final Path assets;
    private final String origin;
    private final String clientId;
    private final String clientSecret;

    public LocalServer(WorkspaceStore store, Path assets, int port) {
        this.store = store;
        this.assets = assets;
        workspaces = new WorkspaceService(store);
        origin = "http://localhost:" + port;
        clientId = System.getenv().getOrDefault("GITHUB_CLIENT_ID", "");
        clientSecret = System.getenv().getOrDefault("GITHUB_CLIENT_SECRET", "");
        workspaces.initializeDemo();
    }

    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(System.getenv().getOrDefault("DEVPULSE_PORT", "8080"));
        Path root = Path.of(System.getProperty("devpulse.root", ".")).toAbsolutePath().normalize();
        Path data = Path.of(System.getenv().getOrDefault("DEVPULSE_DATA_DIR", root.resolve("data").toString()));
        Files.createDirectories(data);
        FileChannel lockChannel = FileChannel.open(data.resolve("runtime.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
        FileLock lock = lockChannel.tryLock();
        if (lock == null) {
            lockChannel.close();
            throw new IllegalStateException("Another DevPulse process is using this data directory.");
        }
        String databaseUrl = System.getenv().getOrDefault("DATABASE_URL", "");
        WorkspaceStore store;
        if (databaseUrl.isBlank()) {
            store = new FileWorkspaceStore(data.resolve("workspaces"));
        } else {
            store = new JdbcWorkspaceStore(databaseUrl, System.getenv("DATABASE_USER"), System.getenv("DATABASE_PASSWORD"));
        }
        LocalServer application = new LocalServer(store, root.resolve("src/main/resources/static"), port);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 32);
        server.createContext("/", application::handle);
        var executor = Executors.newVirtualThreadPerTaskExecutor();
        server.setExecutor(executor);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            server.stop(1);
            executor.close();
            try {
                lock.release();
                lockChannel.close();
            } catch (IOException exception) {
                LOG.warning("Runtime lock cleanup failed.");
            }
        }));
        server.start();
        LOG.info("DevPulse is running at http://localhost:" + port + " using " + store.description());
    }

    void handle(HttpExchange exchange) throws IOException {
        String requestId = java.util.UUID.randomUUID().toString();
        exchange.getResponseHeaders().set("X-Request-ID", requestId);
        exchange.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        exchange.getResponseHeaders().set("X-Frame-Options", "DENY");
        exchange.getResponseHeaders().set("Referrer-Policy", "no-referrer");
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.getResponseHeaders().set("Content-Security-Policy", "default-src 'self'; style-src 'self'; script-src 'none'; object-src 'none'; frame-ancestors 'none'; base-uri 'none'; form-action 'self'");
        try {
            String host = exchange.getRequestHeaders().getFirst("Host");
            String port = origin.substring(origin.lastIndexOf(':') + 1);
            if (!Set.of("localhost:" + port, "127.0.0.1:" + port).contains(host == null ? "" : host)) {
                throw new RequestException(403, "Use this application's localhost address.");
            }
            String path = exchange.getRequestURI().getPath();
            if (exchange.getRequestMethod().equals("GET") && path.equals("/app.css")) {
                send(exchange, 200, "text/css; charset=utf-8", Files.readString(assets.resolve("app.css")));
                return;
            }
            if (exchange.getRequestMethod().equals("GET") && path.equals("/api/health")) {
                send(exchange, 200, "application/json", Json.stringify(Map.of("status", "UP", "runtime", "Java", "storage", store.description())));
                return;
            }
            SessionManager.Session session = sessions.get(exchange.getRequestHeaders().getFirst("Cookie"));
            if (session == null) {
                session = sessions.create();
                cookie(exchange, session);
            }
            if (exchange.getRequestMethod().equals("POST")) {
                Map<String, String> form = readForm(exchange);
                String csrf = form.getOrDefault("csrf", "");
                if (!MessageDigest.isEqual(csrf.getBytes(StandardCharsets.UTF_8), session.csrf.getBytes(StandardCharsets.UTF_8))) {
                    throw new RequestException(403, "This form expired. Return to the dashboard and try again.");
                }
                post(exchange, session, path, form);
                return;
            }
            if (!exchange.getRequestMethod().equals("GET")) {
                exchange.getResponseHeaders().set("Allow", "GET, POST");
                throw new RequestException(405, "This request method is unsupported.");
            }
            Map<String, String> query = parameters(exchange.getRequestURI().getRawQuery());
            if (path.equals("/auth/github")) {
                if (!configured()) {
                    session.notice = "Set your GitHub OAuth app credentials and restart DevPulse to enable login.";
                    redirect(exchange, "/settings");
                    return;
                }
                session.oauthState = sessions.randomToken();
                session.oauthStarted = Instant.now();
                redirect(exchange, "https://github.com/login/oauth/authorize?client_id=" + GitHubGateway.encode(clientId)
                        + "&redirect_uri=" + GitHubGateway.encode(origin + "/auth/callback")
                        + "&scope=read%3Auser%20repo&state=" + session.oauthState);
                return;
            }
            if (path.equals("/auth/callback")) {
                callback(exchange, session, query);
                return;
            }
            Workspace workspace = workspaces.load(session.owner);
            if (path.equals("/api/recommendations")) {
                List<Activity> active = workspace.repositories().stream().flatMap(repository -> repository.activities().stream())
                        .filter(activity -> !workspace.states().containsKey(activity.id())
                                || !workspace.states().get(activity.id()).hidden(Instant.now())).toList();
                if (query.containsKey("download")) {
                    exchange.getResponseHeaders().set("Content-Disposition", "attachment; filename=devpulse-recommendations.json");
                }
                send(exchange, 200, "application/json; charset=utf-8", Json.stringify(ApiMapper.recommendations(engine.rank(active))));
                return;
            }
            if (PAGES.contains(path)) {
                send(exchange, 200, "text/html; charset=utf-8", view.render(session, workspace, path, query, store.description(), configured()));
                return;
            }
            throw new RequestException(404, "This page could not be found.");
        } catch (RequestException exception) {
            error(exchange, exception.status, exception.getMessage(), requestId);
        } catch (GitHubException exception) {
            LOG.warning("GitHub operation failed with status " + exception.status() + " [" + requestId + "]");
            error(exchange, exception.status(), exception.getMessage(), requestId);
        } catch (IllegalArgumentException exception) {
            error(exchange, 400, exception.getMessage(), requestId);
        } catch (Exception exception) {
            LOG.log(Level.SEVERE, "Request failed [" + requestId + "]", exception);
            error(exchange, 500, "The operation could not be completed. Your saved workspace has been retained. Check the server log using the request ID.", requestId);
        } finally {
            exchange.close();
        }
    }

    private void post(HttpExchange exchange, SessionManager.Session session, String path, Map<String, String> form) throws IOException {
        switch (path) {
            case "/task/action" -> {
                workspaces.updateTask(session.owner, form.getOrDefault("id", ""), form.getOrDefault("action", ""));
                session.notice = switch (form.get("action")) {
                    case "done" -> "Task marked handled. You can restore it from Handled tasks.";
                    case "snooze" -> "Task snoozed for 24 hours.";
                    default -> "Task restored to your queue.";
                };
                redirect(exchange, "/");
            }
            case "/repositories/remove" -> {
                workspaces.removeRepository(session.owner, form.getOrDefault("name", ""));
                session.notice = "Repository removed from this workspace.";
                redirect(exchange, "/repositories");
            }
            case "/repositories/sync" -> {
                if (session.demo()) {
                    throw new RequestException(401, "Connect GitHub before syncing a repository.");
                }
                if (!syncing.add(session.owner)) {
                    throw new RequestException(409, "A sync is already running for your account. Wait for it to finish.");
                }
                try {
                    RepositorySnapshot snapshot = github.sync(form.getOrDefault("name", ""), session.token);
                    workspaces.replaceRepository(session.owner, snapshot);
                    session.notice = "Synced " + snapshot.activities().size() + " activities from " + snapshot.name() + ".";
                    LOG.info("Repository sync completed with " + snapshot.activities().size() + " activities.");
                } finally {
                    syncing.remove(session.owner);
                }
                redirect(exchange, "/repositories");
            }
            case "/demo/reset" -> {
                if (!session.demo()) {
                    throw new RequestException(403, "Demo reset is available only in the demo workspace.");
                }
                workspaces.resetDemo();
                session.notice = "Sample workspace reset. All nine activities are back in the queue.";
                redirect(exchange, "/");
            }
            case "/auth/logout" -> {
                sessions.remove(session);
                SessionManager.Session replacement = sessions.create();
                replacement.notice = "Disconnected. You are now viewing sample data.";
                cookie(exchange, replacement);
                redirect(exchange, "/");
            }
            default -> throw new RequestException(404, "Unknown operation.");
        }
    }

    private void callback(HttpExchange exchange, SessionManager.Session session, Map<String, String> query) throws IOException {
        String expected;
        synchronized (session) {
            expected = session.oauthState;
            session.oauthState = "";
        }
        String actual = query.getOrDefault("state", "");
        if (expected.isBlank() || session.oauthStarted.plus(10, ChronoUnit.MINUTES).isBefore(Instant.now())
                || !MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), actual.getBytes(StandardCharsets.UTF_8))) {
            throw new RequestException(403, "GitHub login expired or did not match this browser session. Start login again.");
        }
        if (query.containsKey("error")) {
            session.notice = "GitHub authorization was cancelled. You can reconnect from Settings.";
            redirect(exchange, "/settings");
            return;
        }
        String token = github.exchangeCode(query.getOrDefault("code", ""), clientId, clientSecret, origin + "/auth/callback");
        Map<String, Object> user = github.user(token);
        String id = Json.text(user, "id");
        if (id.isBlank()) {
            throw new GitHubException(502, "GitHub did not return a valid account identity.");
        }
        SessionManager.Session authenticated = sessions.authenticate(session, "github:" + id, Json.text(user, "login"), token);
        authenticated.notice = "Connected to GitHub. Add a repository to begin.";
        cookie(exchange, authenticated);
        redirect(exchange, "/repositories");
    }

    private boolean configured() {
        return !clientId.isBlank() && !clientSecret.isBlank();
    }

    private Map<String, String> readForm(HttpExchange exchange) throws IOException {
        String type = exchange.getRequestHeaders().getFirst("Content-Type");
        if (type == null || !type.startsWith("application/x-www-form-urlencoded")) {
            throw new RequestException(415, "Submit a standard form request.");
        }
        byte[] body = exchange.getRequestBody().readNBytes(16385);
        if (body.length > 16384) {
            throw new RequestException(413, "The submitted form is too large.");
        }
        return parameters(new String(body, StandardCharsets.UTF_8));
    }

    private Map<String, String> parameters(String encoded) {
        Map<String, String> values = new HashMap<>();
        if (encoded == null || encoded.isEmpty()) {
            return values;
        }
        if (encoded.length() > 16384) {
            throw new RequestException(413, "Request parameters are too large.");
        }
        for (String part : encoded.split("&")) {
            String[] pair = part.split("=", 2);
            String key = URLDecoder.decode(pair[0], StandardCharsets.UTF_8);
            String value = pair.length > 1 ? URLDecoder.decode(pair[1], StandardCharsets.UTF_8) : "";
            if (values.putIfAbsent(key, value) != null) {
                throw new IllegalArgumentException("Duplicate form parameter.");
            }
        }
        return values;
    }

    private void cookie(HttpExchange exchange, SessionManager.Session session) {
        exchange.getResponseHeaders().add("Set-Cookie", "DEVPULSE_SESSION=" + session.id + "; Path=/; HttpOnly; SameSite=Lax; Max-Age=28800");
    }

    private void redirect(HttpExchange exchange, String location) throws IOException {
        exchange.getResponseHeaders().set("Location", location);
        exchange.sendResponseHeaders(303, -1);
    }

    private void send(HttpExchange exchange, int status, String type, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", type);
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
    }

    private void error(HttpExchange exchange, int status, String message, String requestId) throws IOException {
        if (exchange.getRequestURI().getPath().startsWith("/api/")) {
            send(exchange, status, "application/problem+json", Json.stringify(Map.of("status", status, "detail", message, "requestId", requestId)));
            return;
        }
        send(exchange, status, "text/html; charset=utf-8", "<!doctype html><html lang='en'><head><meta charset='utf-8'>"
                + "<meta name='viewport' content='width=device-width,initial-scale=1'><title>DevPulse · Request could not complete</title><link rel='stylesheet' href='/app.css'></head><body>"
                + "<main><section class='panel'><p class='eyebrow'>DEVPULSE · " + status + "</p><h1>Let's get you back on track.</h1><p>"
                + DashboardView.escape(message) + "</p><p class='muted'>Request " + requestId + "</p><a class='button' href='/'>Return to dashboard</a>"
                + " <a class='button secondary' href='/settings'>Connection settings</a></section></main></body></html>");
    }

    private static final class RequestException extends RuntimeException {
        private final int status;

        private RequestException(int status, String message) {
            super(message);
            this.status = status;
        }
    }
}
