package com.example.spike.modeltypes3.application;

import java.time.Instant;

import com.example.spike.design.application.ModelReferenceScanner;
import com.example.spike.design.domain.ModelTypes;
import com.example.spike.modeltypes3.domain.ModelTypes3Constants;
import com.example.spike.modeltypes3.domain.ModelTypes3Exception;
import com.example.spike.modeltypes3.infrastructure.persistence.UserModelDefinitionEntity;
import com.example.spike.modeltypes3.infrastructure.persistence.UserModelDefinitionRepository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Service;

/**
 * User model authoring [observed demo type; editor fields from
 * public docs]. Content: initialState/initialSubState,
 * initialUserType (default|external|bot), initialUserSubType, icon,
 * forms[{action,form{key}}], memberGroups, lookupGroups,
 * dynamicLookupVariable, allowedFeatures,
 * actionPermissions[{action,permissions[]}],
 * actionHandlers[{action,key,type:process|case}],
 * initialValues[{variable,value}],
 * restAccessibleVariables[{name:create|edit|all,values[]}],
 * conversationFilters, contactFilters. Unknown fields round-trip.
 */
@Service
public class UserModelDefinitionService
        extends AbstractModelDefinitionService<
                UserModelDefinitionEntity> {

    public UserModelDefinitionService(
            UserModelDefinitionRepository repository,
            ModelReferenceScanner references) {
        super(repository, references, args ->
                new UserModelDefinitionEntity((String) args[0],
                        (String) args[1], (String) args[2],
                        (String) args[3], (Integer) args[4],
                        (String) args[5], (Instant) args[6]));
    }

    @Override
    protected String modelType() {
        return ModelTypes.USER;
    }

    @Override
    protected String label() {
        return "User model";
    }

    @Override
    protected String seedKey() {
        return ModelTypes3Constants.USER_SEED_KEY;
    }

    @Override
    protected void applyDefaults(ObjectNode content) {
        if (!content.hasNonNull("initialUserType")) {
            content.put("initialUserType", "default");
        }
        for (String field : new String[] {"forms", "memberGroups",
                "lookupGroups", "allowedFeatures", "actionPermissions",
                "actionHandlers", "initialValues",
                "restAccessibleVariables", "conversationFilters",
                "contactFilters"}) {
            if (!content.hasNonNull(field)) {
                content.putArray(field);
            }
        }
    }

    @Override
    protected void validate(ObjectNode content) {
        String userType = text(content, "initialUserType");
        if (userType != null
                && !ModelTypes3Constants.USER_TYPES.contains(userType)) {
            throw ModelTypes3Exception.invalid(
                    "initialUserType must be one of "
                            + ModelTypes3Constants.USER_TYPES);
        }
        for (String field : new String[] {"forms", "memberGroups",
                "lookupGroups", "allowedFeatures", "actionPermissions",
                "actionHandlers", "initialValues",
                "restAccessibleVariables", "conversationFilters",
                "contactFilters"}) {
            requireArray(content, field, label());
        }
        for (JsonNode form : array(content, "forms")) {
            if (text(form, "action") == null
                    || text(form.get("form"), "key") == null) {
                throw ModelTypes3Exception.invalid(
                        "forms entries need action and form.key");
            }
        }
        for (JsonNode handler : array(content, "actionHandlers")) {
            String type = text(handler, "type");
            if (text(handler, "action") == null
                    || text(handler, "key") == null
                    || type == null
                    || !ModelTypes3Constants.HANDLER_TYPES
                            .contains(type)) {
                throw ModelTypes3Exception.invalid(
                        "actionHandlers entries need action, key and "
                                + "type process|case");
            }
        }
        for (JsonNode entry : array(content, "initialValues")) {
            if (text(entry, "variable") == null) {
                throw ModelTypes3Exception.invalid(
                        "initialValues entries need variable");
            }
        }
        for (JsonNode entry : array(content,
                "restAccessibleVariables")) {
            String name = text(entry, "name");
            if (name == null || !ModelTypes3Constants.REST_ACCESSIBLE
                    .contains(name)) {
                throw ModelTypes3Exception.invalid(
                        "restAccessibleVariables name must be "
                                + "create|edit|all");
            }
        }
        for (JsonNode entry : array(content, "actionPermissions")) {
            if (text(entry, "action") == null) {
                throw ModelTypes3Exception.invalid(
                        "actionPermissions entries need action");
            }
        }
    }

    private ArrayNode array(ObjectNode content, String field) {
        JsonNode node = content.get(field);
        return node != null && node.isArray()
                ? (ArrayNode) node : objectMapper.createArrayNode();
    }

    @Override
    protected ObjectNode seedContent() {
        ObjectNode content = objectMapper.createObjectNode();
        content.put("key", seedKey());
        content.put("name", ModelTypes3Constants.USER_SEED_NAME);
        content.put("initialState", "active");
        content.put("initialUserType", "default");
        content.put("icon", "user");
        content.putArray("forms");
        content.putArray("memberGroups").add("flowableUser");
        content.putArray("lookupGroups").add("flowableUser");
        ArrayNode features = content.putArray("allowedFeatures");
        features.add("tasks").add("work").add("documents")
                .add("dashboards");
        content.putArray("actionPermissions");
        content.putArray("actionHandlers");
        ArrayNode initial = content.putArray("initialValues");
        ObjectNode locale = initial.addObject();
        locale.put("variable", "locale");
        locale.put("value", "vi");
        ArrayNode rest = content.putArray("restAccessibleVariables");
        ObjectNode all = rest.addObject();
        all.put("name", "all");
        all.putArray("values").add("locale");
        content.putArray("conversationFilters").add("all");
        content.putArray("contactFilters").add("all");
        return content;
    }
}
