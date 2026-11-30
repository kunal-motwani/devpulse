package com.devpulse.domain;

import java.time.Instant;
import java.util.Objects;

public record Activity(String id, String repository, String title, String kind,
                       Instant createdAt, boolean failed, boolean reviewRequested,
                       boolean critical, int recentCommits, String url) implements java.io.Serializable {
    private static final long serialVersionUID = 1L;
    public Activity {
        Objects.requireNonNull(id);
        Objects.requireNonNull(repository);
        Objects.requireNonNull(title);
        Objects.requireNonNull(createdAt);
        Objects.requireNonNull(kind);
        Objects.requireNonNull(url);
        if (id.isBlank() || repository.isBlank() || title.isBlank()) {
            throw new IllegalArgumentException("Activity identity, repository and title are required.");
        }
        if (!url.isEmpty() && !url.startsWith("https://github.com/")) {
            throw new IllegalArgumentException("Activity links must point to GitHub.");
        }
        if (recentCommits < 0) {
            throw new IllegalArgumentException("Commit count must be nonnegative.");
        }
    }

    public Activity(String id, String repository, String title, Instant createdAt) {
        this(id, repository, title, "Issue", createdAt, false, false, false, 0, "");
    }
}
