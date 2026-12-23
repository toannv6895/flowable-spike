package com.example.spike.sla.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.text.Normalizer;

import org.junit.jupiter.api.Test;

/**
 * F-5-12 regression: separation-of-duties comparisons run on
 * canonical principals, so a spelling variant of the requester is
 * still the requester. These pins describe the interim defensive
 * canonicalisation (strip + NFC + case-fold, missing actor =
 * system); replacing it with an IdP subject must keep every
 * same-principal assertion here true.
 */
class SlaAccessControlCanonicalPrincipalTest {

    @Test
    void caseVariantsAreTheSamePrincipal() {
        assertThat(SlaAccessControl.samePrincipal("olivia", "OLIVIA"))
                .isTrue();
        assertThat(SlaAccessControl.samePrincipal("olivia", "oLiViA"))
                .isTrue();
        assertThat(SlaAccessControl.canonicalPrincipal("OLIVIA"))
                .isEqualTo("olivia");
    }

    @Test
    void surroundingWhitespaceIsTheSamePrincipal() {
        assertThat(SlaAccessControl.samePrincipal("olivia", " olivia"))
                .isTrue();
        assertThat(SlaAccessControl.samePrincipal("olivia ", "\tolivia\n"))
                .isTrue();
    }

    @Test
    void unicodeCompositionVariantsAreTheSamePrincipal() {
        String nfc = Normalizer.normalize("renée", Normalizer.Form.NFC);
        String nfdUpper = Normalizer.normalize("RENÉE",
                Normalizer.Form.NFD);
        assertThat(nfc).isNotEqualTo(nfdUpper);
        assertThat(SlaAccessControl.samePrincipal(nfc, nfdUpper))
                .isTrue();
    }

    @Test
    void sharpSFoldsToDoubleS() {
        assertThat(SlaAccessControl.samePrincipal("straße", "STRASSE"))
                .isTrue();
    }

    @Test
    void missingActorIsTheSystemPrincipal() {
        assertThat(SlaAccessControl.samePrincipal(null, "system"))
                .isTrue();
        assertThat(SlaAccessControl.samePrincipal("", " SYSTEM "))
                .isTrue();
        assertThat(SlaAccessControl.samePrincipal(null, "olivia"))
                .isFalse();
    }

    @Test
    void differentPeopleStayDifferent() {
        assertThat(SlaAccessControl.samePrincipal("olivia", "bob"))
                .isFalse();
        // No tenant-suffix merging: that equivalence is an identity
        // decision nobody has made, so it must not appear here.
        assertThat(SlaAccessControl.samePrincipal("olivia",
                "olivia@tenant")).isFalse();
    }
}
