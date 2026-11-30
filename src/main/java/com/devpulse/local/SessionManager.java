package com.devpulse.local;

import java.security.SecureRandom;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public final class SessionManager {
    private final Map<String, Session> sessions = new ConcurrentHashMap<>();
    private final SecureRandom random = new SecureRandom();

    public String randomToken() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    public Session get(String cookie) {
        sessions.entrySet().removeIf(entry -> entry.getValue().expires.isBefore(Instant.now()));
        if (cookie == null) {
            return null;
        }
        for (String item : cookie.split(";")) {
            String[] pair = item.trim().split("=", 2);
            if (pair.length == 2 && pair[0].equals("DEVPULSE_SESSION")) {
                return sessions.get(pair[1]);
            }
        }
        return null;
    }

    public Session create() {
        if (sessions.size() >= 1000) {
            throw new IllegalStateException("Local session limit reached. Restart the application.");
        }
        Session session = new Session(randomToken(), randomToken());
        sessions.put(session.id, session);
        return session;
    }

    public Session authenticate(Session old, String owner, String login, String token) {
        sessions.remove(old.id);
        Session replacement = create();
        replacement.owner = owner;
        replacement.login = login;
        replacement.token = token;
        return replacement;
    }

    public void remove(Session session) {
        sessions.remove(session.id);
    }

    public static final class Session {
        public final String id;
        public final String csrf;
        public final Instant expires = Instant.now().plus(8, ChronoUnit.HOURS);
        public volatile String owner = "demo";
        public volatile String login = "Demo workspace";
        public volatile String token = "";
        public volatile String oauthState = "";
        public volatile Instant oauthStarted = Instant.EPOCH;
        public volatile String notice = "";

        private Session(String id, String csrf) {
            this.id = id;
            this.csrf = csrf;
        }

        public boolean demo() {
            return owner.equals("demo");
        }
    }
}
