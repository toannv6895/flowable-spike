package com.example.spike.web.api;

import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.net.InetAddress;
import java.net.URI;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;

/** Pinned target TTL: an old guard check cannot be sent. */
class EgressTargetTest {

    @Test
    void expiredTargetIsRefused() throws Exception {
        EgressTarget target = new EgressTarget(
                URI.create("https://api.example.com/"),
                "api.example.com", 443,
                List.of(InetAddress.getByAddress(
                        new byte[] { 93, (byte) 184, (byte) 216, 34 })),
                EgressPolicy.TrustClass.USER_DEFINED,
                Instant.now().minusSeconds(31));
        assertThrows(IOException.class, target::claim);
    }
}
