package com.example.spike.sla.api;

import java.util.List;

/**
 * Due-date preview result. Instants are ISO-8601 UTC strings; a due is null
 * when the slaType does not track it, when it is expression-only (evaluated
 * at runtime), or when a problem prevents computing it. Validation and
 * preview problems are returned in {@code problems} instead of failing the
 * request, so the editor can preview a partially valid definition.
 */
public record PreviewView(String startAt, String reactionDue, String completionDue,
                          String timezone, String businessCalendarType,
                          String businessCalendarValue, String holidayCalendarKey,
                          List<Problem> problems) {

    public record Problem(String problemId, String description) {
    }
}
