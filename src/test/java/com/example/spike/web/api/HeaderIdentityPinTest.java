package com.example.spike.web.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;

import com.example.spike.web.api.HeaderIdentity.Policy;
import org.junit.jupiter.api.Test;

/**
 * Step 6a M4 pin: literal semantics of every identity-header parse
 * family, written before any site delegated to HeaderIdentity.
 * These assertions describe the pre-refactor behaviour of the 15
 * inventoried parse sites (design step6 §A3); a failure here after
 * delegation means a gate's semantics changed, not a test to update.
 */
class HeaderIdentityPinTest {

    // ---- LEGACY_SET_OF (sites 1-7) ----

    @Test
    void legacySetOfBlankAndNull() {
        assertEquals(Set.of(), HeaderIdentity.parseGroups(null,
                Policy.LEGACY_SET_OF));
        assertEquals(Set.of(), HeaderIdentity.parseGroups("  ",
                Policy.LEGACY_SET_OF));
        HeaderIdentity id = HeaderIdentity.parse(null, null, null,
                Policy.LEGACY_SET_OF);
        assertNull(id.userId());
        assertNull(id.tenantId());
        assertEquals(Set.of(), id.groups());
    }

    @Test
    void legacySetOfDuplicatesThrow() {
        assertThrows(IllegalArgumentException.class,
                () -> HeaderIdentity.parseGroups("a,a",
                        Policy.LEGACY_SET_OF));
        assertThrows(IllegalArgumentException.class,
                () -> HeaderIdentity.parseGroups("a, a",
                        Policy.LEGACY_SET_OF));
    }

    @Test
    void legacySetOfEmptyTokens() {
        // Empty middle token is kept; trailing empty is dropped by
        // String.split.
        assertEquals(Set.of("a", "", "b"),
                HeaderIdentity.parseGroups("a,,b",
                        Policy.LEGACY_SET_OF));
        assertEquals(Set.of("a"),
                HeaderIdentity.parseGroups("a,",
                        Policy.LEGACY_SET_OF));
        assertEquals(Set.of("", "a"),
                HeaderIdentity.parseGroups(",a",
                        Policy.LEGACY_SET_OF));
    }

    @Test
    void legacySetOfUserTenantNotTrimmed() {
        HeaderIdentity id = HeaderIdentity.parse(" u ", " t ",
                "a,b", Policy.LEGACY_SET_OF);
        assertEquals(" u ", id.userId());
        assertEquals(" t ", id.tenantId());
        HeaderIdentity blank = HeaderIdentity.parse(" ", "",
                "a", Policy.LEGACY_SET_OF);
        assertNull(blank.userId());
        assertNull(blank.tenantId());
    }

    // ---- LEGACY_DEDUPE (site 8) ----

    @Test
    void legacyDedupeNeverThrows() {
        assertEquals(Set.of("a"),
                HeaderIdentity.parseGroups("a,a, a",
                        Policy.LEGACY_DEDUPE));
        assertEquals(Set.of("a", "", "b"),
                HeaderIdentity.parseGroups("a,,b",
                        Policy.LEGACY_DEDUPE));
        assertEquals(Set.of(), HeaderIdentity.parseGroups(null,
                Policy.LEGACY_DEDUPE));
    }

    // ---- DEDUPE_TRIM (sites 9, 10; 12/15 equivalent, not delegated) ----

    @Test
    void dedupeTrimSemantics() {
        assertEquals(Set.of("a", "b"),
                HeaderIdentity.parseGroups(" a ,b, a ,, ",
                        Policy.DEDUPE_TRIM));
        assertEquals(List.of("b", "a"),
                List.copyOf(HeaderIdentity.parseGroups("b,a,b",
                        Policy.DEDUPE_TRIM)));
        assertEquals(Set.of(), HeaderIdentity.parseGroups(" , ,",
                Policy.DEDUPE_TRIM));
        HeaderIdentity id = HeaderIdentity.parse(" u ", null, "a",
                Policy.DEDUPE_TRIM);
        assertEquals(" u ", id.userId());
        assertNull(id.tenantId());
    }

    // ---- COMMENT (site 11; 401 stays in caller) ----

    @Test
    void commentSemantics() {
        assertEquals(Set.of("a", "b"),
                HeaderIdentity.parseGroups(" a ,, b ,a",
                        Policy.COMMENT));
        assertEquals(Set.of(), HeaderIdentity.parseGroups(null,
                Policy.COMMENT));
        HeaderIdentity id = HeaderIdentity.parse(" u ", " t ",
                "a", Policy.COMMENT);
        assertEquals("u", id.userId());
        assertEquals("t", id.tenantId());
        HeaderIdentity blankTenant = HeaderIdentity.parse("u", " ",
                "a", Policy.COMMENT);
        assertNull(blankTenant.tenantId());
    }

    // ---- AUTHENTICATE_SET_OF (sites 13/14, pinned, not delegated) ----

    @Test
    void authenticateSetOfSemantics() {
        HeaderIdentity id = HeaderIdentity.parse(null, null, null,
                Policy.AUTHENTICATE_SET_OF);
        assertEquals("anonymous", id.userId());
        assertEquals("default", id.tenantId());
        assertEquals(Set.of(), id.groups());
        // Blank user/tenant are kept verbatim, spaces in tokens kept.
        HeaderIdentity blank = HeaderIdentity.parse(" ", "",
                "a, b", Policy.AUTHENTICATE_SET_OF);
        assertEquals(" ", blank.userId());
        assertEquals("", blank.tenantId());
        assertEquals(Set.of("a", " b"), blank.groups());
        assertEquals(Set.of("a", "", "b"),
                HeaderIdentity.parseGroups("a,,b",
                        Policy.AUTHENTICATE_SET_OF));
        assertThrows(IllegalArgumentException.class,
                () -> HeaderIdentity.parseGroups("a,a",
                        Policy.AUTHENTICATE_SET_OF));
        assertTrue(HeaderIdentity.parseGroups(" ",
                Policy.AUTHENTICATE_SET_OF).isEmpty());
    }
}
