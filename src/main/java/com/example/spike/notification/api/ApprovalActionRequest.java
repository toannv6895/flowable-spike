package com.example.spike.notification.api;

/** POST /approval-links/{token}/action body: approve or reject. */
public record ApprovalActionRequest(String outcome) {
}
