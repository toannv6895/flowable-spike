# ADR-0013 — Module platform/ledger cho sổ cái generic

Ngày: 2026-12-25. Trạng thái: áp dụng trên branch
`p0-ledger-20261225` (base `aff10cad`), chờ integrator hợp nhất.

## Bối cảnh

Core generic đã có movement/rollup theo trường bản ghi
(recordstore GĐ3) nhưng chưa có general ledger: journal nhiều
chân cân bằng debit=credit, khoá kỳ, dimension. Cụm P0 yêu cầu
lõi này business-blind (không chế độ kế toán/tài khoản/thuế cứng)
để template nghiệp vụ khai lên trên.

## Quyết định

1. Module mới `modules/platform/ledger`, nhóm index
   Dữ liệu/nội dung/truy vấn, package `com.example.spike.ledger`,
   sinh bằng `tools/arch/new-module`, born api-only
   (`ledger.api` là cửa duy nhất).
2. Cạnh dependency mới (platform→platform/kernel, qua api):
   `ledger->kernel` (ApiException, CurrentUserContext, ApiHeaders),
   `ledger->security` (RbacAccess, PermissionContribution),
   `ledger->audit` (AuditTrail — thêm `ledger` vào PORT_CONSUMERS
   của `AuditTrail`, cùng mẫu ADR-0008 cho recordstore/report).
   Không cạnh surface mới, không vòng.
3. Adopt-vs-build: không adopt thư viện/engine ledger ngoài.
   - Java nhúng (imetaxas/double-entry-bookkeeping-api MIT,
     Nick-Triller/accounting MIT, ghacupha/book-keeper Apache-2.0):
     nhỏ/in-memory, không tenant/RBAC/period/dimension/audit/
     idempotency production; adopt vẫn phải tự xây toàn bộ lớp
     kiểm soát, thêm rủi ro maintenance.
   - Engine ngoài (Formance Ledger MIT/Go, TigerBeetle
     Apache-2.0/Zig, pgledger MIT/PostgreSQL, Apache Fineract
     Apache-2.0): tạo hệ ghi thứ hai ngoài transaction của
     recordstore/outbox/audit, dimension/period/RBAC vẫn tự xây,
     vận hành thêm một hệ; Fineract là core banking nguyên khối.
   - Adopt cơ học đã chứng minh: append-only + reversal thay
     sửa/xoá, cân bằng ép lúc ghi, idempotency key + payload hash
     (khác payload = xung đột), bi-temporal effective/posting,
     số dư suy từ dòng (không cache sửa được), hash chain theo
     sách, khoá hàng sách tuần tự hoá seq/kỳ.
   Chỉ tự tạo lõi/schema/adapter vì hợp đồng tenant/RBAC/ABAC/
   audit/element-binding là của sản phẩm này.
4. Ratchet: thêm `ledger` vào TIER (platform=2), API_ONLY_MODULES,
   PORT_CONSUMERS AuditTrail; baseline đo exact bằng
   ArchitectureRatchetTest, không buffer.

## Hệ quả

- Flyway V68 (kiểm lại số khi hợp nhất) + schema initializer dev
  tương đương trừ trigger append-only (chỉ PostgreSQL).
- Permission `ledger:*` đăng ký qua PermissionContribution;
  operator legacy `access-hub`/`admin` là fallback khi chưa có
  grant/deny — carry-over: seed role ledger rồi bỏ fallback.
- Element Page/Form bind qua API journal/template/history;
  element không ghi số dư trực tiếp.
