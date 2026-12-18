package com.example.spike.content.application;

import java.util.ArrayList;
import java.util.List;

import tools.jackson.databind.JsonNode;
import com.example.spike.content.domain.ContentConstants;
import com.example.spike.modeling.application.ModelingDefinitionService;
import org.flowable.cmmn.api.CmmnHistoryService;
import org.flowable.cmmn.api.CmmnRuntimeService;
import org.flowable.cmmn.api.CmmnTaskService;
import org.flowable.task.api.Task;
import org.springframework.stereotype.Component;

/**
 * Case-model document config [docs]: {@code Documents only on root
 * instance} (child documents attach to the root case, root documents
 * visible from children) and {@code Folder path for uploaded content
 * items} (custom subfolder path under the scope folder). Config lives
 * in the CMMN graph {@code caseProps} authored in Design; defaults are
 * off/empty = previous behaviour. Which surfaces redirect is
 * own-decision: scope-folder view + uploads into a scope folder + task
 * document add/list. Comment attach does not exist on the demo
 * (observed 2026-12-18: comment API is text-only), so nothing to apply
 * there yet.
 */
@Component
public class DocumentScopePolicy {

    public record CaseDocumentConfig(boolean documentsOnlyOnRootInstance,
                                     String folderPath) {
        public static final CaseDocumentConfig NONE =
                new CaseDocumentConfig(false, null);
    }

    /** Effective upload/view scope after applying the case config. */
    public record EffectiveScope(String scopeType, String scopeId,
                                 List<String> folderPathSegments,
                                 boolean rootRedirected) {
    }

    private static final int MAX_PARENT_HOPS = 32;

    private final CmmnRuntimeService cmmnRuntimeService;
    private final CmmnHistoryService cmmnHistoryService;
    private final CmmnTaskService cmmnTaskService;
    private final ModelingDefinitionService modelingDefinitions;

    public DocumentScopePolicy(CmmnRuntimeService cmmnRuntimeService,
                               CmmnHistoryService cmmnHistoryService,
                               CmmnTaskService cmmnTaskService,
                               ModelingDefinitionService modelingDefinitions) {
        this.cmmnRuntimeService = cmmnRuntimeService;
        this.cmmnHistoryService = cmmnHistoryService;
        this.cmmnTaskService = cmmnTaskService;
        this.modelingDefinitions = modelingDefinitions;
    }

    /**
     * Resolve a scope to where its documents live. Task scopes resolve
     * through their case; unknown/non-case scopes pass through.
     */
    public EffectiveScope effectiveScope(String tenant, String scopeType,
                                         String scopeId) {
        String caseId = caseIdOf(scopeType, scopeId);
        if (caseId == null) {
            return new EffectiveScope(scopeType, scopeId, List.of(), false);
        }
        CaseDocumentConfig config = configForCase(tenant, caseId);
        List<String> segments = folderPathSegments(config.folderPath());
        if (config.documentsOnlyOnRootInstance()) {
            String rootId = rootCaseId(caseId);
            if (rootId != null && !rootId.equals(caseId)) {
                return new EffectiveScope(ContentConstants.SCOPE_CMMN, rootId,
                        segments, true);
            }
            return new EffectiveScope(ContentConstants.SCOPE_CMMN, caseId,
                    segments, false);
        }
        if (!segments.isEmpty() && ContentConstants.SCOPE_TASK.equals(scopeType)) {
            // Folder path is case-level config: uploads from a task of
            // the case land in the case folder path.
            return new EffectiveScope(ContentConstants.SCOPE_CMMN, caseId,
                    segments, false);
        }
        return new EffectiveScope(scopeType, scopeId, segments, false);
    }

    /** Config of the case definition behind a case instance. */
    public CaseDocumentConfig configForCase(String tenant, String caseId) {
        String definitionKey = caseDefinitionKey(caseId);
        if (definitionKey == null) {
            return CaseDocumentConfig.NONE;
        }
        try {
            JsonNode content = modelingDefinitions
                    .findLatest(tenant, ContentConstants.SCOPE_CMMN, definitionKey)
                    .map(definition -> definition.content())
                    .orElse(null);
            JsonNode props = content == null ? null : content.get("caseProps");
            if (props == null) {
                return CaseDocumentConfig.NONE;
            }
            JsonNode rootOnlyNode = props.get("documentsOnlyOnRootInstance");
            boolean rootOnly = rootOnlyNode != null
                    && (rootOnlyNode.asBoolean(false)
                            || "true".equalsIgnoreCase(rootOnlyNode.asString()));
            JsonNode path = props.get("documentFolderPath");
            String folderPath = path != null && path.isString()
                    && !path.asString().isBlank() ? path.asString().trim() : null;
            return new CaseDocumentConfig(rootOnly, folderPath);
        } catch (RuntimeException e) {
            return CaseDocumentConfig.NONE;
        }
    }

    /** Root case id following the parent chain; null when unknown. */
    public String rootCaseId(String caseId) {
        String current = caseId;
        for (int hop = 0; hop < MAX_PARENT_HOPS && current != null; hop++) {
            String parent = parentCaseId(current);
            if (parent == null || parent.equals(current)) {
                return current;
            }
            current = parent;
        }
        return current;
    }

    /** Case instance id behind a scope (task -> its case), else null. */
    public String caseIdOf(String scopeType, String scopeId) {
        if (scopeId == null) {
            return null;
        }
        if (ContentConstants.SCOPE_CMMN.equals(scopeType)) {
            return scopeId;
        }
        if (ContentConstants.SCOPE_TASK.equals(scopeType)) {
            try {
                Task task = cmmnTaskService.createTaskQuery()
                        .taskId(scopeId).singleResult();
                if (task != null && task.getScopeId() != null) {
                    return task.getScopeId();
                }
                var historic = cmmnHistoryService
                        .createHistoricTaskInstanceQuery()
                        .taskId(scopeId).singleResult();
                return historic == null ? null : historic.getScopeId();
            } catch (RuntimeException e) {
                return null;
            }
        }
        return null;
    }

    /** "a/b/c" -> [a,b,c]; blank/dot segments dropped, traversal blocked. */
    public List<String> folderPathSegments(String folderPath) {
        if (folderPath == null || folderPath.isBlank()) {
            return List.of();
        }
        List<String> segments = new ArrayList<>();
        for (String part : folderPath.split("/")) {
            String segment = part.trim();
            if (!segment.isEmpty() && !segment.equals(".")
                    && !segment.equals("..")) {
                segments.add(segment.length() > 255
                        ? segment.substring(0, 255) : segment);
            }
        }
        return List.copyOf(segments);
    }

    private String parentCaseId(String caseId) {
        try {
            var instance = cmmnRuntimeService.createCaseInstanceQuery()
                    .caseInstanceId(caseId).singleResult();
            if (instance != null) {
                return instance.getParentId();
            }
            var historic = cmmnHistoryService.createHistoricCaseInstanceQuery()
                    .caseInstanceId(caseId).singleResult();
            return historic == null ? null : historic.getParentId();
        } catch (RuntimeException e) {
            return null;
        }
    }

    private String caseDefinitionKey(String caseId) {
        try {
            var instance = cmmnRuntimeService.createCaseInstanceQuery()
                    .caseInstanceId(caseId).singleResult();
            if (instance != null) {
                return instance.getCaseDefinitionKey();
            }
            var historic = cmmnHistoryService.createHistoricCaseInstanceQuery()
                    .caseInstanceId(caseId).singleResult();
            return historic == null ? null : historic.getCaseDefinitionKey();
        } catch (RuntimeException e) {
            return null;
        }
    }
}
