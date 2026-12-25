package com.example.spike.recordstore.api;

import java.util.Map;

/**
 * Cổng publish Biểu mẫu/Trang mẫu của gói template (core-define
 * integrator 2026-12-24, kế hoạch define §4.1/§7): {@code recordstore}
 * chỉ giữ định nghĩa màn hình đã chuyển sang schema element hiện có
 * + field {@code recordBinding}; việc publish qua validator + kho
 * định nghĩa Biểu mẫu/Trang mẫu thuộc bề mặt Design (surface biết
 * xuống platform), tránh vòng {@code form/page <-> recordstore}.
 * Không ghi đè lặng: trùng mã khác nội dung là {@link State#CONFLICT},
 * trùng mã đúng nội dung là {@link State#ALREADY_INSTALLED}.
 */
public interface TemplateScreenPublisher {

    /** Trạng thái một màn hình của gói so với tenant đích. */
    enum State {
        /** Chưa có trong tenant; publish sẽ tạo mới. */
        CREATE,
        /** Đã có đúng nội dung gói; publish không đổi gì. */
        ALREADY_INSTALLED,
        /** Trùng mã khác nội dung; không ghi đè. */
        CONFLICT
    }

    /**
     * Một màn hình đóng gói: {@code modelType} là {@code form} hoặc
     * {@code page}; {@code schemaJson} là schema Biểu mẫu/Trang mẫu
     * hợp nhất (element hiện có + {@code recordBinding}/
     * {@code valueSource}), {@code key} trong schema khớp {@code key}.
     * {@code workspaceKey}/{@code appKey} là workspace/app đích
     * gói khai trong manifest (null với gói cũ): publish đăng ký
     * model vào đúng app đó thay vì app mẫu mặc định của tenant.
     */
    record Screen(String key, String modelType,
                  Map<String, String> labels, String schemaJson,
                  String workspaceKey, String workspaceName,
                  String appKey, String appName) {

        public Screen {
            labels = labels == null ? Map.of() : Map.copyOf(labels);
        }

        /** Constructor tương thích gói chưa khai workspace/app. */
        public Screen(String key, String modelType,
                      Map<String, String> labels,
                      String schemaJson) {
            this(key, modelType, labels, schemaJson, null, null,
                    null, null);
        }

        public boolean hasWorkspaceApp() {
            return workspaceKey != null && !workspaceKey.isBlank()
                    && appKey != null && !appKey.isBlank();
        }
    }

    /** Xem trạng thái, không ghi. */
    State state(String tenantId, Screen screen);

    /**
     * Publish qua đúng validator của Biểu mẫu/Trang mẫu. Trả
     * {@link State#CREATE} khi đã tạo mới, {@link State#ALREADY_INSTALLED}
     * khi đã có đúng nội dung, {@link State#CONFLICT} khi trùng mã
     * khác nội dung (không ghi). Schema không hợp lệ ném lỗi của
     * module sở hữu định nghĩa.
     */
    State publish(String tenantId, String actor, Screen screen);

    /** Hash nội dung hiện tại trong tenant, null khi chưa có. */
    default String currentHash(String tenantId, Screen screen) {
        return null;
    }

    /** Hash canonical của schema đóng gói, khớp currentHash. */
    default String hashOf(String schemaJson) {
        return null;
    }

    /**
     * Publish đè version mới khi installer đã chứng minh màn hình
     * chưa bị tuỳ biến sau khi cài (nâng cấp/rollback). Mặc định
     * không hỗ trợ: trả CONFLICT, giữ nguyên.
     */
    default State publishUpgrade(String tenantId, String actor,
                                 Screen screen) {
        return State.CONFLICT;
    }
}
