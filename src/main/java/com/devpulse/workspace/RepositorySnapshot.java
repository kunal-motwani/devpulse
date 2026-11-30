package com.devpulse.workspace;

import com.devpulse.domain.Activity;
import java.io.Serializable;
import java.time.Instant;
import java.util.List;

public record RepositorySnapshot(String name, Instant syncedAt, List<Activity> activities,
                                 List<String> warnings) implements Serializable {
    private static final long serialVersionUID = 1L;

    public RepositorySnapshot {
        if (name == null || !name.matches("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+")) {
            throw new IllegalArgumentException("Use a repository name in owner/repository format.");
        }
        java.util.Objects.requireNonNull(syncedAt);
        activities = List.copyOf(activities);
        warnings = List.copyOf(warnings);
        if (activities.stream().anyMatch(activity -> !activity.repository().equals(name))) {
            throw new IllegalArgumentException("Snapshot contains activities from another repository.");
        }
    }
}
