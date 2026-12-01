package com.devpulse.web;

import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WebhookControllerTest {

    @Test
    void acceptsValidHmacSha256Signature() throws Exception {
        String secret = "devpulse-test-secret-2026";
        String payload = "{\"repository\":{\"full_name\":\"kunal-motwani/devpulse\"}}";
        String signature = computeHmac(payload, secret);

        assertTrue(WebhookController.verifySignature(payload, signature, secret));
    }

    @Test
    void rejectsTamperedPayloadOrWrongSecret() throws Exception {
        String secret = "devpulse-test-secret-2026";
        String payload = "{\"repository\":{\"full_name\":\"kunal-motwani/devpulse\"}}";
        String signature = computeHmac(payload, secret);

        assertFalse(WebhookController.verifySignature(payload + " ", signature, secret));
        assertFalse(WebhookController.verifySignature(payload, signature, "wrong-secret"));
        assertFalse(WebhookController.verifySignature(payload, "md5=1234", secret));
        assertFalse(WebhookController.verifySignature(payload, null, secret));
    }

    private static String computeHmac(String payload, String secret) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        byte[] digest = mac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
        return "sha256=" + HexFormat.of().formatHex(digest);
    }
}
