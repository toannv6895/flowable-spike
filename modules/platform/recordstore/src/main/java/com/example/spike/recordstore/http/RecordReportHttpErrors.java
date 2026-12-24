package com.example.spike.recordstore.http;

import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import com.example.spike.recordstore.api.DataAccessErrorCodes;
import com.example.spike.recordstore.api.ErrorCodes;
import com.example.spike.recordstore.api.RecordStoreException;

/**
 * Ánh xạ lỗi báo cáo/in → HTTP trong cụm đội B.
 * {@code RecordExceptionHandler} hiện hành không phủ controller
 * mới (file ngoài cụm B, integrator mở rộng khi tích hợp) nên
 * controller B tự bọc lỗi: ngoài quyền và không tồn tại cùng 404,
 * thiếu thao tác 403, còn lại 400 với thông điệp nghiệp vụ.
 */
final class RecordReportHttpErrors {

    private RecordReportHttpErrors() {
    }

    static ResponseEntity<Map<String, String>> of(RuntimeException e) {
        if (e instanceof RecordHttpException http) {
            return ResponseEntity.status(http.status()).body(Map.of(
                    "errorCode", http.errorCode(),
                    "message", http.getMessage() == null ? ""
                            : http.getMessage()));
        }
        RecordStoreException store = (RecordStoreException) e;
        HttpStatus status = switch (store.errorCode()) {
            case ErrorCodes.NOT_FOUND -> HttpStatus.NOT_FOUND;
            case ErrorCodes.ACCESS_FORBIDDEN,
                    DataAccessErrorCodes.ACCESS_FORBIDDEN,
                    DataAccessErrorCodes.DATA_ACCESS_DENIED,
                    ActorFactory.FORBIDDEN -> HttpStatus.FORBIDDEN;
            case ErrorCodes.REQUIRES_POSTGRES ->
                    HttpStatus.SERVICE_UNAVAILABLE;
            default -> HttpStatus.BAD_REQUEST;
        };
        return ResponseEntity.status(status).body(Map.of(
                "errorCode", store.errorCode(),
                "message", e.getMessage() == null ? "" : e.getMessage()));
    }

    static ResponseEntity<Map<String, String>> unavailable() {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(Map.of("errorCode",
                        ErrorCodes.REQUIRES_POSTGRES,
                        "message", "Báo cáo/mẫu in cần kho bản ghi "
                                + "PostgreSQL"));
    }
}
