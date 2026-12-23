package com.example.spike.action.application;

import java.util.Map;
import java.util.Set;

import com.example.spike.action.application.ActionDefinitionService.ActionModel;
import com.example.spike.action.application.ActionScopeResolver.ScopeInfo;

/**
 * One action bot handler, registered by {@code botKey}. Bots without
 * a handler (inject-subprocess, custom bots) are not faked: execution
 * fails 422 {@code ACTION_BOT_UNSUPPORTED} until a handler is
 * registered in code.
 */
public interface ActionBot {

    String botKey();

    Map<String, Object> execute(Context context);

    /** Everything a bot needs: caller, definition, scope, payload. */
    record Context(String tenant, String userId, Set<String> groups,
                   ActionModel action, ScopeInfo scope,
                   Map<String, Object> variables) {
    }
}
