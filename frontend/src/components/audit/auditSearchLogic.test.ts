import { describe, expect, it } from 'vitest';
import {
  actorLabel, auditActionLabel, auditDegraded, auditDetailText,
  auditQueryParams, auditTimeLabel, dayLabel, indexDot, maskUuids,
  resourceDetailLabel, resourceLabel, scopeLabel, shortAuditId,
  topBuckets,
} from './auditSearchLogic';

const UUID = '550e8400-e29b-41d4-a716-446655440000';

describe('auditQueryParams', () => {
  it('gửi filter + range, không gửi tenant', () => {
    const now = new Date('2026-12-19T12:00:00Z');
    const params = auditQueryParams({
      q: ' loan ', category: 'HUB', action: 'rebuild', actor: 'admin',
      outcome: 'SUCCESS', range: '7d',
    }, 50, now);
    expect(params.get('q')).toBe('loan');
    expect(params.get('category')).toBe('HUB');
    expect(params.get('from')).toBe('2026-12-12T12:00:00.000Z');
    expect(params.get('to')).toBe('2026-12-19T12:00:00.000Z');
    expect(params.get('offset')).toBe('50');
    expect(params.has('tenant')).toBe(false);
    expect(params.has('tenantId')).toBe(false);
  });

  it('range all không gửi from/to, filter rỗng bị bỏ', () => {
    const params = auditQueryParams(
      { q: '', action: ' ', actor: '', range: 'all' }, 0);
    expect(params.has('from')).toBe(false);
    expect(params.has('q')).toBe(false);
    expect(params.has('action')).toBe(false);
  });
});

describe('nhãn không lộ UUID thô', () => {
  it('resource/actor UUID bị ẩn', () => {
    expect(resourceLabel({ resourceType: 'case', resourceId: UUID }))
      .toBe('Hồ sơ');
    // Regression wave1: id không-UUID cũng là id kỹ thuật, không lên list.
    expect(resourceLabel({ resourceType: 'case', resourceId: 'LN-1024' }))
      .toBe('Hồ sơ');
    expect(resourceLabel({ resourceType: 'job', resourceId: 'army-fake-job' }))
      .not.toContain('army-fake-job');
    expect(resourceLabel({
      resourceType: 'case', resourceId: 'army-hub-audit-qa-ui-scope',
    })).toBe('Hồ sơ');
    expect(resourceLabel({ resourceType: 'hubInstance', resourceId: '2' }))
      .toBe('Phiên chạy');
    expect(resourceLabel({ resourceId: 'army-fake-job' })).toBe('—');
    expect(actorLabel({ actorId: UUID, actorType: 'USER' }))
      .toBe('Người dùng');
    expect(actorLabel({ actorType: 'SYSTEM' })).toBe('Hệ thống');
    expect(maskUuids(`case ${UUID} done`)).toBe('case … done');
  });
});

describe('bucket + index dot', () => {
  it('dayLabel nhận epoch ms và yyyy-MM-dd', () => {
    expect(dayLabel('2026-12-19')).toBe('19/12');
    expect(dayLabel(String(new Date(2026, 11, 19).getTime())))
      .toBe('19/12');
  });

  it('topBuckets xếp giảm dần', () => {
    expect(topBuckets(
      [{ key: 'a', count: 1 }, { key: 'b', count: 9 }], 1)[0].key)
      .toBe('b');
  });

  it('indexDot theo enabled/reachable/failed', () => {
    expect(indexDot(null)).toBe('unknown');
    expect(indexDot({ enabled: false, reachable: false })).toBe('off');
    expect(indexDot({ enabled: true, reachable: false })).toBe('warn');
    expect(indexDot({
      enabled: true, reachable: true,
      outbox: { pending: 0, sending: 0, failed: 2 },
    })).toBe('warn');
    expect(indexDot({ enabled: true, reachable: true })).toBe('ok');
  });
});

describe('detail resource/scope rút gọn (wave1)', () => {
  it('phân biệt được instance mà không lộ UUID thô', () => {
    const item = {
      resourceType: 'contentItem', resourceId: UUID,
      scopeType: 'cmmn', scopeId: UUID,
    };
    expect(shortAuditId(UUID)).toBe('550e8400…');
    expect(resourceDetailLabel(item)).toBe('Tài liệu');
    expect(scopeLabel(item)).toBe('Hồ sơ');
    expect(scopeLabel({})).toBe('—');
  });
});

describe('nhãn action VI (ui-3 vòng 2)', () => {
  it('action/resource không còn EN thô', () => {
    expect(auditActionLabel('instance.terminate'))
      .toBe('Kết thúc phiên chạy');
    expect(auditActionLabel('job.delete')).toBe('Xoá việc chờ');
    expect(auditActionLabel('audit-index.rebuild'))
      .toBe('Dựng lại chỉ mục kiểm toán');
    expect(auditActionLabel('housekeeping.dryRun'))
      .toBe('Chạy thử dọn dữ liệu');
    expect(auditActionLabel('comment.create'))
      .toBe('Tạo bình luận');
    expect(auditActionLabel('upload')).toBe('Tải lên');
    expect(auditActionLabel('note')).toBe('Ghi chú');
    expect(auditActionLabel('audit.export')).toBe('Xuất kiểm toán');
    expect(auditActionLabel('variable.set')).toBe('Đặt biến');
    expect(auditActionLabel('weirdCustomThing')).toBe('Khác');
    expect(resourceLabel({ resourceType: 'hubInstance' }))
      .toBe('Phiên chạy');
  });

  it('action Hub thật không còn Khác/mã thô (ui9c)', () => {
    expect(auditActionLabel('oauth-client.list'))
      .toBe('Xem danh sách client OAuth');
    expect(auditActionLabel('oauth-client.put'))
      .toBe('Lưu client OAuth');
    expect(auditActionLabel('secret.list'))
      .toBe('Xem danh sách bí mật');
    expect(auditActionLabel('app.bootstrap.owner'))
      .toBe('Khởi tạo chủ ứng dụng');
    expect(auditActionLabel('ENVIRONMENT_CREATED'))
      .toBe('Đã tạo môi trường');
    expect(auditActionLabel('sla.multilevel.clock_created'))
      .toBe('Đã tạo đồng hồ SLA nhiều cấp');
    expect(resourceLabel({ resourceType: 'hubSecret' }))
      .toBe('Bí mật');
    expect(resourceLabel({ resourceType: 'oauth-client' }))
      .toBe('client OAuth');
    expect(auditDetailText('error=Tenant secret store is disabled: '
      + 'no encryption key configured '
      + '(spike.secrets.tenant.encryption-key-ref)'))
      .toBe('Kho bí mật chưa bật nên thao tác chưa thực hiện được.');
  });
});

describe('detail tiếng người + degraded (runtime-4/ui-2/ui-3)', () => {
  it('bỏ dump kỹ thuật khỏi detail', () => {
    expect(auditDetailText(
      'created=0 sources=[SourceResult[source=event-audit, scanned=1]]'))
      .not.toContain('SourceResult');
    expect(auditDetailText('kind=deadletter engine=null error=Job not found'))
      .not.toContain('kind=');
    expect(auditDetailText(`type=case variable=amount`)).toBe('amount');
  });

  it('housekeeping detail thành tiếng người theo locale', () => {
    const text = auditDetailText(
      'retentionDays=365 scopeType=all processInstances=0 '
      + 'caseInstances=0');
    expect(text).not.toContain('retentionDays');
    expect(text).not.toContain('scopeType');
    expect(text).not.toContain('processInstances');
    expect(text).toContain('365');
    expect(text).toContain('Quy trình + Hồ sơ');
  });

  it('index tắt theo cấu hình không phải Dự phòng', () => {
    expect(auditDegraded(false, {
      enabled: false, reachable: false,
      outbox: { pending: 51, sending: 0, failed: 0 },
    })).toBe(false);
    expect(auditDegraded(false, {
      enabled: true, reachable: false,
      outbox: { pending: 0, sending: 0, failed: 0 },
    })).toBe(true);
    expect(auditDegraded(false, {
      enabled: true, reachable: true,
      outbox: { pending: 3, sending: 0, failed: 0 },
    })).toBe(true);
    expect(auditDegraded(false, {
      enabled: true, reachable: true,
      outbox: { pending: 0, sending: 0, failed: 0 },
    })).toBe(false);
    expect(auditDegraded(true, null)).toBe(true);
  });
});

describe('regression vòng 2: nhãn loại lạ + định dạng ngày', () => {
  it('resource/scope custom không sụp về động từ Cập nhật', () => {
    expect(resourceLabel({ resourceType: 'custom' })).toBe('—');
    expect(scopeLabel({ scopeType: 'custom' })).toBe('—');
    expect(resourceDetailLabel({ resourceType: 'weirdCustomThing' }))
      .toBe('—');
    expect(resourceLabel({ resourceType: 'note' })).toBe('Ghi chú');
    expect(scopeLabel({ scopeType: 'user-account' }))
      .toBe('Người dùng tài khoản');
  });

  it('giờ audit HH:mm DD/MM khớp chart Theo ngày', () => {
    // Naive server timestamp is UTC: 05:19 UTC = 12:19 in
    // Asia/Ho_Chi_Minh, same zone Work shows (wave1b ui-6).
    expect(auditTimeLabel('2026-12-20T05:19:00')).toBe('12:19 20/12');
    expect(auditTimeLabel('2026-12-20T05:19:00'))
      .toContain(dayLabel('2026-12-20'));
    expect(auditTimeLabel(null)).toBe('—');
    expect(auditTimeLabel('khong-phai-ngay')).toBe('—');
  });
});

describe('wave1 r2: detail tiếng người, chip toggle, resource content', () => {
  it('not found thô thành câu locale, không lộ token máy', async () => {
    const { toggleChipValue } = await import('./auditSearchLogic');
    expect(auditDetailText('type=process error=armyTerm instance not found'))
      .toBe('Không tìm thấy đối tượng.');
    expect(auditDetailText('not found')).toBe('Không tìm thấy đối tượng.');
    const hk = auditDetailText(
      'retentionDays=365 scopeType=process processInstances=0 '
      + 'caseInstances=0');
    expect(hk).toContain('Giữ dữ liệu: 365 ngày');
    expect(hk).toContain('Phạm vi: Quy trình');
    expect(hk).toContain('Quy trình: 0');
    expect(hk).toContain('Hồ sơ: 0');
    expect(toggleChipValue('FAILURE', 'FAILURE')).toBeUndefined();
    expect(toggleChipValue(undefined, 'FAILURE')).toBe('FAILURE');
    expect(toggleChipValue('SUCCESS', 'FAILURE')).toBe('FAILURE');
  });

  it('content.download hiện loại + tên tài liệu, scope Hồ sơ', () => {
    const item = {
      action: 'content.download', resourceType: 'hubContentItem',
      resourceId: UUID, scopeType: 'cmmn', scopeId: UUID,
      detail: 'loan-contract.pdf',
    };
    expect(resourceLabel(item)).toBe('Tài liệu');
    expect(resourceDetailLabel(item))
      .toBe('Tài liệu · loan-contract.pdf');
    expect(scopeLabel(item)).toBe('Hồ sơ');
    expect(resourceLabel({ resourceType: 'hubJob' })).toBe('Việc chờ');
  });
});

describe('wave1b hub-audit dev round 2 (adv-7/runtime-3)', () => {
  it('detail backfill EN cũ + structured mới hiện tiếng Việt', async () => {
    const { auditDetailText: detail } =
      await import('./auditSearchLogic');
    expect(detail('created 0 entries from 3 sources'))
      .toBe('Đã tạo 0 mục từ 3 nguồn.');
    expect(detail('created=2 sources=3'))
      .toBe('Đã tạo 2 mục từ 3 nguồn.');
  });
  it('rebuild chỉ khả dụng khi index + relay bật', async () => {
    const { auditRebuildAvailable } =
      await import('./auditSearchLogic');
    expect(auditRebuildAvailable(null)).toBe(true);
    expect(auditRebuildAvailable(
      { enabled: false, reachable: false })).toBe(false);
    expect(auditRebuildAvailable(
      { enabled: true, reachable: true, relayEnabled: false }))
      .toBe(false);
    expect(auditRebuildAvailable(
      { enabled: true, reachable: true, rebuildAvailable: true }))
      .toBe(true);
    expect(auditRebuildAvailable(
      { enabled: true, reachable: false, rebuildAvailable: false }))
      .toBe(false);
  });
});

describe('runtime-3: SLA/task audit actions render as locale labels', () => {
  it('sla.completed / sla.created / task keep their subject', () => {
    expect(auditActionLabel('sla.completed')).toContain('SLA');
    expect(auditActionLabel('sla.completed')).not.toContain('completed');
    expect(auditActionLabel('sla.created')).toContain('SLA');
    expect(auditActionLabel('sla.claimed')).toContain('SLA');
    expect(resourceLabel({ resourceType: 'slaInstance', resourceId: '8' }))
      .not.toContain('8');
    expect(auditDetailText(
      'source=sla-audit#2; correlation=process:'
      + '550e8400-e29b-41d4-a716-446655440000'))
      .not.toContain('550e8400');
  });
});
