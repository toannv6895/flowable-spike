package com.example.spike.modeling.application;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.flowable.cmmn.api.delegate.DelegatePlanItemInstance;
import org.flowable.cmmn.api.delegate.PlanItemJavaDelegate;
import org.flowable.cmmn.model.TaskWithFieldExtensions;
import org.springframework.stereotype.Component;

/**
 * Runtime enforcer for compiled CMMN case file items (see
 * {@link CaseFileCompiler}): each case file item is a case variable,
 * and this delegate — run by a plan item the compiler inserts —
 * applies the modeled multiplicity to that variable.
 * <ul>
 *   <li>{@code init} (case start): a required item
 *       ({@code ExactlyOne}/{@code OneOrMore}) that is absent is
 *       created as an empty document map / one-element list so the
 *       create transition and the variable exist; a present variable
 *       is checked against its multiplicity (collection vs single,
 *       {@code OneOrMore} non-empty) and a mismatch fails the plan
 *       item with a clear message instead of silently accepting a
 *       wrong-shaped case file.</li>
 *   <li>{@code upsert} (sentry targeting the item fired): creates the
 *       variable when absent, otherwise re-sets it (update transition)
 *       after the same multiplicity check, recording
 *       {@code __caseFile_<variable>_transition} as create/update.</li>
 *   <li>{@code delete}: removes the variable and records the delete
 *       transition. The compiler does not emit delete (a sentry
 *       targeting an item cannot distinguish delete from update in
 *       the editor XML, and a delete on-part has no variable-listener
 *       equivalent), so this exists for completeness of the variable
 *       lifecycle, not as a modeled path.</li>
 * </ul>
 * Configuration arrives as flowable field extensions:
 * {@code operation} and {@code caseFileItems}
 * ({@code variable:Multiplicity;...}).
 */
@Component(CaseFileEnforcer.BEAN_NAME)
public class CaseFileEnforcer implements PlanItemJavaDelegate {

    public static final String BEAN_NAME = "caseFileEnforcer";

    @Override
    public void execute(DelegatePlanItemInstance planItemInstance) {
        Map<String, String> fields = new LinkedHashMap<>();
        if (planItemInstance.getPlanItemDefinition()
                instanceof TaskWithFieldExtensions task) {
            task.getFieldExtensions().forEach(field -> fields.put(
                    field.getFieldName(),
                    field.getExpression() != null
                            ? field.getExpression() : field.getStringValue()));
        }
        String operation = fields.getOrDefault("operation", "init");
        for (String entry : fields.getOrDefault("caseFileItems", "")
                .split(";")) {
            if (entry.isBlank()) {
                continue;
            }
            String[] parts = entry.split(":", 2);
            String variable = parts[0].trim();
            String multiplicity = parts.length > 1 ? parts[1].trim()
                    : "Unspecified";
            apply(planItemInstance, operation, variable, multiplicity);
        }
    }

    private void apply(DelegatePlanItemInstance instance, String operation,
                       String variable, String multiplicity) {
        Object current = instance.getVariable(variable);
        switch (operation) {
            case "delete" -> {
                instance.removeVariable(variable);
                instance.setVariable(transitionVariable(variable), "delete");
            }
            case "upsert" -> {
                if (current == null) {
                    instance.setVariable(variable, placeholder(variable,
                            multiplicity));
                    instance.setVariable(transitionVariable(variable),
                            "create");
                } else {
                    checkMultiplicity(variable, multiplicity, current);
                    // Re-set so variable listeners see the update.
                    instance.setVariable(variable, current);
                    instance.setVariable(transitionVariable(variable),
                            "update");
                }
            }
            default -> {
                // init
                if (current == null) {
                    if ("ExactlyOne".equals(multiplicity)
                            || "OneOrMore".equals(multiplicity)) {
                        instance.setVariable(variable,
                                placeholder(variable, multiplicity));
                        instance.setVariable(transitionVariable(variable),
                                "create");
                    }
                } else {
                    checkMultiplicity(variable, multiplicity, current);
                }
            }
        }
    }

    private Object placeholder(String variable, String multiplicity) {
        Map<String, Object> document = new LinkedHashMap<>();
        document.put("_caseFileItem", variable);
        if ("ZeroOrMore".equals(multiplicity)
                || "OneOrMore".equals(multiplicity)) {
            List<Object> items = new ArrayList<>();
            items.add(document);
            return items;
        }
        return document;
    }

    private void checkMultiplicity(String variable, String multiplicity,
                                   Object current) {
        boolean collection = current instanceof Collection<?>;
        switch (multiplicity) {
            case "ExactlyOne", "ZeroOrOne" -> {
                if (collection) {
                    throw new IllegalStateException("Case file item '"
                            + variable + "' has multiplicity "
                            + multiplicity + " but the case variable is a "
                            + "collection");
                }
            }
            case "ZeroOrMore", "OneOrMore" -> {
                if (!collection) {
                    throw new IllegalStateException("Case file item '"
                            + variable + "' has multiplicity "
                            + multiplicity + " but the case variable is "
                            + "not a collection");
                }
                if ("OneOrMore".equals(multiplicity)
                        && ((Collection<?>) current).isEmpty()) {
                    throw new IllegalStateException("Case file item '"
                            + variable + "' has multiplicity OneOrMore "
                            + "but the case variable is an empty "
                            + "collection");
                }
            }
            default -> {
                // Unspecified: no shape check.
            }
        }
    }

    static String transitionVariable(String variable) {
        return "__caseFile_" + variable + "_transition";
    }
}
