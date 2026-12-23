package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Field;

import com.example.spike.engineshared.api.SlaReferencePort;
import com.example.spike.bpmn.application.BpmnValidator;
import com.example.spike.cmmn.application.CmmnReferenceChecker;
import com.example.spike.sla.application.SlaReferencePortAdapter;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;

/**
 * Step 5 boot evidence (adversarial C6): the full context starts
 * with exactly one {@link SlaReferencePort} bean (the sla adapter,
 * no bean cycle, no ambiguous second bean), and both production
 * validators are wired with that same non-null port — the CMMN
 * checker in its materialising (production) mode
 * ({@code materialiseSeed}: the Spring-wired checker materialises
 * the SLA and form seeds, hand-built checkers read stored rows
 * only).
 */
@SpringBootTest
class Step5ContextTest {

    @Autowired private ApplicationContext context;
    @Autowired private BpmnValidator bpmnValidator;
    @Autowired private CmmnReferenceChecker cmmnReferenceChecker;

    @Test
    void contextWiresSlaReferencePortExactlyOnce() throws Exception {
        var ports = context.getBeansOfType(SlaReferencePort.class);
        assertThat(ports).hasSize(1);
        SlaReferencePort port = ports.values().iterator().next();
        assertThat(port).isInstanceOf(SlaReferencePortAdapter.class);

        assertThat(field(bpmnValidator, "slaReferencePort"))
                .isSameAs(port);
        assertThat(field(cmmnReferenceChecker, "slaReferencePort"))
                .isSameAs(port);
        assertThat(field(cmmnReferenceChecker, "materialiseSeed"))
                .isEqualTo(true);
    }

    private static Object field(Object target, String name)
            throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(target);
    }
}
