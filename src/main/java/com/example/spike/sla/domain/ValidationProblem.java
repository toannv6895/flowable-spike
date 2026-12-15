package com.example.spike.sla.domain;

/** One definition validation problem, shaped after the demo validator output. */
public record ValidationProblem(String problemId, String description, String type,
                                String activityName, String scopeType, String validatorSetName) {

    public static ValidationProblem of(String problemId, String description) {
        return new ValidationProblem(problemId, description, "error", "Definition", "sla",
                SlaDefaults.VALIDATOR_SET_NAME);
    }
}
