package com.devpulse.workspace;

import java.io.Serializable;
import java.time.Instant;
import java.util.List;
import java.util.Map;

public record Workspace(List<RepositorySnapshot> repositories, Map<String, TaskState> states)
        implements Serializable {
    private static final long serialVersionUID = 1L;

    public Workspace {
        repositories = List.copyOf(repositories);
        states = Map.copyOf(states);
    }

    public Workspace() {
        this(List.of(), Map.of());
    }

    public record TaskState(String status, Instant until) implements Serializable {
        private static final long serialVersionUID = 1L;

        public TaskState {
            if (!List.of("done", "snoozed").contains(status)) {
                throw new IllegalArgumentException("Unsupported task state.");
            }
            if (status.equals("snoozed") && until == null) {
                throw new IllegalArgumentException("Snoozed tasks require an expiry time.");
            }
        }

        public boolean hidden(Instant now) {
            return status.equals("done") || (until != null && until.isAfter(now));
        }
    }
}
