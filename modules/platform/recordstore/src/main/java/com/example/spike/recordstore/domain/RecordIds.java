package com.example.spike.recordstore.domain;

import java.security.SecureRandom;
import java.util.UUID;

/** UUIDv7 sinh ở app: thứ tự thời gian cho locality chỉ mục (GĐ0). */
public final class RecordIds {

    private static final SecureRandom RANDOM = new SecureRandom();

    private RecordIds() {
    }

    public static UUID newUuidV7() {
        long millis = System.currentTimeMillis();
        long randA = RANDOM.nextLong() & 0x0FFFL;
        long msb = (millis << 16) | 0x7000L | randA;
        long lsb = (RANDOM.nextLong() & 0x3FFF_FFFF_FFFF_FFFFL)
                | 0x8000_0000_0000_0000L;
        return new UUID(msb, lsb);
    }
}
