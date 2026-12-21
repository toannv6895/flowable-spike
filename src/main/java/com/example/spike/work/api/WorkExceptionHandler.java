package com.example.spike.work.api;

import java.util.LinkedHashMap;
import java.util.Map;

import com.example.spike.form.domain.FormException;
import com.example.spike.modeling.domain.ModelingException;
import com.example.spike.work.domain.WorkException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Maps Work exceptions to stable error payloads without stack traces. */
@RestControllerAdvice(basePackages = "com.example.spike.work")
public class WorkExceptionHandler {

    @ExceptionHandler(WorkException.class)
    public ResponseEntity<Map<String, Object>> handle(WorkException e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("errorCode", e.getErrorCode());
        if (e.getProblemId() != null) {
            body.put("problemId", e.getProblemId());
        }
        body.put("message", e.getMessage());
        int status = e.getStatus() > 0 ? e.getStatus() : 500;
        return ResponseEntity.status(HttpStatus.valueOf(status)).body(body);
    }

    /**
     * Form validation on the Work complete path (wave1b
     * runtime-1): same 422 + problems payload as form submit,
     * never a 500.
     */
    @ExceptionHandler(FormException.class)
    public ResponseEntity<Map<String, Object>> handleForm(
            FormException e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("errorCode", e.getErrorCode());
        body.put("message", e.getMessage());
        if (e.getProblemId() != null) {
            body.put("problemId", e.getProblemId());
        }
        if (!e.getProblems().isEmpty()) {
            body.put("validations", e.getProblems());
            body.put("problems", e.getProblems());
        }
        int status = e.getStatus() > 0 ? e.getStatus() : 500;
        return ResponseEntity.status(HttpStatus.valueOf(status)).body(body);
    }

    /**
     * Optimistic-locking loser of a concurrent claim/complete: the
     * conflict can surface at transaction commit, after the service
     * returns. It is a 409 for the caller, never a 500.
     */
    @ExceptionHandler({
            org.flowable.common.engine.api
                    .FlowableOptimisticLockingException.class,
            org.flowable.common.engine.api.FlowableTaskAlreadyClaimedException.class,
            org.flowable.common.engine.api
                    .FlowableObjectNotFoundException.class,
            org.springframework.orm
                    .ObjectOptimisticLockingFailureException.class,
            jakarta.persistence.OptimisticLockException.class })
    public ResponseEntity<Map<String, Object>> handleConflict(
            RuntimeException e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("errorCode",
                com.example.spike.work.domain.ErrorCodes.TASK_CONFLICT);
        body.put("problemId",
                com.example.spike.work.domain.ProblemIds.TASK_CONFLICT);
        body.put("message", "This task was just changed by someone"
                + " else; reload and try again");
        return ResponseEntity.status(HttpStatus.CONFLICT).body(body);
    }

    /**
     * Commit-time lock failure wrapped by the persistence layer
     * (row-lock timeout / optimistic locking under contention):
     * the race loser gets the same clean 409, never a 500
     * (wave1b adv-2). Anything else keeps its 500.
     */
    @ExceptionHandler({
            org.apache.ibatis.exceptions.PersistenceException.class,
            org.springframework.transaction.TransactionSystemException.class,
            org.springframework.dao.CannotAcquireLockException.class,
            org.springframework.dao.DeadlockLoserDataAccessException.class })
    public ResponseEntity<Map<String, Object>> handleLockFailure(
            RuntimeException e) {
        for (Throwable cause = e; cause != null;
                cause = cause.getCause()) {
            String name = cause.getClass().getSimpleName();
            String message = cause.getMessage() == null ? ""
                    : cause.getMessage();
            if (name.contains("OptimisticLock")
                    || name.contains("SQLTimeout")
                    || name.contains("CannotAcquireLock")
                    || name.contains("Deadlock")
                    || message.contains("Timeout trying to lock")
                    || message.contains("is locked by")
                    || message.contains("updated by another transaction")
                    || message.contains("Row was updated or deleted")) {
                return handleConflict(e);
            }
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("errorCode", "INTERNAL_ERROR");
        body.put("message", "Something went wrong; try again later");
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(body);
    }

    /** ABAC/security-policy denials surface with their own status/code. */
    @ExceptionHandler(ModelingException.class)
    public ResponseEntity<Map<String, Object>> handleModeling(
            ModelingException e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("errorCode", e.getErrorCode());
        body.put("message", e.getMessage());
        int status = e.getStatus() > 0 ? e.getStatus() : 500;
        return ResponseEntity.status(HttpStatus.valueOf(status)).body(body);
    }
}
