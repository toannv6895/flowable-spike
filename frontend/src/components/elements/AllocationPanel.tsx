import { useCallback, useEffect, useState } from 'react';
import {
  Alert, Button, Empty, InputNumber, Progress, Space, Spin, Table,
  Tag, Tooltip, Typography, message,
} from 'antd';
import {
  CheckOutlined, ReloadOutlined, RollbackOutlined,
} from '@ant-design/icons';
import { t as tr } from '../../i18n';
import type { Identity } from '../../api/types';
import { ApiError } from '../../api/types';
import {
  consumeAllocation, getAllocationMatchGroup, getAllocationPool,
  listAllocationPools, listAllocationReservations, releaseAllocation,
  reserveAllocation, reserveAllocationAcross,
  type AllocationMatchGroup, type AllocationPool,
  type AllocationReservation,
} from '../../api/allocation';
import type { FormComponent, Locale } from '../../formspike/schema';
import { DS_TOKENS } from '../../designSystem';

/**
 * Element allocationPanel (ADR-0014): bind poolKey + demand từ cấu
 * hình designer, mọi thao tác đi API allocation thật. Element không
 * tự tính/ghi tồn — số hiển thị là số server trả.
 */
const STATUS_KEYS = {
  WAITLISTED: 'allocation.statusWaitlisted',
  HELD: 'allocation.statusHeld',
  PARTIAL: 'allocation.statusPartial',
  CONSUMED: 'allocation.statusConsumed',
  RELEASED: 'allocation.statusReleased',
  EXPIRED: 'allocation.statusExpired',
} as const;

const MATCH_STATUS_KEYS: Record<string, 'allocation.matchStatusOpen'
  | 'allocation.matchStatusPartial'
  | 'allocation.matchStatusMatched'
  | 'allocation.matchStatusVariance'> = {
  OPEN: 'allocation.matchStatusOpen',
  PARTIAL: 'allocation.matchStatusPartial',
  MATCHED: 'allocation.matchStatusMatched',
  VARIANCE: 'allocation.matchStatusVariance',
};

export default function AllocationPanel({
  identity, component, locale, disabled, values,
}: {
  identity: Identity;
  component: FormComponent;
  locale: Locale;
  disabled?: boolean;
  values?: Record<string, unknown>;
}) {
  const config = component.allocationPanel;
  const poolKeys = (config?.poolKeys ?? '')
    .split(',').map((key) => key.trim()).filter(Boolean);
  const poolKey = config?.poolKey?.trim() || poolKeys[0] || '';
  const multiPool = poolKeys.length > 1;
  const groupKey = config?.matchGroupKey?.trim() ?? '';
  const [pool, setPool] = useState<AllocationPool | null>(null);
  const [pools, setPools] = useState<AllocationPool[]>([]);
  const [rows, setRows] = useState<AllocationReservation[]>([]);
  const [group, setGroup] = useState<AllocationMatchGroup | null>(null);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [noPermission, setNoPermission] = useState(false);
  const [amount, setAmount] = useState<number | null>(null);
  const [busy, setBusy] = useState(false);

  const load = useCallback(async () => {
    if (!poolKey && !groupKey) return;
    setLoading(true);
    setError(null);
    setNoPermission(false);
    try {
      if (multiPool) {
        const [allPools, reservations] = await Promise.all([
          listAllocationPools(identity),
          listAllocationReservations(identity, ''),
        ]);
        const wanted = allPools.filter(
          (candidate) => poolKeys.includes(candidate.poolKey));
        wanted.sort((a, b) => String(a.sortAt ?? '9999')
          .localeCompare(String(b.sortAt ?? '9999'))
          || a.poolKey.localeCompare(b.poolKey));
        setPools(wanted);
        setPool(wanted.length ? {
          ...wanted[0],
          capacity: wanted.reduce((sum, p) => sum + p.capacity, 0),
          held: wanted.reduce((sum, p) => sum + p.held, 0),
          consumed: wanted.reduce((sum, p) => sum + p.consumed, 0),
          available: wanted.reduce((sum, p) => sum + p.available, 0),
          label: config?.strategy
            ? `${tr('allocation.pools')} · ${config.strategy}`
            : tr('allocation.pools'),
        } : null);
        setRows(reservations.filter(
          (row) => poolKeys.includes(row.poolKey)));
      } else if (poolKey) {
        const [poolData, reservations] = await Promise.all([
          getAllocationPool(identity, poolKey),
          listAllocationReservations(identity, poolKey),
        ]);
        setPool(poolData);
        setPools([poolData]);
        setRows(reservations);
      }
      if (groupKey) {
        setGroup(await getAllocationMatchGroup(identity, groupKey));
      }
    } catch (e) {
      if (e instanceof ApiError && e.status === 403) {
        setNoPermission(true);
      } else {
        setError(tr('allocation.loadFailed'));
      }
    } finally {
      setLoading(false);
    }
  }, [identity, poolKey, groupKey, multiPool,
    // poolKeys suy từ cấu hình designer, ổn định theo component
    // eslint-disable-next-line react-hooks/exhaustive-deps
    config?.poolKeys, config?.strategy]);

  useEffect(() => { void load(); }, [load]);

  const demandRef = (): string | undefined => {
    const variable = config?.demandRefVariable?.trim();
    if (variable && values && values[variable] != null) {
      return String(values[variable]);
    }
    return config?.demandRef?.trim() || undefined;
  };

  const act = async (work: () => Promise<unknown>) => {
    setBusy(true);
    try {
      await work();
      await load();
    } catch {
      message.error(tr('allocation.actionFailed'));
    } finally {
      setBusy(false);
    }
  };

  if (!poolKey && !groupKey) {
    return (
      <Alert type="info" showIcon
        message={tr('allocation.notConfigured')} />
    );
  }
  if (noPermission) {
    return (
      <Alert type="warning" showIcon
        message={tr('allocation.noPermission')} />
    );
  }

  const usedPercent = pool && pool.capacity > 0
    ? Math.min(100, Math.round(
      ((pool.held + pool.consumed) / pool.capacity) * 100))
    : 0;
  const fmt = (value: number) => new Intl.NumberFormat(
    locale === 'en' ? 'en-US' : 'vi-VN',
    { maximumFractionDigits: 4 }).format(value);

  return (
    <div style={{
      display: 'flex', flexDirection: 'column', gap: 8,
      height: '100%', minHeight: 0,
    }}>
      <Space align="center" style={{ justifyContent: 'space-between' }}>
        <Typography.Text strong>
          {pool?.label || poolKey || groupKey}
        </Typography.Text>
        <Tooltip title={tr('common.refresh')}>
          <Button type="text" size="small" aria-label={tr('common.refresh')}
            icon={<ReloadOutlined />} loading={loading}
            onClick={() => void load()} />
        </Tooltip>
      </Space>
      {error ? <Alert type="error" showIcon message={error} /> : null}
      <Spin spinning={loading}>
        {pool ? (
          <Space direction="vertical" size={4} style={{ width: '100%' }}>
            <Progress percent={usedPercent} size="small"
              strokeColor={DS_TOKENS.color.primary} />
            <Space size="large" wrap>
              <span>{tr('allocation.available')}: <b>{fmt(pool.available)}</b>
                {pool.unit ? ` ${pool.unit}` : ''}</span>
              <span>{tr('allocation.held')}: {fmt(pool.held)}</span>
              <span>{tr('allocation.consumed')}: {fmt(pool.consumed)}</span>
              <span>{tr('allocation.capacity')}: {fmt(pool.capacity)}</span>
            </Space>
          </Space>
        ) : null}
        {poolKey ? (
          <>
            <Space style={{ margin: '8px 0' }}>
              <InputNumber min={0} value={amount}
                aria-label={tr('allocation.amount')}
                placeholder={tr('allocation.amount')}
                disabled={disabled || busy}
                onChange={(value) => setAmount(
                  typeof value === 'number' ? value : null)} />
              <Button type="primary" disabled={disabled || busy
                || !amount || amount <= 0}
                onClick={() => void act(async () => {
                  if (multiPool) {
                    const result = await reserveAllocationAcross(
                      identity, {
                        pools: pools.map((candidate) => ({
                          poolKey: candidate.poolKey,
                          sortAt: candidate.sortAt,
                        })),
                        demandTypeKey: config?.demandTypeKey?.trim()
                          || undefined,
                        demandRef: demandRef(),
                        amount: amount as number,
                        allowPartial: true,
                      });
                    if (result.shortfall > 0) {
                      message.warning(
                        `${tr('allocation.shortfall')}: `
                        + `${fmt(result.shortfall)}`);
                    }
                  } else {
                    await reserveAllocation(identity, {
                      poolKey,
                      demandTypeKey: config?.demandTypeKey?.trim()
                        || undefined,
                      demandRef: demandRef(),
                      amount: amount as number,
                    });
                  }
                  setAmount(null);
                })}>
                {tr('allocation.reserve')}
              </Button>
            </Space>
            {multiPool ? (
              <Table<AllocationPool>
                size="small" rowKey="poolKey" pagination={false}
                dataSource={pools}
                columns={[
                  {
                    title: tr('allocation.pools'), dataIndex: 'label',
                    render: (value: string | null, row) => (
                      value || row.poolKey),
                  },
                  {
                    title: tr('allocation.sortAt'), dataIndex: 'sortAt',
                    render: (value: string | null) => (value
                      ? new Intl.DateTimeFormat(
                        locale === 'en' ? 'en-GB' : 'vi-VN')
                        .format(new Date(value))
                      : '—'),
                  },
                  {
                    title: tr('allocation.available'),
                    dataIndex: 'available', align: 'right',
                    render: (v: number) => fmt(v),
                  },
                  {
                    title: tr('allocation.held'), dataIndex: 'held',
                    align: 'right', render: (v: number) => fmt(v),
                  },
                  {
                    title: tr('allocation.capacity'),
                    dataIndex: 'capacity', align: 'right',
                    render: (v: number) => fmt(v),
                  },
                ]}
              />
            ) : null}
            <div style={{ overflow: 'auto', maxHeight: 320 }}>
              <Table<AllocationReservation>
                size="small" rowKey="id" pagination={false}
                dataSource={rows}
                locale={{
                  emptyText: (
                    <Empty image={Empty.PRESENTED_IMAGE_SIMPLE}
                      description={tr('allocation.empty')} />
                  ),
                }}
                columns={[
                  {
                    title: tr('allocation.demand'), dataIndex: 'demandRef',
                    render: (value: string | null, row) => (
                      row.masked ? '•••'
                        : `${value ?? '—'}${multiPool
                          ? ` · ${row.poolKey}` : ''}`),
                  },
                  {
                    title: tr('allocation.held'), dataIndex: 'held',
                    align: 'right', render: (v: number) => fmt(v),
                  },
                  {
                    title: tr('allocation.consumed'),
                    dataIndex: 'consumed', align: 'right',
                    render: (v: number) => fmt(v),
                  },
                  {
                    title: tr('allocation.status'), dataIndex: 'status',
                    render: (status: string) => (
                      <Tag>{tr(STATUS_KEYS[status as AllocationReservation['status']] ?? 'allocation.status')}</Tag>
                    ),
                  },
                  {
                    title: '', key: 'actions', align: 'right',
                    render: (_: unknown, row) => (
                      row.held > 0 ? (
                        <Space size={0}>
                          <Tooltip title={tr('allocation.consume')}>
                            <Button type="text" size="small"
                              aria-label={tr('allocation.consume')}
                              icon={<CheckOutlined />}
                              disabled={disabled || busy}
                              onClick={() => void act(() =>
                                consumeAllocation(identity, row.id))} />
                          </Tooltip>
                          <Tooltip title={tr('allocation.release')}>
                            <Button type="text" size="small"
                              aria-label={tr('allocation.release')}
                              icon={<RollbackOutlined />}
                              disabled={disabled || busy}
                              onClick={() => void act(() =>
                                releaseAllocation(identity, row.id))} />
                          </Tooltip>
                        </Space>
                      ) : null
                    ),
                  },
                ]}
              />
            </div>
          </>
        ) : null}
        {group ? (
          <Space direction="vertical" size={4} style={{ width: '100%' }}>
            <Space size="large" wrap>
              <span>{tr('allocation.matchGroup')}: <b>{group.groupKey}</b></span>
              <Tag>{tr(MATCH_STATUS_KEYS[group.status] ?? 'allocation.matchStatusOpen')}</Tag>
              <span>{tr('allocation.variance')}: {fmt(group.variance)}</span>
              <span>{tr('allocation.quantityVariance')}: {fmt(group.quantityVariance ?? 0)}</span>
              <span>{tr('allocation.priceSpread')}: {fmt(group.priceSpread ?? 0)}</span>
            </Space>
            {group.documents.map((doc) => (
              <Space key={doc.docKey} size="large" wrap>
                <span>{doc.masked ? '•••' : doc.docKey}</span>
                <Tag>{doc.side}</Tag>
                <span>{fmt(doc.matched)} / {fmt(doc.total)}</span>
                {doc.quantity != null ? (
                  <span>{tr('allocation.quantity')}: {fmt(doc.quantity)}</span>
                ) : null}
                {doc.unitPrice != null ? (
                  <span>{tr('allocation.unitPrice')}: {fmt(doc.unitPrice)}</span>
                ) : null}
              </Space>
            ))}
          </Space>
        ) : null}
      </Spin>
    </div>
  );
}
