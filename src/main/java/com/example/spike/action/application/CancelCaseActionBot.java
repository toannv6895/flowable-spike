package com.example.spike.action.application;

import java.util.LinkedHashMap;
import java.util.Map;

import com.example.spike.action.domain.ActionConstants;
import com.example.spike.action.domain.ActionException;
import com.example.spike.modeling.application.CmmnRuntimeService;
import org.springframework.stereotype.Component;

/**
 * {@code cmmn-cancel-case-bot} [observed]: terminates the scope case
 * instance. Availability (mappedStates/permissionGroups) is checked
 * by the execution service before dispatch.
 */
@Component
public class CancelCaseActionBot implements ActionBot {

    private final CmmnRuntimeService cmmnRuntime;

    public CancelCaseActionBot(CmmnRuntimeService cmmnRuntime) {
        this.cmmnRuntime = cmmnRuntime;
    }

    @Override
    public String botKey() {
        return ActionConstants.BOT_CANCEL_CASE;
    }

    @Override
    public Map<String, Object> execute(Context context) {
        if (context.scope() == null
                || !ActionConstants.SCOPE_CMMN.equals(
                        context.scope().scopeType())) {
            throw new ActionException(
                    ActionConstants.ERR_NOT_APPLICABLE, 422,
                    "Action " + context.action().key()
                            + " needs a cmmn scopeId (case instance id)");
        }
        Map<String, Object> terminated = cmmnRuntime.terminateCase(
                context.tenant(), context.scope().scopeId());
        Map<String, Object> result = new LinkedHashMap<>(terminated);
        result.put("caseInstanceId", context.scope().scopeId());
        return result;
    }
}
