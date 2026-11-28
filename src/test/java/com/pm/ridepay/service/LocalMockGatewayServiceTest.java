package com.pm.ridepay.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class LocalMockGatewayServiceTest {

    private final LocalMockGatewayService gateway =
            new LocalMockGatewayService(new QrImageStore());

    private static final String PAYLOAD =
            "{\"event\":\"qr_code.credited\",\"payload\":{\"amount\":2000}}";

    // Computed independently (Python, HMAC-SHA256, secret "local-dev-shared-secret")
    private static final String VALID_SIGNATURE =
            "367969d8f23401dfe3788ef954e30aa1f08d008e773b078232a9b6e6efe5ea1e";

    @Test
    @DisplayName("a correctly signed payload is accepted")
    void validSignatureIsAccepted() {
        assertThat(gateway.verifyWebhookSignature(PAYLOAD, VALID_SIGNATURE)).isTrue();
    }

    @Test
    @DisplayName("a payload changed after signing is rejected")
    void alteredPayloadIsRejected() {
        String altered = PAYLOAD.replace("2000", "9000");

        assertThat(gateway.verifyWebhookSignature(altered, VALID_SIGNATURE)).isFalse();
    }

    @Test
    @DisplayName("a wrong signature is rejected")
    void wrongSignatureIsRejected() {
        assertThat(gateway.verifyWebhookSignature(PAYLOAD, "0".repeat(64))).isFalse();
    }

    @Test
    @DisplayName("an empty signature is rejected")
    void emptySignatureIsRejected() {
        assertThat(gateway.verifyWebhookSignature(PAYLOAD, "")).isFalse();
    }
}