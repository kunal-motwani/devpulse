package com.devpulse.local;

import com.devpulse.domain.Activity;
import com.devpulse.scoring.RecommendationEngine;
import com.devpulse.workspace.FileWorkspaceStore;
import com.devpulse.workspace.RepositorySnapshot;
import com.devpulse.workspace.Workspace;
import com.devpulse.workspace.WorkspaceCodec;
import com.devpulse.workspace.WorkspaceService;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpContext;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpPrincipal;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Runs without third-party libraries and invokes HTTP handlers in-process. */
public final class LocalApplicationTest {
    private static int assertions;

    public static void main(String[] args) throws Exception {
        Path root = Path.of(args[0]);
        Path testDirectory = Files.createTempDirectory(root.resolve("build"), "test-workspace-");
        testScoring();
        testJson();
        testPersistence(testDirectory.resolve("storage"));
        testHandlers(testDirectory.resolve("http"), root.resolve("src/main/resources/static"));
        System.out.println("PASS: " + assertions + " assertions covering scoring, JSON, persistence, user isolation, HTTP routes and CSRF.");
    }

    private static void testScoring() {
        RecommendationEngine engine = new RecommendationEngine();
        Instant now = Instant.parse("2026-11-30T00:00:00Z");
        Activity maximum = new Activity("max", "test/repo", "Maximum", "Issue", now.minusSeconds(86400 * 30L),
                true, true, true, Integer.MAX_VALUE, "");
        var scored = engine.score(maximum, now);
        check(scored.score() == 100, "All factors must cap at 100.");
        check(scored.factors().stream().mapToInt(factor -> factor.points()).sum() == scored.score(), "Explanations must sum exactly.");
        Activity future = new Activity("future", "test/repo", "Future", now.plusSeconds(86400));
        check(engine.score(future, now).score() == 0, "Future timestamps must not produce negative scores.");
        Activity high = new Activity("high", "test/repo", "High", "Issue", now.minusSeconds(86400 * 5L), true, false, false, 5, "");
        check(engine.score(high, now).priority().equals("High"), "60 is the high threshold.");
        Activity medium = new Activity("medium", "test/repo", "Medium", "Issue", now, true, false, false, 0, "");
        check(engine.score(medium, now).priority().equals("Medium"), "30 is the medium threshold.");
        List<Activity> ties = List.of(new Activity("b", "test/repo", "B", now), new Activity("a", "test/repo", "A", now));
        check(engine.rank(ties).getFirst().activity().id().equals("a"), "Ties must use stable ordering.");
        expectFailure(() -> new Activity("bad", "test/repo", "Bad", "Issue", now, false, false, false, -1, ""), "Negative commits must be rejected.");
        expectFailure(() -> new Activity("bad", "test/repo", "Bad", "Issue", now, false, false, false, 0, "javascript:alert(1)"), "Unsafe links must be rejected.");
    }

    private static void testJson() {
        Map<String, Object> original = Map.of("title", "Quotes \" and <tags> and \n newline", "items", List.of(true, 42, "✓"));
        Map<String, Object> decoded = Json.object(Json.parse(Json.stringify(original)));
        check(Json.text(decoded, "title").equals(original.get("title")), "JSON strings must round trip.");
        check(Json.array(decoded.get("items")).size() == 3, "JSON arrays must round trip.");
        expectFailure(() -> Json.parse("{\"x\":1,\"x\":2}"), "Duplicate keys must be rejected.");
        expectFailure(() -> Json.parse("[1,]"), "Trailing commas must be rejected.");
        expectFailure(() -> Json.parse("01"), "Invalid numbers must be rejected.");
        expectFailure(() -> Json.parse("true false"), "Trailing JSON must be rejected.");
        check(DashboardView.escape("<script>'\"").equals("&lt;script&gt;&#39;&quot;"), "HTML output must be escaped.");
    }

    private static void testPersistence(Path directory) throws Exception {
        FileWorkspaceStore store = new FileWorkspaceStore(directory);
        WorkspaceService service = new WorkspaceService(store);
        service.initializeDemo();
        check(service.load("demo").repositories().size() == 3, "Demo has three repositories.");
        service.updateTask("demo", "payment-142", "done");
        Workspace reloaded = new FileWorkspaceStore(directory).load("demo");
        check(reloaded.states().get("payment-142").status().equals("done"), "Task states must survive a new store instance.");
        check(store.load("another-user").repositories().isEmpty(), "Owners must be isolated.");
        expectFailure(() -> service.updateTask("another-user", "payment-142", "done"), "Cross-user task changes must fail.");
        service.updateTask("demo", "payment-142", "restore");
        check(!service.load("demo").states().containsKey("payment-142"), "Restore removes the saved state.");
        service.updateTask("demo", "payment-142", "snooze");
        check(service.load("demo").states().get("payment-142").hidden(Instant.now()), "Snoozes hide a task immediately.");
        check(!service.load("demo").states().get("payment-142").hidden(Instant.now().plusSeconds(90000)), "Snoozes must expire.");
        service.removeRepository("demo", "acme/payment-api");
        check(service.load("demo").repositories().size() == 2, "Repository removal must persist.");
        check(service.load("demo").states().isEmpty(), "Removed task states must be pruned.");
        service.resetDemo();
        byte[] encoded = WorkspaceCodec.encode(service.load("demo"));
        check(WorkspaceCodec.decode(encoded).repositories().size() == 3, "Native serialization must round trip.");
        expectFailure(() -> WorkspaceCodec.decode(new byte[] {1, 2, 3}), "Corrupt snapshots must fail explicitly.");
        List<Thread> threads = new ArrayList<>();
        for (int index = 0; index < 8; index++) {
            final int task = index;
            threads.add(Thread.ofVirtual().start(() -> service.replaceRepository("parallel",
                    new RepositorySnapshot("test/repo" + task, Instant.now(), List.of(), List.of()))));
        }
        for (Thread thread : threads) {
            thread.join();
        }
        check(service.load("parallel").repositories().size() == 8, "Concurrent repository saves must not lose updates.");
    }

    private static void testHandlers(Path directory, Path assets) throws Exception {
        LocalServer server = new LocalServer(new FileWorkspaceStore(directory), assets, 8080);
        FakeExchange home = request(server, "GET", "/", "", "");
        check(home.status == 200 && home.text().contains("Know what to work on next."), "Dashboard must render.");
        check(home.text().contains("Sample data"), "Sample data must be labelled.");
        String cookie = home.responseHeaders.getFirst("Set-Cookie").split(";", 2)[0];
        var matcher = java.util.regex.Pattern.compile("name='csrf' value='([^']+)'").matcher(home.text());
        check(matcher.find(), "Mutation forms must contain a CSRF token.");
        String csrf = matcher.group(1);
        for (String route : List.of("/repositories", "/insights", "/archive", "/settings", "/task?id=payment-142", "/app.css", "/api/health")) {
            check(request(server, "GET", route, "", cookie).status == 200, "Route must render: " + route);
        }
        FakeExchange api = request(server, "GET", "/api/recommendations", "", cookie);
        check(Json.array(Json.parse(api.text())).size() == 9, "API must expose nine active demo tasks.");
        check(request(server, "POST", "/task/action", "id=payment-142&action=done", cookie).status == 403, "Missing CSRF must be rejected.");
        FakeExchange handled = request(server, "POST", "/task/action", "csrf=" + csrf + "&id=payment-142&action=done", cookie);
        check(handled.status == 303, "Successful mutation must redirect.");
        check(Json.array(Json.parse(request(server, "GET", "/api/recommendations", "", cookie).text())).size() == 8, "Handled task must leave the queue.");
        check(request(server, "GET", "/archive", "", cookie).text().contains("Fix the payment API CI failure"), "Handled task must appear in archive.");
        request(server, "POST", "/task/action", "csrf=" + csrf + "&id=payment-142&action=restore", cookie);
        check(Json.array(Json.parse(request(server, "GET", "/api/recommendations", "", cookie).text())).size() == 9, "Restoring must return the task.");
        String filtered = request(server, "GET", "/?q=no-matching-task", "", cookie).text();
        check(filtered.contains("Your queue is clear."), "Empty search must explain its state.");
        String escaped = request(server, "GET", "/?q=%3Cscript%3E", "", cookie).text();
        check(!escaped.contains("<script>"), "Reflected search must be escaped.");
        check(request(server, "GET", "/missing", "", cookie).status == 404, "Unknown routes must return 404.");
        check(request(server, "PUT", "/", "", cookie).status == 405, "Unsupported methods must return 405.");
        check(request(server, "POST", "/repositories/sync", "csrf=" + csrf + "&name=test/repo", cookie).status == 401, "Demo must not perform live sync.");
        check(request(server, "GET", "/auth/callback?state=forged&code=forged", "", cookie).status == 403, "OAuth state must be checked before network calls.");
        FakeExchange otherHost = new FakeExchange("GET", "/", "", cookie);
        otherHost.requestHeaders.set("Host", "untrusted.example");
        server.handle(otherHost);
        check(otherHost.status == 403, "Unknown hosts must be rejected.");
        check(request(server, "GET", "/api/recommendations?download=1", "", cookie).responseHeaders.getFirst("Content-Disposition").contains("attachment"), "Export must be downloadable.");
        check(home.responseHeaders.getFirst("Content-Security-Policy").contains("script-src 'none'"), "Rendered pages must declare their content policy.");
        LocalServer restarted = new LocalServer(new FileWorkspaceStore(directory), assets, 8080);
        check(request(restarted, "GET", "/", "", "").status == 200, "Application must reload saved snapshots on startup.");
    }

    private static FakeExchange request(LocalServer server, String method, String path, String body, String cookie) throws Exception {
        FakeExchange exchange = new FakeExchange(method, path, body, cookie);
        server.handle(exchange);
        return exchange;
    }

    private static void check(boolean condition, String message) {
        assertions++;
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    private static void expectFailure(CheckedAction action, String message) {
        boolean failed = false;
        try {
            action.run();
        } catch (Exception exception) {
            failed = true;
        }
        check(failed, message);
    }

    @FunctionalInterface
    private interface CheckedAction {
        void run() throws Exception;
    }

    private static final class FakeExchange extends HttpExchange {
        private final String method;
        private final URI uri;
        private final Headers requestHeaders = new Headers();
        private final Headers responseHeaders = new Headers();
        private final InputStream input;
        private final ByteArrayOutputStream output = new ByteArrayOutputStream();
        private int status;

        private FakeExchange(String method, String path, String body, String cookie) {
            this.method = method;
            uri = URI.create(path);
            input = new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8));
            requestHeaders.set("Host", "localhost:8080");
            requestHeaders.set("Cookie", cookie);
            requestHeaders.set("Content-Type", "application/x-www-form-urlencoded");
        }

        private String text() {
            return output.toString(StandardCharsets.UTF_8);
        }

        @Override
        public Headers getRequestHeaders() {
            return requestHeaders;
        }
        @Override
        public Headers getResponseHeaders() {
            return responseHeaders;
        }
        @Override
        public URI getRequestURI() {
            return uri;
        }
        @Override
        public String getRequestMethod() {
            return method;
        }
        @Override
        public HttpContext getHttpContext() {
            return null;
        }
        @Override
        public void close() {
        }
        @Override
        public InputStream getRequestBody() {
            return input;
        }
        @Override
        public OutputStream getResponseBody() {
            return output;
        }
        @Override
        public void sendResponseHeaders(int status, long length) {
            this.status = status;
        }
        @Override
        public InetSocketAddress getRemoteAddress() {
            return new InetSocketAddress("127.0.0.1", 12345);
        }
        @Override
        public int getResponseCode() {
            return status;
        }
        @Override
        public InetSocketAddress getLocalAddress() {
            return new InetSocketAddress("127.0.0.1", 8080);
        }
        @Override
        public String getProtocol() {
            return "HTTP/1.1";
        }
        @Override
        public Object getAttribute(String name) {
            return null;
        }
        @Override
        public void setAttribute(String name, Object value) {
        }
        @Override
        public void setStreams(InputStream input, OutputStream output) {
            throw new UnsupportedOperationException();
        }
        @Override
        public HttpPrincipal getPrincipal() {
            return null;
        }
    }
}
