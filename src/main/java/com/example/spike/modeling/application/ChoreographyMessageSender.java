package com.example.spike.modeling.application;

import java.util.LinkedHashMap;
import java.util.Map;

import org.flowable.bpmn.model.TaskWithFieldExtensions;
import org.flowable.engine.delegate.DelegateExecution;
import org.flowable.engine.delegate.JavaDelegate;
import org.springframework.stereotype.Component;

/**
 * Send side of a compiled choreography task (see
 * {@link ChoreographyCompiler}): records the message exchange on the
 * process instance ({@code __choreo_<taskId>_sent} = message name,
 * plus participant/receiver when modeled) and passes the token to the
 * paired receive task, which waits for the external participant's
 * delivery to be correlated ({@code messageEventReceived}). The
 * modeled {@code messageName}/{@code participantName}/
 * {@code receiverName} arrive as flowable field extensions.
 */
@Component(ChoreographyMessageSender.BEAN_NAME)
public class ChoreographyMessageSender implements JavaDelegate {

    public static final String BEAN_NAME = "choreographyMessageSender";

    @Override
    public void execute(DelegateExecution execution) {
        Map<String, String> fields = new LinkedHashMap<>();
        if (execution.getCurrentFlowElement() instanceof TaskWithFieldExtensions task) {
            task.getFieldExtensions().forEach(field -> fields.put(
                    field.getFieldName(),
                    field.getExpression() != null
                            ? field.getExpression() : field.getStringValue()));
        }
        String prefix = "__choreo_"
                + execution.getCurrentActivityId().replaceAll("[^A-Za-z0-9_]", "_");
        execution.setVariable(prefix + "_sent", fields.get("messageName"));
        if (fields.get("participantName") != null) {
            execution.setVariable(prefix + "_participant",
                    fields.get("participantName"));
        }
        if (fields.get("receiverName") != null) {
            execution.setVariable(prefix + "_receiver",
                    fields.get("receiverName"));
        }
    }
}
