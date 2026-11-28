package com.pm.ridepay.security;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.AssertionsForClassTypes.assertThat;

public class JwtTokenProviderTest {


    private static final String SECRET = "unit-test-secret-key-that-is-at-least-32-bytes-long";
    private static final String OTHER_SECRET= "another-secret-key-that-is-also-at-least-32-bytes";


    private JwtTokenProvider provider(String secret, long expirationMs){
        JwtTokenProvider provider = new JwtTokenProvider();
        ReflectionTestUtils.setField(provider, "secret", secret);
        ReflectionTestUtils.setField(provider, "expirationMs", expirationMs);
        return provider;
    }

    @Test
    @DisplayName("a fresh token is valid and carries the driver id")
    void freshTokenRoundTrips() {
        JwtTokenProvider provider = provider(SECRET, 60_000L);

        String token = provider.generateToken(42L);

        assertThat(provider.validateToken(token)).isTrue();
        assertThat(provider.getDriverIdFromToken(token)).isEqualTo(42L);
    }


    @Test
    @DisplayName("an expired token is rejected")
    void expiredTokenIsRejected() {
        JwtTokenProvider provider = provider(SECRET, -1_000L);

        String token = provider.generateToken(42L);

        assertThat(provider.validateToken(token)).isFalse();
    }

    @Test
    @DisplayName("a token whose pyload was edited is rejected")
    void tamperedTokenIsRejected(){
        JwtTokenProvider provider=provider(SECRET, 60_000L);
        String[] parts=provider.generateToken(42L).split("\\.");
        char original = parts[1].charAt(5);
        String editedPayload = parts[1].substring(0, 5) + (original == 'a'?'b':'a') + parts[1].substring(6);

        String forged=parts[0]+"."+editedPayload+"."+parts[2];

        assertThat(provider.validateToken(forged)).isFalse();
    }

    @Test
    @DisplayName("a token signed with a different secret is rejected")
    void tokenFromAnotherSecretIsRejected(){
        String token = provider(OTHER_SECRET, 60_000L).generateToken(42L);

        assertThat(provider(SECRET, 60_000L).validateToken(token)).isFalse();
    }

    @Test
    @DisplayName("garbage text is rejected")
    void garbageIsRejected() {
        assertThat(provider(SECRET, 60_000L).validateToken("not-a-jwt")).isFalse();
    }

}
