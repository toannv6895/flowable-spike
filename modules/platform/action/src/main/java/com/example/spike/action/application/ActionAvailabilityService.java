package com.example.spike.action.application;

import java.util.List;
import java.util.Set;

import com.example.spike.action.application.ActionDefinitionService.ActionModel;
import com.example.spike.action.application.ActionScopeResolver.ScopeInfo;
import org.springframework.stereotype.Service;

/**
 * Decides whether an action is available to a caller in a context
 * [observed fields, inferred semantics]: scopeType/global, channel,
 * mappedTypes (definition keys), mappedStates, permissionGroups and
 * permissionUserIdentityLinkTypes. Empty mapped/permission lists
 * mean "applies to all". The same check backs the Work menu and
 * execute-time enforcement, so a hidden action cannot be executed
 * by guessing its key.
 */
@Service
public class ActionAvailabilityService {

    public static final String ADMIN_GROUP = "admin";

    /** Menu query context; null fields mean "not constrained". */
    public record Query(String scopeType, String definitionKey,
                        String state, String channel,
                        ScopeInfo scope) {
    }

    public List<ActionModel> available(String tenant, String userId,
                                       Set<String> groups, Query query,
                                       List<ActionModel> actions) {
        return actions.stream()
                .filter(action -> isAvailable(action, userId, groups,
                        query))
                .toList();
    }

    public boolean isAvailable(ActionModel action, String userId,
                               Set<String> groups, Query query) {
        return unavailableReason(action, userId, groups, query) == null;
    }

    /** Null when available; otherwise why not (for execute errors). */
    public String unavailableReason(ActionModel action, String userId,
                                    Set<String> groups, Query query) {
        Set<String> callerGroups = groups == null ? Set.of() : groups;
        String scopeType = query.scope() != null
                ? query.scope().scopeType() : query.scopeType();
        if (scopeType != null && !scopeType.isBlank()) {
            if (action.scopeType() != null
                    && !action.scopeType().equals(scopeType)) {
                return "scopeType " + action.scopeType()
                        + " does not match " + scopeType;
            }
            if (action.scopeType() == null && !action.global()) {
                // App-level action (e.g. start-case): not an instance
                // menu entry unless marked global.
                return "action is not global";
            }
        } else if (action.scopeType() != null && !action.global()) {
            return "action needs a " + action.scopeType() + " scope";
        }
        if (query.channel() != null && !query.channel().isBlank()) {
            List<String> channels = action.stringArray("channels");
            if (!channels.isEmpty()
                    && !channels.contains(query.channel())) {
                return "channel " + query.channel() + " not in "
                        + channels;
            }
        }
        String definitionKey = query.scope() != null
                ? query.scope().definitionKey() : query.definitionKey();
        List<String> mappedTypes = action.stringArray("mappedTypes");
        if (definitionKey != null && !mappedTypes.isEmpty()
                && !mappedTypes.contains(definitionKey)) {
            return "definition " + definitionKey + " not in mappedTypes "
                    + mappedTypes;
        }
        String state = query.scope() != null
                ? query.scope().state() : query.state();
        List<String> mappedStates = action.stringArray("mappedStates");
        if (state != null && !mappedStates.isEmpty()
                && mappedStates.stream().noneMatch(
                        state::equalsIgnoreCase)) {
            return "state " + state + " not in mappedStates "
                    + mappedStates;
        }
        List<String> permissionGroups =
                action.stringArray("permissionGroups");
        if (!permissionGroups.isEmpty()
                && !callerGroups.contains(ADMIN_GROUP)
                && permissionGroups.stream()
                        .noneMatch(callerGroups::contains)) {
            return "caller groups " + callerGroups
                    + " not in permissionGroups " + permissionGroups;
        }
        List<String> linkTypes =
                action.stringArray("permissionUserIdentityLinkTypes");
        if (!linkTypes.isEmpty()) {
            Set<String> callerTypes = query.scope() == null
                    ? Set.of() : query.scope().identityLinkTypes();
            if (linkTypes.stream().noneMatch(callerTypes::contains)) {
                return "caller identity link types " + callerTypes
                        + " not in permissionUserIdentityLinkTypes "
                        + linkTypes;
            }
        }
        return null;
    }
}
