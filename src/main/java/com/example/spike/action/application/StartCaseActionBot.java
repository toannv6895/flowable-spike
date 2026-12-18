package com.example.spike.action.application;

import java.util.LinkedHashMap;
import java.util.Map;

import com.example.spike.action.domain.ActionConstants;
import com.example.spike.modeling.application.CmmnRuntimeService;
import org.springframework.stereotype.Component;

/**
 * {@code cmmn-start-case-instance-bot} [observed]: {@code signalName}
 * is the case definition key to start; the optional {@code form.key}
 * is opened by the client first and its values arrive as the execute
 * payload variables. Case security policy and sequence allocation
 * run inside the CMMN start as usual.
 */
@Component
public class StartCaseActionBot implements ActionBot {

    private final CmmnRuntimeService cmmnRuntime;

    public StartCaseActionBot(CmmnRuntimeService cmmnRuntime) {
        this.cmmnRuntime = cmmnRuntime;
    }

    @Override
    public String botKey() {
        return ActionConstants.BOT_START_CASE;
    }

    @Override
    public Map<String, Object> execute(Context context) {
        String caseKey = context.action().signalName();
        CmmnRuntimeService.StartResult started = cmmnRuntime.start(
                context.tenant(), caseKey, context.variables(),
                context.groups(), context.userId());
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("caseInstanceId", started.caseInstanceId());
        result.put("caseDefinitionKey", started.caseDefinitionKey());
        result.put("warnings", started.warnings());
        return result;
    }
}
