package com.example.spike.identity.api;

import java.util.Map;

import jakarta.servlet.http.HttpServletRequest;

/**
 * MFA step-up gate for sensitive actions (step 6a contract;
 * implementation stays inside identity). Optional setter wiring at
 * callers is preserved: a missing guard means the gate is not
 * evaluated, exactly as before. Dev-header/system callers are not
 * MFA-evaluated (break-glass), unchanged.
 */
public interface StepUpGuard {

    String POLICY_CHANGE_ACTION = "step-up-policy";

    void require(String tenant, String action, HttpServletRequest request);

    void require(String tenant, String action, HttpServletRequest request,
                 Double amount);

    /**
     * Gate for a PUT that weakens an enabled step-up policy: evaluated
     * against the CURRENT policy requirements regardless of its action
     * list, so the gated session cannot toggle the gate off itself.
     */
    void requireStepUpPolicyChange(String tenant, HttpServletRequest request);

    Map<String, Object> status(String tenant, String action,
                               HttpServletRequest request);
}
