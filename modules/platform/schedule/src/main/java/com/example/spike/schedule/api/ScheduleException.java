package com.example.spike.schedule.api;

import com.example.spike.kernel.error.ApiException;

/** Lỗi nghiệp vụ schedule: mã ổn định + HTTP status, handler riêng map. */
public class ScheduleException extends ApiException {
    public ScheduleException(String code, int status, String message) {
        super(code, status, message);
    }
    public static ScheduleException notFound(String what) {
        return new ScheduleException("SCHEDULE_NOT_FOUND", 404, what);
    }
    public static ScheduleException invalid(String message) {
        return new ScheduleException("SCHEDULE_INVALID", 400, message);
    }
    public static ScheduleException conflict(String message) {
        return new ScheduleException("SCHEDULE_CONFLICT", 409, message);
    }
    public static ScheduleException forbidden() {
        return new ScheduleException("SCHEDULE_FORBIDDEN", 403,
                "Không có quyền với lịch trình này");
    }
}
