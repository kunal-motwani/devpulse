package com.devpulse.workspace;

public interface WorkspaceStore {
    Workspace load(String owner);

    void save(String owner, Workspace workspace);

    String description();
}
