package com.devpulse.storage;

import com.devpulse.domain.Activity;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class SnapshotRepository {
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;

    public SnapshotRepository(JdbcTemplate jdbc, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.mapper = mapper;
    }

    @Transactional
    public void replace(String owner, String repository, List<Activity> activities, boolean incomplete) {
        try {
            String json = mapper.writeValueAsString(activities);
            int updated = jdbc.update(
                    "UPDATE activity_snapshot SET payload = ?, synced_at = ?, incomplete = ? WHERE owner_id = ? AND repository = ?",
                    json, Instant.now().toString(), incomplete, owner, repository
            );
            if (updated == 0) {
                jdbc.update(
                        "INSERT INTO activity_snapshot (owner_id, repository, payload, synced_at, incomplete) VALUES (?, ?, ?, ?, ?)",
                        owner, repository, json, Instant.now().toString(), incomplete
                );
            }
        } catch (com.fasterxml.jackson.core.JsonProcessingException exception) {
            throw new IllegalStateException("Could not serialize activity snapshot.", exception);
        }
    }

    public List<Activity> findByOwner(String owner) {
        List<Activity> activities = new ArrayList<>();
        for (String payload : jdbc.queryForList("SELECT payload FROM activity_snapshot WHERE owner_id = ?",
                String.class, owner)) {
            try {
                activities.addAll(mapper.readValue(payload, new TypeReference<List<Activity>>() { }));
            } catch (com.fasterxml.jackson.core.JsonProcessingException exception) {
                throw new IllegalStateException("Stored snapshot could not be read.", exception);
            }
        }
        return List.copyOf(activities);
    }

    public List<String> listRepositoriesByOwner(String owner) {
        return jdbc.queryForList(
                "SELECT repository FROM activity_snapshot WHERE owner_id = ? ORDER BY repository",
                String.class, owner
        );
    }

    @Transactional
    public void deleteRepository(String owner, String repository) {
        jdbc.update("DELETE FROM activity_snapshot WHERE owner_id = ? AND repository = ?", owner, repository);
    }

    @Transactional
    public void clearOwner(String owner) {
        jdbc.update("DELETE FROM activity_snapshot WHERE owner_id = ?", owner);
        jdbc.update("DELETE FROM devpulse_task_state WHERE owner_id = ?", owner);
    }

    @Transactional
    public void setTaskState(String owner, String taskId, String status, Instant expiresAt) {
        String nowStr = Instant.now().toString();
        String expStr = (expiresAt != null) ? expiresAt.toString() : null;

        if ("restore".equalsIgnoreCase(status) || "active".equalsIgnoreCase(status)) {
            jdbc.update("DELETE FROM devpulse_task_state WHERE owner_id = ? AND task_id = ?", owner, taskId);
            return;
        }

        int updated = jdbc.update(
                "UPDATE devpulse_task_state SET status = ?, expires_at = ?, updated_at = ? WHERE owner_id = ? AND task_id = ?",
                status, expStr, nowStr, owner, taskId
        );
        if (updated == 0) {
            jdbc.update(
                    "INSERT INTO devpulse_task_state (owner_id, task_id, status, expires_at, updated_at) VALUES (?, ?, ?, ?, ?)",
                    owner, taskId, status, expStr, nowStr
            );
        }
    }

    public Map<String, TaskStateRecord> getTaskStates(String owner) {
        Map<String, TaskStateRecord> map = new HashMap<>();
        jdbc.query("SELECT task_id, status, expires_at, updated_at FROM devpulse_task_state WHERE owner_id = ?",
                rs -> {
                    String taskId = rs.getString("task_id");
                    String status = rs.getString("status");
                    String expStr = rs.getString("expires_at");
                    String upStr = rs.getString("updated_at");

                    Instant expiresAt = (expStr != null && !expStr.isBlank()) ? Instant.parse(expStr) : null;
                    Instant updatedAt = (upStr != null && !upStr.isBlank()) ? Instant.parse(upStr) : Instant.now();

                    map.put(taskId, new TaskStateRecord(taskId, status, expiresAt, updatedAt));
                },
                owner
        );
        return Map.copyOf(map);
    }

    public List<TrackedTarget> listAllTrackedTargets() {
        return jdbc.query(
                "SELECT owner_id, repository, synced_at FROM activity_snapshot ORDER BY synced_at ASC",
                (rs, rowNum) -> new TrackedTarget(
                        rs.getString("owner_id"),
                        rs.getString("repository"),
                        rs.getString("synced_at")
                )
        );
    }

    public List<String> findOwnersByRepository(String repository) {
        return jdbc.queryForList(
                "SELECT owner_id FROM activity_snapshot WHERE LOWER(repository) = LOWER(?)",
                String.class,
                repository
        );
    }

    @Transactional
    public void recordSyncEvent(String source, String eventType, String repository, String status, int itemCount, String message) {
        String safeMessage = (message == null) ? "" : (message.length() > 490 ? message.substring(0, 490) + "..." : message);
        jdbc.update(
                "INSERT INTO devpulse_sync_event (id, source, event_type, repository, status, item_count, message, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                UUID.randomUUID().toString(),
                source,
                eventType,
                repository,
                status,
                itemCount,
                safeMessage,
                Instant.now().toString()
        );
    }

    public List<SyncEventRecord> listRecentSyncEvents(int limit) {
        int safeLimit = Math.clamp(limit, 1, 100);
        return jdbc.query(
                "SELECT id, source, event_type, repository, status, item_count, message, created_at FROM devpulse_sync_event ORDER BY created_at DESC LIMIT ?",
                (rs, rowNum) -> new SyncEventRecord(
                        rs.getString("id"),
                        rs.getString("source"),
                        rs.getString("event_type"),
                        rs.getString("repository"),
                        rs.getString("status"),
                        rs.getInt("item_count"),
                        rs.getString("message"),
                        rs.getString("created_at")
                ),
                safeLimit
        );
    }

    public record TaskStateRecord(String taskId, String status, Instant expiresAt, Instant updatedAt) {
        public boolean isDone() {
            return "done".equalsIgnoreCase(status);
        }

        public boolean isSnoozed(Instant now) {
            return "snoozed".equalsIgnoreCase(status) && expiresAt != null && expiresAt.isAfter(now);
        }
    }

    public record TrackedTarget(String ownerId, String repository, String syncedAt) {
    }

    public record SyncEventRecord(
            String id,
            String source,
            String eventType,
            String repository,
            String status,
            int itemCount,
            String message,
            String createdAt
    ) {
    }
}
