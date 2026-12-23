package com.example.spike.form.http;

import java.util.Map;

import com.example.spike.web.api.HeaderAccessService;
import com.example.spike.form.api.ApiPaths;
import com.example.spike.form.application.FormQueryTableService;
import com.example.spike.kernel.http.ApiHeaders;
import tools.jackson.databind.JsonNode;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Query-table runtime for the {@code queryTable} component:
 * {@code POST /api/forms/query-table}
 * {@code {source:"dataObject"|"processVariables", definitionKey?,
 * filters:[{field, operator, value}], page, perPage, sorts?}}
 * -&gt; {@code {items:[rows], total}}. Same identity/permission/tenant
 * semantics as the other form endpoints (access-forms, empty identity is
 * system); see {@link FormQueryTableService} for the safety contract.
 */
@RestController
@RequestMapping(ApiPaths.BASE)
public class FormQueryTableController {

    private final FormQueryTableService queryTableService;
    private final HeaderAccessService accessControl;

    public FormQueryTableController(FormQueryTableService queryTableService,
                                    HeaderAccessService accessControl) {
        this.queryTableService = queryTableService;
        this.accessControl = accessControl;
    }

    @PostMapping(ApiPaths.QUERY_TABLE)
    public Map<String, Object> queryTable(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody(required = false) JsonNode body) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireAccessForms(identity);
        return queryTableService.query(identity.userId(), identity.effectiveTenant(),
                identity.groups(), body);
    }
}
