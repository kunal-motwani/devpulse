package com.devpulse.workspace;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.ObjectInputFilter;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;

/** Native serialization is limited to application-created workspace snapshots. */
public final class WorkspaceCodec {
    private static final int MAX_BYTES = 16 * 1024 * 1024;

    private WorkspaceCodec() {
    }

    public static byte[] encode(Workspace workspace) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ObjectOutputStream output = new ObjectOutputStream(bytes)) {
            output.writeObject(workspace);
        }
        if (bytes.size() > MAX_BYTES) {
            throw new IOException("Workspace exceeds the storage limit.");
        }
        return bytes.toByteArray();
    }

    public static Workspace decode(byte[] bytes) throws IOException {
        if (bytes.length > MAX_BYTES) {
            throw new IOException("Workspace exceeds the storage limit.");
        }
        try (ObjectInputStream input = new ObjectInputStream(new ByteArrayInputStream(bytes))) {
            input.setObjectInputFilter(ObjectInputFilter.Config.createFilter(
                    "maxdepth=30;maxrefs=200000;maxbytes=16777216;maxarray=100000;"
                    + "com.devpulse.domain.Activity;com.devpulse.workspace.*;java.lang.*;java.time.*;java.util.*;!*"));
            Object value = input.readObject();
            if (!(value instanceof Workspace workspace)) {
                throw new IOException("File does not contain a DevPulse workspace.");
            }
            return workspace;
        } catch (ClassNotFoundException exception) {
            throw new IOException("Workspace version is unsupported.", exception);
        }
    }
}
