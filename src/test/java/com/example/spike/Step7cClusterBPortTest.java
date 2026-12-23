package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;

import com.example.spike.design.api.DesignException;
import com.example.spike.design.application.DesignSecurityPolicyPortAdapter;
import com.example.spike.design.application.SequencePortAdapter;
import com.example.spike.design.application.SequenceService;
import com.example.spike.design.infrastructure.persistence.DesignSecurityPolicyRepository;
import com.example.spike.eventregistry.application.ChannelDefinitionService;
import com.example.spike.eventregistry.application.EventDefinitionService;
import com.example.spike.eventregistry.application.EventListenerPortAdapter;
import com.example.spike.eventregistry.domain.ChannelDefinition;
import com.example.spike.eventregistry.domain.EventDefinition;
import com.example.spike.form.application.FormDefinitionService;
import com.example.spike.form.application.FormReferenceCatalogAdapter;
import com.example.spike.form.infrastructure.persistence.FormDefinitionEntity;
import com.example.spike.form.infrastructure.persistence.FormDefinitionRepository;
import com.example.spike.cmmn.api.EventListenerPort;
import com.example.spike.engineshared.api.EngineException;
import com.example.spike.engineshared.api.ReferenceCatalogPort;
import com.example.spike.cmmn.application.CmmnReferenceChecker;
import com.example.spike.page.application.PageReferenceCatalogAdapter;
import com.example.spike.page.infrastructure.persistence.PageDefinitionRepository;
import org.junit.jupiter.api.Test;

/**
 * Step 7c cluster B port semantics: seed-policy asymmetry (BPMN
 * count-as-existing never writes, CMMN materialise writes the seed
 * first, hand-built stored-only), raw tenant pass-through, event
 * listener warning text/order, and sequence exception translation.
 * Behaviour pins, not new behaviour: every assertion matches the
 * pre-port code path it replaced.
 */
class Step7cClusterBPortTest {

    private static final String SEED_FORM = "loanApplication";

    @Test
    void formCatalogSeedPolicyAsymmetry() {
        FormDefinitionRepository repository =
                mock(FormDefinitionRepository.class);
        FormDefinitionService service = mock(FormDefinitionService.class);
        when(repository
                .findFirstByTenantIdAndFormKeyOrderByVersionDesc(
                        anyString(), anyString()))
                .thenReturn(Optional.empty());
        var adapter = new FormReferenceCatalogAdapter(repository, service);

        // BPMN validate: read-only, unmaterialised seed not existing.
        assertThat(adapter.resolvable("tenant-a", SEED_FORM,
                ReferenceCatalogPort.Kind.FORM,
                ReferenceCatalogPort.SeedPolicy.COUNT_AS_EXISTING))
                .isFalse();
        verify(service, never()).ensureSeed(anyString());

        // Hand-built CMMN checker: stored rows only, still no write.
        assertThat(adapter.resolvable("tenant-a", SEED_FORM,
                ReferenceCatalogPort.Kind.FORM,
                ReferenceCatalogPort.SeedPolicy.STORED_ONLY))
                .isFalse();
        verify(service, never()).ensureSeed(anyString());

        // Spring-wired CMMN validate: materialise seed first, then
        // read (repository now sees the seed row).
        when(repository
                .findFirstByTenantIdAndFormKeyOrderByVersionDesc(
                        "tenant-a", SEED_FORM))
                .thenReturn(Optional.of(mock(FormDefinitionEntity.class)));
        assertThat(adapter.resolvable("tenant-a", SEED_FORM,
                ReferenceCatalogPort.Kind.FORM,
                ReferenceCatalogPort.SeedPolicy.MATERIALISE))
                .isTrue();
        verify(service).ensureSeed("tenant-a");

        // MATERIALISE never seeds a non-seed key.
        assertThat(adapter.resolvable("tenant-a", "customForm",
                ReferenceCatalogPort.Kind.FORM,
                ReferenceCatalogPort.SeedPolicy.MATERIALISE))
                .isFalse();
        verify(service, never()).ensureSeed("customForm");
        verify(repository)
                .findFirstByTenantIdAndFormKeyOrderByVersionDesc(
                        "tenant-a", "customForm");
    }

    @Test
    void pageAndSecurityPolicyCatalogsReadRawTenant() {
        PageDefinitionRepository pages = mock(PageDefinitionRepository.class);
        when(pages.findFirstByTenantIdAndPageKeyOrderByVersionDesc(
                anyString(), anyString())).thenReturn(Optional.empty());
        var pageAdapter = new PageReferenceCatalogAdapter(pages);
        assertThat(pageAdapter.resolvable(" tenant-a ", "caseView",
                ReferenceCatalogPort.Kind.PAGE,
                ReferenceCatalogPort.SeedPolicy.STORED_ONLY)).isFalse();
        // Tenant verbatim: no trimming/normalisation in the adapter.
        verify(pages).findFirstByTenantIdAndPageKeyOrderByVersionDesc(
                " tenant-a ", "caseView");

        DesignSecurityPolicyRepository policies =
                mock(DesignSecurityPolicyRepository.class);
        when(policies.findFirstByTenantIdAndPolicyKeyOrderByVersionDesc(
                anyString(), anyString())).thenReturn(Optional.empty());
        var policyAdapter = new DesignSecurityPolicyPortAdapter(policies);
        assertThat(policyAdapter.exists(null, "policy1")).isFalse();
        verify(policies).findFirstByTenantIdAndPolicyKeyOrderByVersionDesc(
                null, "policy1");
    }

    @Test
    void checkerPolicySelectionAndStructuralNulls() {
        ReferenceCatalogPort formCatalog = mock(ReferenceCatalogPort.class);
        ReferenceCatalogPort pageCatalog = mock(ReferenceCatalogPort.class);
        when(formCatalog.resolvable(anyString(), anyString(),
                org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any())).thenReturn(true);
        when(pageCatalog.resolvable(anyString(), anyString(),
                org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any())).thenReturn(true);

        CmmnReferenceChecker handBuilt = new CmmnReferenceChecker(
                null, formCatalog, null, pageCatalog);
        assertThat(handBuilt.formExists("tenant-a", SEED_FORM)).isTrue();
        verify(formCatalog).resolvable("tenant-a", SEED_FORM,
                ReferenceCatalogPort.Kind.FORM,
                ReferenceCatalogPort.SeedPolicy.STORED_ONLY);
        assertThat(handBuilt.pageExists("tenant-a", "caseView")).isTrue();
        verify(pageCatalog).resolvable("tenant-a", "caseView",
                ReferenceCatalogPort.Kind.PAGE,
                ReferenceCatalogPort.SeedPolicy.STORED_ONLY);
        // No security-policy port wired: pre-port verdict true.
        assertThat(handBuilt.securityPolicyExists("tenant-a", "p1"))
                .isTrue();

        CmmnReferenceChecker prod = new CmmnReferenceChecker(null,
                formCatalog, null, pageCatalog, null, null, null, null,
                null, null, null);
        assertThat(prod.formExists("tenant-a", SEED_FORM)).isTrue();
        verify(formCatalog).resolvable("tenant-a", SEED_FORM,
                ReferenceCatalogPort.Kind.FORM,
                ReferenceCatalogPort.SeedPolicy.MATERIALISE);

        // No null guard for form/page, as before the port: an
        // unwired checker fails exactly as without the repository.
        CmmnReferenceChecker unwired =
                new CmmnReferenceChecker(null, null, null, null);
        assertThatThrownBy(() -> unwired.formExists("tenant-a", "f1"))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> unwired.pageExists("tenant-a", "p1"))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void eventListenerWarningsVerbatimAndOrdered() {
        EventDefinitionService events = mock(EventDefinitionService.class);
        ChannelDefinitionService channels =
                mock(ChannelDefinitionService.class);
        org.mockito.Mockito.doThrow(new IllegalStateException("missing"))
                .when(events).getRequired(anyString(), anyString(),
                        org.mockito.ArgumentMatchers.isNull());
        ChannelDefinition outbound = mock(ChannelDefinition.class);
        when(outbound.isInbound()).thenReturn(false);
        org.mockito.Mockito.doReturn(outbound).when(channels)
                .getRequired("tenant-a", "chanOut", null);
        EventDefinition undeployed = mock(EventDefinition.class);
        when(undeployed.engineStatus()).thenReturn("DRAFT");
        org.mockito.Mockito.doReturn(undeployed).when(events)
                .getRequired("tenant-a", "evtDraft", null);

        var adapter = new EventListenerPortAdapter(events, channels);
        List<String> warnings = adapter.registerListeners("tenant-a",
                List.of(
                        new EventListenerPort.Listener("n1", null, null),
                        new EventListenerPort.Listener(
                                "n2", "evtMissing", "chanOut"),
                        new EventListenerPort.Listener(
                                "n3", "evtDraft", null)));

        assertThat(warnings).containsExactly(
                "Generic event listener 'n1' has no eventKey/channelKey; "
                        + "it will never trigger",
                "Generic event listener 'n2' references event "
                        + "'evtMissing' which is not registered in this "
                        + "tenant; create and deploy the event definition "
                        + "or the listener will never trigger",
                "Generic event listener 'n2' channel 'chanOut' is "
                        + "outbound; a listener needs an inbound channel");
        // Existing but undeployed event is redeployed, no warning.
        verify(events).deploy("tenant-a", undeployed);
    }

    @Test
    void sequencePortTranslatesDesignExceptionVerbatim() {
        SequenceService service = mock(SequenceService.class);
        DesignException failure = new DesignException(
                "DESIGN_SEQUENCE_UNDEFINED", 422,
                "Sequence 'caseSequence' has no definition");
        org.mockito.Mockito.doThrow(failure).when(service)
                .requireDefined("tenant-a", "caseSequence");
        when(service.nextRequired("tenant-a", "caseSequence"))
                .thenThrow(failure);

        var adapter = new SequencePortAdapter(service);
        assertThatThrownBy(() -> adapter.requireDefined(
                "tenant-a", "caseSequence"))
                .isInstanceOf(EngineException.class)
                .satisfies(e -> {
                    EngineException me = (EngineException) e;
                    assertThat(me.getErrorCode())
                            .isEqualTo("DESIGN_SEQUENCE_UNDEFINED");
                    assertThat(me.getStatus()).isEqualTo(422);
                    assertThat(me.getMessage()).isEqualTo(
                            "Sequence 'caseSequence' has no definition");
                });
        assertThatThrownBy(() -> adapter.nextFormattedValue(
                "tenant-a", "caseSequence"))
                .isInstanceOf(EngineException.class);
    }
}
