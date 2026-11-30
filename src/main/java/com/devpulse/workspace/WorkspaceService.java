package com.devpulse.workspace;

import com.devpulse.domain.Activity;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class WorkspaceService {
    private final WorkspaceStore store;

    public WorkspaceService(WorkspaceStore store) {
        this.store = store;
    }

    public synchronized Workspace load(String owner) {
        return store.load(owner);
    }

    public synchronized void replaceRepository(String owner, RepositorySnapshot snapshot) {
        Workspace workspace = store.load(owner);
        List<RepositorySnapshot> repositories = new ArrayList<>(workspace.repositories());
        repositories.removeIf(existing -> existing.name().equalsIgnoreCase(snapshot.name()));
        repositories.add(snapshot);
        store.save(owner, new Workspace(repositories, pruneStates(repositories, workspace.states())));
    }

    private Map<String, Workspace.TaskState> pruneStates(List<RepositorySnapshot> repositories,
                                                       Map<String, Workspace.TaskState> states) {
        java.util.Set<String> ids = new java.util.HashSet<>();
        repositories.forEach(snapshot -> snapshot.activities().forEach(activity -> ids.add(activity.id())));
        Map<String, Workspace.TaskState> retained = new HashMap<>(states);
        retained.keySet().retainAll(ids);
        return retained;
    }

    public synchronized void removeRepository(String owner, String name) {
        Workspace workspace = store.load(owner);
        List<RepositorySnapshot> repositories = workspace.repositories().stream()
                .filter(snapshot -> !snapshot.name().equals(name)).toList();
        store.save(owner, new Workspace(repositories, pruneStates(repositories, workspace.states())));
    }

    public synchronized void updateTask(String owner, String id, String action) {
        Workspace workspace = store.load(owner);
        boolean exists = workspace.repositories().stream().flatMap(snapshot -> snapshot.activities().stream())
                .anyMatch(activity -> activity.id().equals(id));
        if (!exists) {
            throw new IllegalArgumentException("This task is no longer in your workspace. Refresh the page.");
        }
        Map<String, Workspace.TaskState> states = new HashMap<>(workspace.states());
        switch (action) {
            case "done" -> states.put(id, new Workspace.TaskState("done", null));
            case "snooze" -> states.put(id, new Workspace.TaskState("snoozed", Instant.now().plus(1, ChronoUnit.DAYS)));
            case "restore" -> states.remove(id);
            default -> throw new IllegalArgumentException("Unknown task action.");
        }
        store.save(owner, new Workspace(workspace.repositories(), states));
    }

    public synchronized void initializeDemo() {
        if (store.load("demo").repositories().isEmpty()) {
            resetDemo();
        }
    }

    public synchronized void resetDemo() {
        Instant now = Instant.now();
        List<RepositorySnapshot> repositories = List.of(
                new RepositorySnapshot("acme/payment-api", now, List.of(
                        task("payment-142", "acme/payment-api", "Fix the payment API CI failure", "Pull request", now, 5, true, true, false, 17),
                        task("payment-138", "acme/payment-api", "Handle duplicate webhook deliveries", "Issue", now, 4, false, false, true, 17),
                        task("payment-135", "acme/payment-api", "Review refund endpoint changes", "Pull request", now, 2, false, true, false, 17)), List.of()),
                new RepositorySnapshot("acme/dev-dashboard", now, List.of(
                        task("dashboard-81", "acme/dev-dashboard", "Review the accessible navigation update", "Pull request", now, 3, false, true, false, 9),
                        task("dashboard-79", "acme/dev-dashboard", "Fix empty-state layout on mobile", "Issue", now, 2, false, false, false, 9),
                        task("dashboard-77", "acme/dev-dashboard", "Add keyboard shortcuts to search", "Issue", now, 1, false, false, false, 9)), List.of()),
                new RepositorySnapshot("acme/platform", now, List.of(
                        task("platform-203", "acme/platform", "Repair the integration-test workflow", "Failed build", now, 2, true, false, false, 12),
                        task("platform-201", "acme/platform", "Investigate connection pool exhaustion", "Issue", now, 5, false, false, true, 12),
                        task("platform-198", "acme/platform", "Review dependency upgrade", "Pull request", now, 1, false, true, false, 12)), List.of()));
        store.save("demo", new Workspace(repositories, Map.of()));
    }

    private Activity task(String id, String repository, String title, String kind, Instant now,
                          int days, boolean failed, boolean review, boolean critical, int commits) {
        return new Activity(id, repository, title, kind, now.minus(days, ChronoUnit.DAYS),
                failed, review, critical, commits, "");
    }
}
