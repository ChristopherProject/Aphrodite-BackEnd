package it.adrian.code.util;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TrustedProxyUtilTest {

    @Test
    void loopbackTrustedWhenNoCidrsConfigured() {
        assertTrue(TrustedProxyUtil.isTrustedProxy("127.0.0.1", ""));
        assertFalse(TrustedProxyUtil.isTrustedProxy("8.8.8.8", ""));
    }

    @Test
    void cidrMatch() {
        assertTrue(TrustedProxyUtil.isTrustedProxy("10.1.2.3", "10.0.0.0/8"));
        assertFalse(TrustedProxyUtil.isTrustedProxy("11.0.0.1", "10.0.0.0/8"));
    }

    @Test
    void exactIpMatch() {
        assertTrue(TrustedProxyUtil.isTrustedProxy("203.0.113.5", "203.0.113.5"));
    }
}
