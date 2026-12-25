import { t as tr, useLocale } from '../../i18n';
import { useCallback, useEffect, useState } from 'react';
import {
  Alert, Empty, Input, Modal, Select, Spin, Table, Tabs, Tag,
} from 'antd';
import { LockOutlined, ReloadOutlined, UndoOutlined } from '@ant-design/icons';
import type { Identity } from '../../api/types';
import {
  LedgerApiError, ledgerApi,
  type LedgerBalance, type LedgerBook, type LedgerJournal,
  type LedgerPeriod, type LedgerTemplate,
} from '../../api/ledger';
import { Btn, IconBtn } from '../../ui';
import { toastError, toastSuccess } from '../ui';
import {
  formatAmount, nextPeriodActions, periodTagColor,
} from './ledgerLogic';

// Panel sổ cái (Hub + element ledgerHistory dùng chung): số dư suy
// từ journal, lịch sử journal, kỳ open/closed/locked, ghi từ mẫu.
// Ít chữ, bảng kéo hết panel, cuộn nội bộ; trạng thái
// loading/empty/error/no-permission tách rõ.

export interface LedgerPanelProps {
  identity: Identity;
  /** Element bind: khoá sổ cố định, ẩn chọn sổ. */
  fixedBookKey?: string;
  accountKey?: string;
  compact?: boolean;
}

export function LedgerPanel({
  identity, fixedBookKey, accountKey, compact,
}: LedgerPanelProps) {
  const locale = useLocale();
  const [books, setBooks] = useState<LedgerBook[]>([]);
  const [bookKey, setBookKey] = useState<string | undefined>(fixedBookKey);
  const [balances, setBalances] = useState<LedgerBalance[]>([]);
  const [journals, setJournals] = useState<LedgerJournal[]>([]);
  const [periods, setPeriods] = useState<LedgerPeriod[]>([]);
  const [templates, setTemplates] = useState<LedgerTemplate[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [forbidden, setForbidden] = useState(false);
  const [postOpen, setPostOpen] = useState(false);
  const [templateKey, setTemplateKey] = useState<string>();
  const [amount, setAmount] = useState('');
  const [dimensionText, setDimensionText] = useState('');

  const load = useCallback(async (selected?: string) => {
    setLoading(true);
    setError(null);
    setForbidden(false);
    try {
      const bookRows = fixedBookKey
        ? [{ bookKey: fixedBookKey, name: fixedBookKey, lastSeq: 0,
            lastHash: null }]
        : await ledgerApi.books(identity);
      setBooks(bookRows);
      const current = selected ?? bookKey ?? bookRows[0]?.bookKey;
      setBookKey(current);
      if (!current) {
        setBalances([]);
        setJournals([]);
        setPeriods([]);
        setTemplates([]);
        return;
      }
      const [balanceRows, journalRows, periodRows, templateRows] =
        await Promise.all([
          ledgerApi.balances(identity, current),
          ledgerApi.journals(identity, current, accountKey, 50),
          ledgerApi.periods(identity, current),
          ledgerApi.templates(identity, current),
        ]);
      setBalances(balanceRows);
      setJournals(journalRows);
      setPeriods(periodRows);
      setTemplates(templateRows.filter((t) => t.active));
    } catch (ex) {
      if (ex instanceof LedgerApiError && ex.forbidden) {
        setForbidden(true);
      } else {
        setError(ex instanceof Error ? ex.message : String(ex));
      }
    } finally {
      setLoading(false);
    }
    // bookKey cố ý ngoài deps: load(selected) là đường đổi sổ.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [identity, fixedBookKey, accountKey]);

  useEffect(() => {
    void load();
  }, [load]);

  const transition = async (period: LedgerPeriod, target: string,
                            needsReason: boolean) => {
    if (!bookKey) return;
    let reason: string | null = null;
    if (needsReason) {
      reason = window.prompt(tr('ledger.reasonPrompt'));
      if (!reason) return;
    }
    try {
      await ledgerApi.transitionPeriod(
        identity, bookKey, period.periodKey, target, reason,
        period.version);
      toastSuccess(tr('ledger.periodUpdated'));
      await load(bookKey);
    } catch (ex) {
      toastError(ex instanceof Error ? ex.message : String(ex));
    }
  };

  const reverse = async (journal: LedgerJournal) => {
    if (!bookKey) return;
    const reason = window.prompt(tr('ledger.reasonPrompt'));
    if (!reason) return;
    try {
      await ledgerApi.reverseJournal(
        identity, bookKey, journal.journalId, reason);
      toastSuccess(tr('ledger.reversed'));
      await load(bookKey);
    } catch (ex) {
      toastError(ex instanceof Error ? ex.message : String(ex));
    }
  };

  const post = async () => {
    if (!bookKey || !templateKey || !amount) return;
    const dimensions: Record<string, string> = {};
    for (const part of dimensionText.split(',')) {
      const [key, value] = part.split('=').map((s) => s.trim());
      if (key && value) dimensions[key] = value;
    }
    try {
      await ledgerApi.postFromTemplate(
        identity, bookKey, templateKey, amount, dimensions,
        new Date().toISOString().slice(0, 10));
      setPostOpen(false);
      setAmount('');
      toastSuccess(tr('ledger.posted'));
      await load(bookKey);
    } catch (ex) {
      toastError(ex instanceof Error ? ex.message : String(ex));
    }
  };

  if (forbidden) {
    return (
      <section className="hub-panel" data-region="hub.ledger"
        aria-label={tr('ledger.title')}>
        <Alert type="warning" showIcon
          message={tr('ledger.noPermission')} />
      </section>
    );
  }

  const money = (value: string) => formatAmount(value, locale);

  return (
    <section className="hub-panel" data-region="hub.ledger"
      aria-label={tr('ledger.title')}
      style={{ display: 'flex', flexDirection: 'column', minHeight: 0 }}>
      <div style={{
        display: 'flex', gap: 8, alignItems: 'center',
        padding: '8px 0', flexWrap: 'wrap',
      }}>
        {!fixedBookKey && (
          <Select
            aria-label={tr('ledger.book')}
            value={bookKey}
            style={{ minWidth: 220 }}
            options={books.map((b) => ({
              value: b.bookKey, label: `${b.name} (${b.bookKey})`,
            }))}
            onChange={(value) => void load(value)}
            notFoundContent={tr('ledger.noBooks')}
          />
        )}
        <IconBtn label={tr('common.refresh')} dataIcon="refresh"
          icon={<ReloadOutlined aria-hidden />}
          onClick={() => void load(bookKey)} />
        {!compact && templates.length > 0 && (
          <Btn variant="primary" size="sm" type="button"
            onClick={() => setPostOpen(true)}>
            {tr('ledger.postFromTemplate')}
          </Btn>
        )}
      </div>
      {error && <Alert type="error" showIcon message={error} />}
      <Spin spinning={loading}>
        {!loading && books.length === 0 && !fixedBookKey ? (
          <Empty description={tr('ledger.noBooks')} />
        ) : (
          <Tabs
            items={[
              {
                key: 'balances',
                label: tr('ledger.balances'),
                children: (
                  <Table<LedgerBalance>
                    rowKey={(row) => `${row.accountKey}|${row.currency}`}
                    dataSource={balances}
                    pagination={false}
                    scroll={{ y: 'calc(100dvh - 360px)' }}
                    locale={{ emptyText: tr('ledger.noBalances') }}
                    columns={[
                      { title: tr('ledger.account'),
                        dataIndex: 'accountKey' },
                      { title: tr('ledger.currency'),
                        dataIndex: 'currency', width: 110 },
                      { title: tr('ledger.debit'), align: 'right',
                        render: (_, row) => money(row.debitTotal) },
                      { title: tr('ledger.credit'), align: 'right',
                        render: (_, row) => money(row.creditTotal) },
                      { title: tr('ledger.balance'), align: 'right',
                        render: (_, row) => (
                          <strong>{money(row.balance)}</strong>) },
                    ]}
                  />
                ),
              },
              {
                key: 'journals',
                label: tr('ledger.journals'),
                children: (
                  <Table<LedgerJournal>
                    rowKey="journalId"
                    dataSource={journals}
                    pagination={false}
                    scroll={{ y: 'calc(100dvh - 360px)' }}
                    locale={{ emptyText: tr('ledger.noJournals') }}
                    expandable={{
                      expandedRowRender: (row) => (
                        <Table
                          rowKey="lineNo"
                          dataSource={row.lines}
                          pagination={false}
                          size="small"
                          columns={[
                            { title: tr('ledger.account'),
                              dataIndex: 'accountKey' },
                            { title: tr('ledger.side'),
                              render: (_, line) => tr(
                                line.side === 'DEBIT'
                                  ? 'ledger.debit' : 'ledger.credit') },
                            { title: tr('ledger.amount'), align: 'right',
                              render: (_, line) => money(line.amount) },
                            { title: tr('ledger.currency'),
                              dataIndex: 'currency' },
                            { title: tr('ledger.dimensions'),
                              render: (_, line) => Object.entries(
                                line.dimensions)
                                .map(([k, v]) => `${k}=${v}`).join(', ') },
                          ]}
                        />
                      ),
                    }}
                    columns={[
                      { title: '#', dataIndex: 'seq', width: 64 },
                      { title: tr('ledger.effectiveDate'),
                        dataIndex: 'effectiveDate', width: 130 },
                      { title: tr('ledger.kind'), width: 130,
                        render: (_, row) => tr(
                          `ledger.kind${row.kind}` as never) },
                      { title: tr('ledger.period'),
                        dataIndex: 'periodKey', width: 130 },
                      { title: tr('ledger.memo'),
                        render: (_, row) => row.memo ?? '—' },
                      { title: tr('ledger.source'),
                        render: (_, row) => row.sourceType
                          ? `${row.sourceType}/${row.sourceId ?? ''}`
                          : '—' },
                      {
                        title: '', width: 56,
                        render: (_, row) => (
                          row.kind !== 'REVERSAL' && !row.reversedBy
                            ? (
                              <IconBtn label={tr('ledger.reverse')}
                                dataIcon="undo"
                                icon={<UndoOutlined aria-hidden />}
                                onClick={() => void reverse(row)} />
                            ) : null),
                      },
                    ]}
                  />
                ),
              },
              {
                key: 'periods',
                label: tr('ledger.periods'),
                children: (
                  <Table<LedgerPeriod>
                    rowKey="periodKey"
                    dataSource={periods}
                    pagination={false}
                    scroll={{ y: 'calc(100dvh - 360px)' }}
                    locale={{ emptyText: tr('ledger.noPeriods') }}
                    columns={[
                      { title: tr('ledger.period'),
                        dataIndex: 'periodKey' },
                      { title: tr('ledger.from'), dataIndex: 'startsOn' },
                      { title: tr('ledger.to'), dataIndex: 'endsOn' },
                      {
                        title: tr('ledger.status'),
                        render: (_, row) => (
                          <Tag color={periodTagColor(row.status)}
                            icon={row.status === 'LOCKED'
                              ? <LockOutlined aria-hidden /> : undefined}>
                            {tr(`ledger.period${row.status}`)}
                          </Tag>),
                      },
                      {
                        title: '', align: 'right',
                        render: (_, row) => (
                          <span style={{ display: 'inline-flex', gap: 6 }}>
                            {nextPeriodActions(row.status).map((action) => (
                              <Btn key={action.target} variant="secondary"
                                size="sm" type="button"
                                onClick={() => void transition(
                                  row, action.target, action.needsReason)}>
                                {tr(`ledger.periodTo${action.target}`)}
                              </Btn>
                            ))}
                          </span>),
                      },
                    ]}
                  />
                ),
              },
            ]}
          />
        )}
      </Spin>
      <Modal
        open={postOpen}
        title={tr('ledger.postFromTemplate')}
        onCancel={() => setPostOpen(false)}
        onOk={() => void post()}
        okText={tr('ledger.post')}
        cancelText={tr('common.cancel')}
      >
        <div style={{ display: 'grid', gap: 10 }}>
          <Select
            aria-label={tr('ledger.template')}
            value={templateKey}
            placeholder={tr('ledger.template')}
            style={{ width: '100%' }}
            options={templates.map((t) => ({
              value: t.templateKey, label: `${t.name} (${t.templateKey})`,
            }))}
            onChange={setTemplateKey}
          />
          <Input
            aria-label={tr('ledger.amount')}
            placeholder={tr('ledger.amount')}
            inputMode="decimal"
            value={amount}
            onChange={(e) => setAmount(e.target.value)}
          />
          <Input
            aria-label={tr('ledger.dimensions')}
            placeholder={tr('ledger.dimensionsPlaceholder')}
            value={dimensionText}
            onChange={(e) => setDimensionText(e.target.value)}
          />
        </div>
      </Modal>
    </section>
  );
}
