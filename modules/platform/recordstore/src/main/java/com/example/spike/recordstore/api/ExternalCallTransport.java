package com.example.spike.recordstore.api;

import java.util.Arrays;
import java.util.UUID;

/**
 * Cổng vận chuyển tới đích (adapter HTTP thuộc lát tích hợp
 * Service Registry + P0 secret/SSRF; journal không tự mở mạng).
 *
 * <p><b>Bảng phân loại bảo thủ đóng băng (QA F5)</b> — adapter
 * phải ánh xạ đúng, journal tin hợp đồng này:
 * <ul>
 * <li>2xx mà định nghĩa đích khai là xác nhận → CONFIRMED.</li>
 * <li>202 Accepted → ACCEPTED (SENT chờ xác nhận, không phải
 * CONFIRMED).</li>
 * <li>409 trùng idempotency key → DUPLICATE_RECEIVED (đã nhận;
 * journal vào UNKNOWN, đối soát đóng).</li>
 * <li>429, 5xx, 502 proxy, mọi mã HTTP không được đích khai ngữ
 * nghĩa → UNKNOWN. Có đáp ứng HTTP nghĩa là đích/proxy đã nhận
 * yêu cầu; 500 có thể sau khi đích đã commit.</li>
 * <li>Timeout/reset sau khi đã ghi byte, không đáp ứng →
 * UNKNOWN.</li>
 * <li>Chỉ lỗi chứng minh được trước khi ghi byte (phân giải
 * DNS thất bại, connect refused) → NOT_SENT, đường retry duy
 * nhất về PREPARED.</li>
 * <li>4xx mà định nghĩa đích khai tường minh là vĩnh viễn →
 * REJECTED_FINAL. Không khai = UNKNOWN.</li>
 * </ul>
 * Adapter cấm retry ngầm của HTTP client (một lần send = tối đa
 * một yêu cầu trên dây), cấm redirect ra ngoài allowlist, trần
 * thời gian/đáp ứng theo định nghĩa đích, secret không vào
 * {@code detailCode} (chỉ mã ngắn đã khử nhạy cảm).
 * {@code lookup} là đọc phía đích theo khoá nghiệp vụ/
 * idempotency key, không sinh hiệu ứng; không chắc → INCONCLUSIVE.
 */
public interface ExternalCallTransport {

    SendOutcome send(SendRequest request);

    LookupOutcome lookup(LookupRequest request);

    record SendRequest(UUID journalId, String tenantId,
            String destinationKey, String operationKey,
            String businessKey, String idempotencyKey, byte[] body,
            String contentType, UUID correlationId) {
        public SendRequest {
            body = body == null ? null
                    : Arrays.copyOf(body, body.length);
        }

        @Override
        public byte[] body() {
            return body == null ? null
                    : Arrays.copyOf(body, body.length);
        }
    }

    enum SendOutcomeKind {
        CONFIRMED, ACCEPTED, REJECTED_FINAL, NOT_SENT,
        DUPLICATE_RECEIVED, UNKNOWN
    }

    record SendOutcome(SendOutcomeKind kind, String providerRef,
                       String detailCode) {
        public static SendOutcome confirmed(String providerRef) {
            return new SendOutcome(SendOutcomeKind.CONFIRMED,
                    providerRef, null);
        }

        public static SendOutcome accepted(String providerRef) {
            return new SendOutcome(SendOutcomeKind.ACCEPTED,
                    providerRef, "http_202");
        }

        public static SendOutcome rejectedFinal(String detailCode) {
            return new SendOutcome(SendOutcomeKind.REJECTED_FINAL,
                    null, detailCode);
        }

        public static SendOutcome notSent(String detailCode) {
            return new SendOutcome(SendOutcomeKind.NOT_SENT, null,
                    detailCode);
        }

        public static SendOutcome duplicateReceived(
                String providerRef) {
            return new SendOutcome(
                    SendOutcomeKind.DUPLICATE_RECEIVED, providerRef,
                    "http_409_duplicate");
        }

        public static SendOutcome unknown(String detailCode) {
            return new SendOutcome(SendOutcomeKind.UNKNOWN, null,
                    detailCode);
        }
    }

    record LookupRequest(UUID journalId, String tenantId,
            String destinationKey, String operationKey,
            String businessKey, String idempotencyKey,
            String requestHash) {
    }

    enum LookupOutcomeKind { FOUND, NOT_FOUND, INCONCLUSIVE }

    /**
     * {@code hashMatches}: đích có trả hash/thân để so với
     * {@code requestHash} không — TRUE khớp, FALSE lệch (giữ
     * UNKNOWN, đóng tay), null đích không cung cấp.
     */
    record LookupOutcome(LookupOutcomeKind kind, String providerRef,
                         Boolean hashMatches, String detailCode) {
        public static LookupOutcome found(String providerRef,
                                          Boolean hashMatches) {
            return new LookupOutcome(LookupOutcomeKind.FOUND,
                    providerRef, hashMatches, null);
        }

        public static LookupOutcome notFound() {
            return new LookupOutcome(LookupOutcomeKind.NOT_FOUND,
                    null, null, null);
        }

        public static LookupOutcome inconclusive(String detailCode) {
            return new LookupOutcome(LookupOutcomeKind.INCONCLUSIVE,
                    null, null, detailCode);
        }
    }
}
