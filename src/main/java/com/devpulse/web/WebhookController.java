package com.devpulse.web;

import com.devpulse.sync.SyncService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class WebhookController {
    private static final Logger LOG = LoggerFactory.getLogger(WebhookController.class);
    private static final String HMAC_SHA256 = "HmacSHA256";

    private final SyncService syncService;
    private final ObjectMapper mapper;
    private final String webhookSecret;

    public WebhookController(SyncService syncService,
                             ObjectMapper mapper,
                             @Value("${devpulse.webhook.secret:}") String webhookSecret) {
        this.syncService = syncService;
        this.mapper = mapper;
        this.webhookSecret = webhookSecret != null ? webhookSecret.trim() : "";
    }

    @PostMapping(value = "/api/webhooks/github", consumes = "application/json", produces = "application/json")
    public ResponseEntity<Map<String, Object>> receiveGitHubWebhook(
            @RequestHeader(value = "X-GitHub-Event", defaultValue = "unknown") String event,
            @RequestHeader(value = "X-GitHub-Delivery", defaultValue = "") String deliveryId,
            @RequestHeader(value = "X-Hub-Signature-256", required = false) String signature,
            @RequestBody String rawPayload) {

        if (!webhookSecret.isEmpty() && !verifySignature(rawPayload, signature, webhookSecret)) {
            LOG.warn("Rejected GitHub webhook {} (event={}) due to invalid HMAC-SHA256 signature", deliveryId, event);
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of(
                            "accepted", false,
                            "error", "Invalid or missing X-Hub-Signature-256 header."
                    ));
        }

        String repoName = "";
        try {
            JsonNode root = mapper.readTree(rawPayload);
            repoName = root.path("repository").path("full_name").asText("");
        } catch (Exception ex) {
            return ResponseEntity.badRequest().body(Map.of(
                    "accepted", false,
                    "error", "Malformed JSON webhook payload."
            ));
        }

        List<String> targets = syncService.handleWebhookEvent(event, repoName, deliveryId, true);
        LOG.info("Accepted GitHub webhook event='{}' repo='{}' delivery='{}' -> queued sync for {} owner(s)",
                event, repoName, deliveryId, targets.size());

        Map<String, Object> body = new HashMap<>();
        body.put("accepted", true);
        body.put("event", event);
        body.put("repository", repoName);
        body.put("deliveryId", deliveryId);
        body.put("queuedOwners", targets);

        HttpStatus status = "ping".equalsIgnoreCase(event) ? HttpStatus.OK : HttpStatus.ACCEPTED;
        return ResponseEntity.status(status).body(body);
    }

    @GetMapping(value = "/api/sync/status", produces = "application/json")
    public Map<String, Object> syncStatus() {
        Map<String, Object> status = new HashMap<>();
        status.put("autoSyncEnabled", syncService.isAutoSyncEnabled());
        status.put("intervalMs", syncService.getIntervalMs());
        status.put("lastAutoSyncAt", syncService.getLastAutoSyncAt() != null ? syncService.getLastAutoSyncAt().toString() : null);
        status.put("lastAutoSyncSummary", syncService.getLastAutoSyncSummary());
        status.put("webhookSecretConfigured", !webhookSecret.isEmpty());
        status.put("totalWebhookDeliveries", syncService.getTotalWebhookDeliveries());
        status.put("recentEvents", syncService.getRecentEvents(15));
        return status;
    }

    public static boolean verifySignature(String rawPayload, String signatureHeader, String secret) {
        if (rawPayload == null || signatureHeader == null || secret == null || secret.isEmpty()) {
            return false;
        }
        if (!signatureHeader.startsWith("sha256=")) {
            return false;
        }
        try {
            Mac mac = Mac.getInstance(HMAC_SHA256);
            SecretKeySpec keySpec = new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), HMAC_SHA256);
            mac.init(keySpec);
            byte[] computed = mac.doFinal(rawPayload.getBytes(StandardCharsets.UTF_8));
            String expected = "sha256=" + HexFormat.of().formatHex(computed);
            // Constant-time comparison prevents cryptographic timing side-channel attacks
            return MessageDigest.isEqual(
                    expected.getBytes(StandardCharsets.UTF_8),
                    signatureHeader.trim().getBytes(StandardCharsets.UTF_8)
            );
        } catch (Exception ex) {
            return false;
        }
    }
}
