package com.example.spike.schedule.application;

import java.util.List;

import com.example.spike.schedule.api.SchedulePermissions;
import com.example.spike.security.api.PermissionContribution;
import com.example.spike.security.api.RbacModels.PermissionDef;
import org.springframework.stereotype.Component;

/** Đăng ký permission schedule vào registry RBAC. */
@Component
public class SchedulePermissionContribution
        implements PermissionContribution {

    @Override
    public List<PermissionDef> permissions() {
        return List.of(
                new PermissionDef(SchedulePermissions.CALENDAR_VIEW,
                        "Xem lịch giờ làm việc"),
                new PermissionDef(SchedulePermissions.CALENDAR_UPDATE,
                        "Sửa lịch giờ làm việc"),
                new PermissionDef(SchedulePermissions.CALENDAR_DELETE,
                        "Xoá lịch giờ làm việc"),
                new PermissionDef(SchedulePermissions.SCHEDULE_VIEW,
                        "Xem lịch trình"),
                new PermissionDef(SchedulePermissions.SCHEDULE_UPDATE,
                        "Sửa lịch trình"),
                new PermissionDef(SchedulePermissions.SCHEDULE_DELETE,
                        "Xoá lịch trình"),
                new PermissionDef(SchedulePermissions.SCHEDULE_RUN,
                        "Chạy lại / điều phối lịch trình"));
    }
}
