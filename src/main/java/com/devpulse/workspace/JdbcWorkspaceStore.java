package com.devpulse.workspace;

import java.io.IOException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Base64;

/** PostgreSQL storage for the standalone runtime. Supply the JDBC driver on the classpath. */
public final class JdbcWorkspaceStore implements WorkspaceStore {
    private final String url;
    private final String user;
    private final String password;

    public JdbcWorkspaceStore(String url, String user, String password) throws SQLException {
        if (!url.startsWith("jdbc:postgresql:")) {
            throw new IllegalArgumentException("The standalone JDBC store requires PostgreSQL.");
        }
        this.url = url;
        this.user = user;
        this.password = password;
        try (Connection connection = connect();
             PreparedStatement statement = connection.prepareStatement(
                     "CREATE TABLE IF NOT EXISTS devpulse_workspace (owner_id VARCHAR(120) PRIMARY KEY, payload TEXT NOT NULL)")) {
            statement.execute();
        }
    }

    private Connection connect() throws SQLException {
        return DriverManager.getConnection(url, user, password);
    }

    @Override
    public Workspace load(String owner) {
        try (Connection connection = connect();
             PreparedStatement statement = connection.prepareStatement("SELECT payload FROM devpulse_workspace WHERE owner_id = ?")) {
            statement.setString(1, owner);
            try (ResultSet result = statement.executeQuery()) {
                if (result.next()) {
                    return WorkspaceCodec.decode(Base64.getDecoder().decode(result.getString(1)));
                }
                return new Workspace();
            }
        } catch (SQLException | IOException exception) {
            throw new IllegalStateException("Database workspace could not be read.", exception);
        }
    }

    @Override
    public void save(String owner, Workspace workspace) {
        try (Connection connection = connect();
             PreparedStatement statement = connection.prepareStatement(
                     "INSERT INTO devpulse_workspace (owner_id, payload) VALUES (?, ?) "
                     + "ON CONFLICT (owner_id) DO UPDATE SET payload = EXCLUDED.payload")) {
            statement.setString(1, owner);
            statement.setString(2, Base64.getEncoder().encodeToString(WorkspaceCodec.encode(workspace)));
            statement.executeUpdate();
        } catch (SQLException | IOException exception) {
            throw new IllegalStateException("Database workspace could not be saved.", exception);
        }
    }

    @Override
    public String description() {
        return "PostgreSQL via JDBC";
    }
}
