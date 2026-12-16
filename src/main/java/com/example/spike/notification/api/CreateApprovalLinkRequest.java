package com.example.spike.notification.api;

import java.util.List;

/** POST /approval-links body. outcomeChoices defaults to approve,reject. */
public record CreateApprovalLinkRequest(String taskId, Integer ttlMinutes,
                                        List<String> outcomeChoices) {
}
