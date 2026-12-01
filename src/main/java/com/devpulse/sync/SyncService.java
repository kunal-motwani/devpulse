package com.devpulse.sync;

import com.devpulse.github.GitHubClient;
import com.devpulse.storage.SnapshotRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

@Service
public class SyncService {
    private static final Logger LOG = LoggerFactory.getLogger(SyncService.class);

    private final GitHubClient github;
    private final SnapshotRepository repository;
    private final Map<String, String> ownerTokens = new ConcurrentHashMap<>();
    private final AtomicBoolean autoSyncEnabled;
    private final long intervalMs;
    private final AtomicReference<Instant> lastAutoSyncAt = new AtomicReference<>(null);
    private final AtomicReference<String> lastAutoSyncSummary = new AtomicReference<>("Awaiting first scheduled cycle");
    private final AtomicInteger totalWebhookDeliveries = new AtomicInteger(0);

    public SyncService(GitHubClient github,
                       SnapshotRepository repository,
                       @Value("${devpulse.autosync.enabled:true}") boolean enabled,
                       @Value("${devpulse.autosync.interval-ms:900000}") long intervalMs) {
        this.github = github;
        this.repository = repository;
        this.autoSyncEnabled = new AtomicBoolean(enabled);
        this.intervalMs = Math.max(10_000L, intervalMs);
    }

    public void registerOwnerToken(String ownerId, String token) {
        if (ownerId != null && !ownerId.isBlank() && token != null && !token.isBlank()) {
            ownerTokens.put(ownerId, token);
        }
    }

    public void removeOwnerToken(String ownerId) {
        if (ownerId != null) {
            ownerTokens.remove(ownerId);
        }
    }

    public boolean isAutoSyncEnabled() {
        return autoSyncEnabled.get();
    }

    public void setAutoSyncEnabled(boolean enabled) {
        autoSyncEnabled.set(enabled);
        LOG.info("Background auto-sync {}", enabled ? "ENABLED" : "PAUSED");
    }

    public long getIntervalMs() {
        return intervalMs;
    }

    public Instant getLastAutoSyncAt() {
        return lastAutoSyncAt.get();
    }

    public String getLastAutoSyncSummary() {
        return lastAutoSyncSummary.get();
    }

    public int getTotalWebhookDeliveries() {
        return totalWebhookDeliveries.get();
    }

    public List<SnapshotRepository.SyncEventRecord> getRecentEvents(int limit) {
        return repository.listRecentSyncEvents(limit);
    }

    @Scheduled(
            fixedDelayString = "${devpulse.autosync.interval-ms:900000}",
            initialDelayString = "${devpulse.autosync.initial-delay-ms:60000}"
    )
    public void scheduledAutoSync() {
        if (!autoSyncEnabled.get()) {
            return;
        }
        syncAllTracked("AUTO_SYNC", "scheduled");
    }

    public int syncAllTracked(String source, String eventType) {
        List<SnapshotRepository.TrackedTarget> targets = repository.listAllTrackedTargets();
        if (targets.isEmpty()) {
            lastAutoSyncAt.set(Instant.now());
            lastAutoSyncSummary.set("No synced repositories in workspace yet");
            return 0;
        }

        LOG.info("Starting {} cycle for {} tracked repositories using Java 21 Virtual Threads", source, targets.size());
        int succeeded = 0;

        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<Boolean>> futures = new ArrayList<>();
            for (SnapshotRepository.TrackedTarget target : targets) {
                futures.add(executor.submit(() -> {
                    try {
                        syncRepository(target.ownerId(), target.repository(), null, source, eventType);
                        return true;
                    } catch (Exception ex) {
                        return false;
                    }
                }));
            }
            for (Future<Boolean> future : futures) {
                try {
                    if (Boolean.TRUE.equals(future.get())) {
                        succeeded++;
                    }
                } catch (Exception ignored) {
                }
            }
        }

        lastAutoSyncAt.set(Instant.now());
        lastAutoSyncSummary.set("Synced " + succeeded + "/" + targets.size() + " repositories");
        LOG.info("Completed {} cycle: {}/{} repositories refreshed", source, succeeded, targets.size());
        return succeeded;
    }

    public GitHubClient.Snapshot syncRepository(String ownerId,
                                               String rawName,
                                               String explicitToken,
                                               String source,
                                               String eventType) {
        String name = GitHubClient.normalizeRepositoryName(rawName);
        String token = (explicitToken != null && !explicitToken.isBlank())
                ? explicitToken
                : ownerTokens.get(ownerId);

        if (token != null && !token.isBlank()) {
            registerOwnerToken(ownerId, token);
        }

        try {
            GitHubClient.Snapshot snapshot = github.fetch(name, token);
            repository.replace(ownerId, name, snapshot.activities(), snapshot.incomplete());
            String msg = snapshot.incomplete()
                    ? "Synced " + snapshot.activities().size() + " items (rate/page cap)"
                    : "Synced " + snapshot.activities().size() + " items";
            repository.recordSyncEvent(source, eventType, name, "OK", snapshot.activities().size(), msg);
            return snapshot;
        } catch (Exception ex) {
            repository.recordSyncEvent(source, eventType, name, "ERROR", 0, ex.getMessage());
            throw ex;
        }
    }

    public List<String> handleWebhookEvent(String eventType, String rawRepoName, String deliveryId, boolean async) {
        totalWebhookDeliveries.incrementAndGet();
        String name = GitHubClient.normalizeRepositoryName(rawRepoName);

        if ("ping".equalsIgnoreCase(eventType)) {
            repository.recordSyncEvent("WEBHOOK", "ping", name.isBlank() ? "system" : name, "OK", 0,
                    "Webhook ping verified (delivery: " + deliveryId + ")");
            return List.of();
        }

        if (name.isBlank()) {
            repository.recordSyncEvent("WEBHOOK", eventType, "unknown", "IGNORED", 0,
                    "Missing repository.full_name in webhook payload");
            return List.of();
        }

        List<String> owners = new ArrayList<>(repository.findOwnersByRepository(name));
        if (owners.isEmpty()) {
            owners.add("demo");
        }

        Runnable syncTask = () -> {
            for (String owner : owners) {
                try {
                    syncRepository(owner, name, null, "WEBHOOK", eventType);
                } catch (Exception ex) {
                    LOG.warn("Webhook background sync failed for {} (owner {}): {}", name, owner, ex.getMessage());
                }
            }
        };

        if (async) {
            Thread.ofVirtual().name("webhook-sync-" + name).start(syncTask);
        } else {
            syncTask.run();
        }

        return List.copyOf(owners);
    }
}
