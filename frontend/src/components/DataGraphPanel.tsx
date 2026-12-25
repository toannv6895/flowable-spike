import { useCallback, useEffect, useMemo, useState } from 'react';
import { Empty, Spin, Table, Tag, Tree } from 'antd';
import type { DataNode } from 'antd/es/tree';
import { ReloadOutlined } from '@ant-design/icons';
import { t as tr } from '../i18n';
import { ApiError, Identity } from '../api/types';
import {
  dataGraphApi, DataGraphDef, DataGraphNode, DataGraphSnapshot,
  DataGraphVersion, ExplosionResult, WhereUsedLine,
} from '../api/dataGraph';
import { Btn, IconBtn, SelectField, TextField } from '../ui';
import { InlineError, toastError, toastSuccess } from './ui';

// Màn hình graph dữ liệu generic (ADR-0013): chọn graph + node gốc,
// xem explosion nhiều cấp (quantity tích lũy, version từng cấp),
// where-used và danh sách version. Ít text, panel-fill, trạng thái
// loading/empty/error/no-permission rõ ràng.

function fmtQty(value: number): string {
  return new Intl.NumberFormat(undefined, {
    maximumFractionDigits: 6,
  }).format(value);
}

export function DataGraphPanel({ identity }: { identity: Identity }) {
  const [graphs, setGraphs] = useState<DataGraphDef[]>([]);
  const [graphKey, setGraphKey] = useState<string>('');
  const [nodes, setNodes] = useState<DataGraphNode[]>([]);
  const [root, setRoot] = useState<string>('');
  const [asOf, setAsOf] = useState<string>('');
  const [explosion, setExplosion] = useState<ExplosionResult | null>(
    null);
  const [whereUsed, setWhereUsed] = useState<WhereUsedLine[]>([]);
  const [versions, setVersions] = useState<DataGraphVersion[]>([]);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<unknown>(null);
  const [showCreate, setShowCreate] = useState(false);
  const [newKey, setNewKey] = useState('');
  const [newName, setNewName] = useState('');
  const [newRelation, setNewRelation] = useState('contains');
  const [newNodeKey, setNewNodeKey] = useState('');
  const [newNodeLabel, setNewNodeLabel] = useState('');
  const [quantity, setQuantity] = useState('1');
  const [consumerRef, setConsumerRef] = useState('LSX-001');
  const [snapshots, setSnapshots] = useState<DataGraphSnapshot[]>(
    []);
  const [whereUsedNode, setWhereUsedNode] = useState<string>('');

  const loadGraphs = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const list = await dataGraphApi.listGraphs(identity);
      setGraphs(list);
      setGraphKey((prev) => prev || list[0]?.key || '');
    } catch (e) {
      setError(e);
    } finally {
      setLoading(false);
    }
  }, [identity]);

  useEffect(() => { void loadGraphs(); }, [loadGraphs]);

  const loadGraphData = useCallback(async () => {
    if (!graphKey) return;
    setLoading(true);
    setError(null);
    try {
      const [nodeList, versionList, snapshotList] =
        await Promise.all([
          dataGraphApi.listNodes(identity, graphKey),
          dataGraphApi.listVersions(identity, graphKey),
          dataGraphApi.listSnapshots(identity, graphKey)
            .catch(() => [] as DataGraphSnapshot[]),
        ]);
      setNodes(nodeList);
      setVersions(versionList);
      setWhereUsedNode((prev) => (nodeList.some(
        (n) => n.nodeKey === prev)
        ? prev : nodeList[0]?.nodeKey ?? ''));
      setSnapshots(snapshotList);
      const childKeys = new Set(versionList.flatMap(
        (v) => v.edges.map((e) => e.childNodeKey)));
      const preferred = nodeList.find(
        (n) => !childKeys.has(n.nodeKey)) ?? nodeList[0];
      setRoot((prev) => (nodeList.some((n) => n.nodeKey === prev)
        ? prev : preferred?.nodeKey ?? ''));
    } catch (e) {
      setError(e);
    } finally {
      setLoading(false);
    }
  }, [identity, graphKey]);

  useEffect(() => { void loadGraphData(); }, [loadGraphData]);

  const runExplosion = useCallback(async () => {
    if (!graphKey || !root) return;
    setLoading(true);
    setError(null);
    try {
      const [exp, used] = await Promise.all([
        dataGraphApi.explode(identity, graphKey, root,
          asOf || undefined,
          Number(quantity) > 0 ? Number(quantity) : 1),
        dataGraphApi.whereUsed(identity, graphKey,
          whereUsedNode || root, asOf || undefined),
      ]);
      setExplosion(exp);
      setWhereUsed(used.lines);
    } catch (e) {
      setError(e);
      setExplosion(null);
    } finally {
      setLoading(false);
    }
  }, [identity, graphKey, root, asOf, quantity, whereUsedNode]);

  useEffect(() => { void runExplosion(); }, [runExplosion]);

  const treeData = useMemo<DataNode[]>(() => {
    if (!explosion) return [];
    const byPath = new Map<string, DataNode>();
    let rootNode: DataNode | null = null;
    for (const line of explosion.lines) {
      const node: DataNode = {
        key: line.path.join('/'),
        title: (
          <span>
            {line.label}
            <span style={{ opacity: 0.65 }}>
              {' '}× {fmtQty(line.cumulativeQuantity)}
              {line.unit ? ` ${line.unit}` : ''}
              {line.edgeType ? ` · ${line.edgeType}` : ''}
              {line.lossPercent
                ? ` · ${tr('dataGraph.loss')} `
                  + `${fmtQty(line.lossPercent)}%` : ''}
              {line.versionNo != null
                ? ` · v${line.versionNo}` : ''}
            </span>
            {line.masked && (
              <Tag style={{ marginLeft: 6 }}>
                {tr('dataGraph.masked')}
              </Tag>
            )}
          </span>
        ),
        children: [],
      };
      byPath.set(line.path.join('/'), node);
      if (line.level === 0) {
        rootNode = node;
      } else {
        const parent = byPath.get(
          line.path.slice(0, -1).join('/'));
        parent?.children?.push(node);
      }
    }
    return rootNode ? [rootNode] : [];
  }, [explosion]);

  const noPermission = error instanceof ApiError
    && error.status === 403;

  const createGraph = async () => {
    try {
      const created = await dataGraphApi.createGraph(identity, {
        key: newKey.trim(), name: newName.trim(),
        relationType: newRelation.trim() || 'contains',
      });
      toastSuccess(tr('dataGraph.created'));
      setShowCreate(false);
      setGraphKey(created.key);
      await loadGraphs();
    } catch (e) {
      toastError(e instanceof ApiError ? e.message
        : tr('dataGraph.createFailed'));
    }
  };

  const createSnapshot = async () => {
    if (!graphKey || !root) return;
    try {
      await dataGraphApi.createSnapshot(identity, graphKey, {
        rootNodeKey: root,
        asOf: asOf || undefined,
        quantity: Number(quantity) > 0 ? Number(quantity) : 1,
        consumerRef: consumerRef.trim() || undefined,
      });
      toastSuccess(tr('dataGraph.snapshotCreated'));
      await loadGraphData();
    } catch (e) {
      toastError(e instanceof ApiError ? e.message
        : tr('dataGraph.createFailed'));
    }
  };

  const addNode = async () => {
    if (!graphKey) return;
    try {
      await dataGraphApi.upsertNode(identity, graphKey, {
        nodeKey: newNodeKey.trim(), label: newNodeLabel.trim(),
      });
      setNewNodeKey('');
      setNewNodeLabel('');
      await loadGraphData();
    } catch (e) {
      toastError(e instanceof ApiError ? e.message
        : tr('dataGraph.createFailed'));
    }
  };

  return (
    <section data-region="datagraph.panel" className="card"
      style={{
        display: 'flex', flexDirection: 'column',
        height: 'calc(100vh - 132px)',
        minHeight: 0, padding: 16, gap: 12,
      }}>
      <div style={{
        display: 'flex', alignItems: 'center', gap: 8,
        flexWrap: 'wrap',
      }}>
        <h2 style={{ margin: 0, fontSize: 16 }}>
          {tr('dataGraph.title')}
        </h2>
        <SelectField
          aria-label={tr('dataGraph.graph')}
          value={graphKey}
          onChange={(e) => setGraphKey(e.target.value)}
          style={{ minWidth: 200 }}>
          {graphs.map((g) => (
            <option key={g.key} value={g.key}>
              {g.name} · {g.relationType}
            </option>
          ))}
        </SelectField>
        <SelectField
          aria-label={tr('dataGraph.rootNode')}
          value={root}
          onChange={(e) => setRoot(e.target.value)}
          style={{ minWidth: 180 }}>
          {nodes.map((n) => (
            <option key={n.nodeKey} value={n.nodeKey}>
              {n.label}
            </option>
          ))}
        </SelectField>
        <TextField
          aria-label={tr('dataGraph.asOf')}
          type="date" value={asOf}
          onChange={(e) => setAsOf(e.target.value)} />
        <TextField
          aria-label={tr('dataGraph.quantity')}
          placeholder={tr('dataGraph.quantity')}
          type="number" min="0" value={quantity}
          onChange={(e) => setQuantity(e.target.value)}
          style={{ width: 90 }} />
        <IconBtn label={tr('common.refresh')} dataIcon="refresh"
          icon={<ReloadOutlined aria-hidden />}
          onClick={() => { void loadGraphs(); void loadGraphData(); }} />
        <Btn variant="secondary"
          onClick={() => setShowCreate((v) => !v)}>
          {tr('dataGraph.newGraph')}
        </Btn>
        {explosion?.truncated && (
          <Tag color="warning">{tr('dataGraph.truncated')}</Tag>
        )}
      </div>

      {showCreate && (
        <div style={{ display: 'flex', gap: 8, flexWrap: 'wrap' }}>
          <TextField aria-label={tr('dataGraph.key')}
            placeholder={tr('dataGraph.key')} value={newKey}
            onChange={(e) => setNewKey(e.target.value)} />
          <TextField aria-label={tr('dataGraph.name')}
            placeholder={tr('dataGraph.name')} value={newName}
            onChange={(e) => setNewName(e.target.value)} />
          <TextField aria-label={tr('dataGraph.relationType')}
            placeholder={tr('dataGraph.relationType')}
            value={newRelation}
            onChange={(e) => setNewRelation(e.target.value)} />
          <Btn variant="primary" onClick={() => void createGraph()}>
            {tr('common.create')}
          </Btn>
        </div>
      )}

      {graphKey && (
        <div style={{ display: 'flex', gap: 8, flexWrap: 'wrap' }}>
          <TextField aria-label={tr('dataGraph.nodeKey')}
            placeholder={tr('dataGraph.nodeKey')} value={newNodeKey}
            onChange={(e) => setNewNodeKey(e.target.value)} />
          <TextField aria-label={tr('dataGraph.nodeLabel')}
            placeholder={tr('dataGraph.nodeLabel')}
            value={newNodeLabel}
            onChange={(e) => setNewNodeLabel(e.target.value)} />
          <Btn variant="secondary" onClick={() => void addNode()}>
            {tr('dataGraph.addNode')}
          </Btn>
        </div>
      )}

      <div style={{
        flex: 1, minHeight: 0, overflow: 'auto',
        display: 'grid', gridTemplateColumns: '1fr 1fr', gap: 16,
      }}>
        <div style={{ minHeight: 0, overflow: 'auto' }}>
          <h3 style={{ marginTop: 0 }}>
            {tr('dataGraph.explosion')}
          </h3>
          {loading && <Spin />}
          {!loading && noPermission && (
            <Empty description={tr('dataGraph.noPermission')} />
          )}
          {!loading && error != null && !noPermission && (
            <InlineError
              error={error instanceof ApiError ? error.message
                : tr('dataGraph.loadFailed')}
              onRetry={() => void runExplosion()} />
          )}
          {!loading && !error && treeData.length === 0 && (
            <Empty description={tr('dataGraph.empty')} />
          )}
          {!loading && treeData.length > 0 && (
            <Tree treeData={treeData} defaultExpandAll
              showLine selectable={false} />
          )}
        </div>
        <div style={{ minHeight: 0, overflow: 'auto' }}>
          <div style={{
            display: 'flex', alignItems: 'center', gap: 8,
          }}>
            <h3 style={{ marginTop: 0 }}>
              {tr('dataGraph.whereUsed')}
            </h3>
            <SelectField
              aria-label={tr('dataGraph.whereUsed')}
              value={whereUsedNode}
              onChange={(e) => setWhereUsedNode(e.target.value)}
              style={{ minWidth: 160, marginBottom: 8 }}>
              {nodes.map((n) => (
                <option key={n.nodeKey} value={n.nodeKey}>
                  {n.label}
                </option>
              ))}
            </SelectField>
          </div>
          {whereUsed.length === 0 && !loading ? (
            <Empty description={tr('dataGraph.empty')} />
          ) : (
            <Table size="small" pagination={false}
              rowKey={(r) => r.path.join('/')}
              dataSource={whereUsed}
              columns={[
                { title: tr('dataGraph.ancestor'),
                  dataIndex: 'label' },
                { title: tr('dataGraph.quantity'),
                  dataIndex: 'cumulativeQuantity',
                  render: (v: number) => fmtQty(v) },
                { title: tr('dataGraph.version'),
                  dataIndex: 'versionNo',
                  render: (v: number | null) =>
                    v != null ? `v${v}` : '—' },
              ]} />
          )}
          <h3>{tr('dataGraph.versions')}</h3>
          <Table size="small" pagination={false}
            rowKey="id" dataSource={versions}
            locale={{ emptyText: tr('dataGraph.empty') }}
            columns={[
              { title: tr('dataGraph.parentNode'),
                dataIndex: 'parentNodeKey',
                render: (v: string) => nodes.find(
                  (n) => n.nodeKey === v)?.label ?? v },
              { title: tr('dataGraph.version'),
                dataIndex: 'versionNo',
                render: (v: number) => `v${v}` },
              { title: tr('dataGraph.status'),
                dataIndex: 'status',
                render: (v: string) => (
                  <Tag color={v === 'PUBLISHED' ? 'green'
                    : 'default'}>{tr(v === 'PUBLISHED'
                      ? 'dataGraph.statusPublished'
                      : v === 'RETIRED'
                        ? 'dataGraph.statusRetired'
                        : 'dataGraph.statusDraft')}</Tag>) },
              { title: tr('dataGraph.effectiveFrom'),
                dataIndex: 'effectiveFrom' },
              { title: tr('dataGraph.effectiveTo'),
                dataIndex: 'effectiveTo',
                render: (v: string | null) => v ?? '—' },
            ]} />
          <h3>{tr('dataGraph.snapshots')}</h3>
          <div style={{
            display: 'flex', gap: 8, flexWrap: 'wrap',
            marginBottom: 8,
          }}>
            <TextField
              aria-label={tr('dataGraph.consumerRef')}
              placeholder={tr('dataGraph.consumerRef')}
              value={consumerRef}
              onChange={(e) => setConsumerRef(e.target.value)} />
            <Btn variant="primary"
              onClick={() => void createSnapshot()}>
              {tr('dataGraph.createSnapshot')}
            </Btn>
          </div>
          <Table size="small" pagination={false}
            rowKey="id" dataSource={snapshots}
            locale={{ emptyText: tr('dataGraph.empty') }}
            columns={[
              { title: tr('dataGraph.consumerRef'),
                dataIndex: 'consumerRef',
                render: (v: string | null) => v ?? '—' },
              { title: tr('dataGraph.asOf'), dataIndex: 'asOf' },
              { title: tr('dataGraph.quantity'),
                dataIndex: 'rootQuantity',
                render: (v: number) => fmtQty(v) },
              { title: tr('dataGraph.totals'),
                render: (_: unknown, r: DataGraphSnapshot) => (
                  <span style={{ fontSize: 12 }}>
                    {Object.entries(r.explosion.totals)
                      .filter(([k]) => k !== r.rootNodeKey
                        && !k.startsWith(`${r.rootNodeKey}|`))
                      .map(([k, v]) => {
                        const [nodeKey, unit] = k.split('|');
                        const label = nodes.find(
                          (n) => n.nodeKey === nodeKey)?.label
                          ?? nodeKey;
                        return `${label}: ${fmtQty(v)}`
                          + (unit ? ` ${unit}` : '');
                      })
                      .join(' · ')}
                  </span>) },
              { title: 'Hash', dataIndex: 'contentHash',
                render: (v: string) => v.slice(0, 8) },
            ]} />
        </div>
      </div>
    </section>
  );
}
