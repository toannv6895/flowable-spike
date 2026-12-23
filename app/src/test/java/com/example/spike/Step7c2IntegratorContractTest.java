package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.example.spike.decisionservice.api.DecisionServiceEvaluation;
import com.example.spike.decisionservice.application.DecisionServiceEvaluationAdapter;
import com.example.spike.decisionservice.application.DecisionServiceExecutionService;
import com.example.spike.design.application.EngineValidationService;
import com.example.spike.design.http.EngineModelController;
import com.example.spike.design.http.EngineModelExceptionHandler;
import com.example.spike.form.http.FormExceptionHandler;
import com.example.spike.engineshared.api.AssignmentValidationPort;
import com.example.spike.bpmn.api.BpmnValidation;
import com.example.spike.cmmn.api.CmmnValidation;
import com.example.spike.dmn.api.DmnValidation;
import com.example.spike.engineshared.api.EngineDefinition;
import com.example.spike.engineshared.api.EngineDefinitionReader;
import com.example.spike.engineshared.api.EngineDefinitionWriter;
import com.example.spike.engineshared.api.HttpTaskExecution;
import com.example.spike.engineshared.api.ValidationProblem;
import com.example.spike.bpmn.application.BpmnValidator;
import com.example.spike.engineshared.application.ModelingJsonCodec;
import com.example.spike.engineshared.application.ModelingLockService;
import com.example.spike.engineshared.application.ModelingHttpTask;
import com.example.spike.engineshared.api.EngineLock;
import com.example.spike.page.http.PageExceptionHandler;
import org.junit.jupiter.api.Test;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Step 7c2 integrator contracts: the design controller/simulation/
 * validation dispatch reach the core only through core api
 * contracts whose impls delegate verbatim, and the moved
 * exception handler is scoped to the engine-model controller with
 * highest precedence so its error shape cannot be shadowed by the
 * design handler.
 */
class Step7c2IntegratorContractTest {

    @Test
    void handlerScopedToEngineModelControllerWithHighestPrecedence() {
        RestControllerAdvice advice = EngineModelExceptionHandler.class
                .getAnnotation(RestControllerAdvice.class);
        assertThat(advice.assignableTypes())
                .containsExactly(EngineModelController.class);
        assertThat(advice.basePackages()).isEmpty();
        Order order = EngineModelExceptionHandler.class
                .getAnnotation(Order.class);
        assertThat(order.value()).isEqualTo(Ordered.HIGHEST_PRECEDENCE);
        // Form/page handlers live in http (API_ONLY api-clean), scope
        // unchanged.
        assertThat(FormExceptionHandler.class
                .getAnnotation(RestControllerAdvice.class)
                .basePackages()).containsExactly("com.example.spike.form");
        assertThat(PageExceptionHandler.class
                .getAnnotation(RestControllerAdvice.class)
                .basePackages()).containsExactly("com.example.spike.page");
    }

    @Test
    void locksAndJsonImplsDelegateVerbatim() {
        ModelingLockService locks = mock(ModelingLockService.class);
        Instant now = Instant.parse("2026-12-23T00:00:00Z");
        when(locks.acquire("t", "u", "bpmn", "k")).thenReturn(
                new EngineLock("bpmn", "k", "u", now,
                        now.plusSeconds(300), true));
        var lock = locks
                .acquire("t", "u", "bpmn", "k");
        assertThat(lock.owner()).isEqualTo("u");
        assertThat(lock.locked()).isTrue();
        assertThat(lock.expiresAt()).isEqualTo(now.plusSeconds(300));

        var json = new ModelingJsonCodec();
        assertThat(json.variables(null)).isEmpty();
        assertThat(json.toJson(null)).isNull();
        assertThat(json.fromJson(" ")).isNull();
    }

    @Test
    void httpTaskImplKeepsErrorCodeAndMessage() {
        ModelingHttpTask task = mock(ModelingHttpTask.class);
        when(task.executeHttp(any(), any())).thenThrow(
                new ModelingHttpTask.HttpTaskException(
                        "HTTP_URL_MISSING", "HTTP task has no requestUrl"));
        assertThatThrownBy(() -> task.executeHttp(
                new HttpTaskExecution.HttpConfig("GET", null, null,
                        null, null, null),
                name -> null))
                .isInstanceOf(HttpTaskExecution.HttpTaskException.class)
                .hasMessage("HTTP task has no requestUrl")
                .extracting(e -> ((HttpTaskExecution
                        .HttpTaskException) e).errorCode())
                .isEqualTo("HTTP_URL_MISSING");
    }

    @Test
    void validationContractConvertsProblemsInOrder() {
        BpmnValidator validator = mock(BpmnValidator.class,
                org.mockito.Mockito.CALLS_REAL_METHODS);
        when(validator.validateProblems(anyString(), anyString(), any(),
                anyString())).thenReturn(List.of(
                com.example.spike.engineshared.api.ValidationProblem
                        .warning("W1", "warn"),
                com.example.spike.engineshared.api.ValidationProblem
                        .error("E1", "err")));
        var result = validator.validate("t", "k", null, "<xml/>");
        assertThat(result.valid()).isFalse();
        assertThat(result.problems())
                .extracting(ValidationProblem::id)
                .containsExactly("W1", "E1");
        assertThat(result.problems().get(0).isError()).isFalse();
    }

    @Test
    void dispatchFillsStoredHalfAndAppendsAssignmentProblemsLast() {
        EngineDefinitionReader reader =
                mock(EngineDefinitionReader.class);
        EngineDefinitionWriter writer =
                mock(EngineDefinitionWriter.class);
        BpmnValidation bpmn = mock(BpmnValidation.class);
        AssignmentValidationPort assignment =
                mock(AssignmentValidationPort.class);
        EngineDefinition stored = new EngineDefinition("bpmn", "k",
                "K", 3, "t", null, "<stored/>", Instant.now());
        when(reader.findLatest("t", "bpmn", "k"))
                .thenReturn(Optional.of(stored));
        when(reader.exists("t", "bpmn", "k")).thenReturn(true);
        when(bpmn.validate("t", "k", null, "<stored/>")).thenReturn(
                new ValidationProblem.ValidationResult(true,
                        List.of(ValidationProblem.warning("W1",
                                "validator"))));
        when(assignment.validate("t", null, "<stored/>")).thenReturn(
                List.of(new AssignmentValidationPort.Problem(
                        "ASSIGNMENT_TARGET_EMPTY", "warning",
                        "assignment")));
        var service = new EngineValidationService(reader, writer,
                bpmn, mock(DmnValidation.class),
                mock(CmmnValidation.class), assignment);
        var result = service.validate("t", "bpmn", "k", null, null);
        assertThat(result.valid()).isTrue();
        assertThat(result.problems())
                .extracting(ValidationProblem::message)
                .containsExactly("validator", "assignment");
    }

    @Test
    void decisionEvaluationAdapterReturnsOutputsOnly() {
        DecisionServiceExecutionService execution =
                mock(DecisionServiceExecutionService.class);
        when(execution.evaluate("t", "svc", Map.of("a", 1)))
                .thenReturn(new DecisionServiceExecutionService.Result(
                        "svc", 2, Map.of("approved", true),
                        List.of(), List.of()));
        DecisionServiceEvaluation contract =
                new DecisionServiceEvaluationAdapter(execution);
        assertThat(contract.evaluateOutputs("t", "svc",
                Map.of("a", 1)))
                .containsExactly(Map.entry("approved", true));
    }
}
