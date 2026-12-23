package com.example.spike;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import com.example.spike.org.api.OrgProfileSync.ProfileData;
import com.example.spike.org.application.OrgProfileSyncAdapter;
import com.example.spike.org.infrastructure.persistence.DelegateRuleRepository;
import com.example.spike.org.infrastructure.persistence.OrgUnitRepository;
import com.example.spike.org.infrastructure.persistence.UserPositionRepository;
import com.example.spike.org.infrastructure.persistence.UserProfile;
import org.junit.jupiter.api.Test;

/**
 * Step 6a A5 pin: OrgProfileSync save semantics — idempotent re-save,
 * repeated tombstone, cross-tenant id isolation, and the effective
 * manager override rule carried by ProfileData.
 */
class OrgProfileSyncPinTest {

    private OrgProfileSyncAdapter adapter(List<UserProfile> store) {
        return new OrgProfileSyncAdapter(
                IdentityDirectoryTest.inMemoryProfiles(store),
                mock(OrgUnitRepository.class),
                mock(DelegateRuleRepository.class),
                mock(UserPositionRepository.class));
    }

    @Test
    void saveProfileTwiceSameDtoSameRowAndTombstoneRepeats() {
        List<UserProfile> store = new ArrayList<>();
        var sync = adapter(store);
        var dto = ProfileData.newProfile("default", "an@corp")
                .withDisplayName("An").withSource("scim");
        var first = sync.saveProfile(dto);
        var second = sync.saveProfile(first);
        assertEquals(first.id(), second.id());
        assertEquals(1, store.size());
        var tombstone = sync.saveProfile(second.withActive(false));
        var tombstoneAgain = sync.saveProfile(tombstone);
        assertEquals(tombstone.id(), tombstoneAgain.id());
        assertFalse(tombstoneAgain.active());
        assertEquals(1, store.size());
        assertEquals("An", sync.profileByUserId("default", "an@corp")
                .orElseThrow().displayName());
    }

    @Test
    void saveProfileWithForeignTenantIdDoesNotOverwriteOtherTenant() {
        List<UserProfile> store = new ArrayList<>();
        var sync = adapter(store);
        var mine = sync.saveProfile(ProfileData.newProfile("default", "an")
                .withDisplayName("Mine"));
        // Same row id, different tenant: must not touch the default row.
        var foreign = new ProfileData(mine.id(), "other", "an", "Hijack",
                null, null, null, null, null, true, null, null, null, null,
                null, null, null, null);
        sync.saveProfile(foreign);
        assertEquals("Mine", sync.profileByUserId("default", "an")
                .orElseThrow().displayName());
        assertTrue(sync.profileById("other", mine.id()).isEmpty()
                || !"Hijack".equals(sync.profileById("default", mine.id())
                        .orElseThrow().displayName()));
    }

    @Test
    void effectiveManagerOverrideRuleMatchesEntityGetter() {
        Instant future = Instant.now().plusSeconds(3600);
        Instant past = Instant.now().minusSeconds(3600);
        var base = ProfileData.newProfile("default", "an")
                .withManagerUserId("idp-manager");
        assertEquals("idp-manager", base.effectiveManagerUserId());
        var overridden = new ProfileData(null, "default", "an", null, null,
                null, "idp-manager", "local-manager", future, true, null,
                null, null, null, null, null, null, null);
        assertEquals("local-manager", overridden.effectiveManagerUserId());
        var expired = new ProfileData(null, "default", "an", null, null,
                null, "idp-manager", "local-manager", past, true, null,
                null, null, null, null, null, null, null);
        assertEquals("idp-manager", expired.effectiveManagerUserId());
        var openEnded = new ProfileData(null, "default", "an", null, null,
                null, "idp-manager", "local-manager", null, true, null,
                null, null, null, null, null, null, null);
        assertEquals("local-manager", openEnded.effectiveManagerUserId());
        var blankOverride = new ProfileData(null, "default", "an", null,
                null, null, "idp-manager", "  ", future, true, null, null,
                null, null, null, null, null, null);
        assertEquals("idp-manager", blankOverride.effectiveManagerUserId());
    }
}
