package com.devpulse.storage;

import com.devpulse.domain.Activity;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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

    public record TaskStateRecord(String taskId, String status, Instant expiresAt, Instant updatedAt) {
        public boolean isDone() {
            return "done".equalsIgnoreCase(status);
        }

        public boolean isSnoozed(Instant now) {
            return "snoozed".equalsIgnoreCase(status) && expiresAt != null && expiresAt.isAfter(now);
        }
    }
}
