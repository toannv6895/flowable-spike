import { useEffect, useMemo, useState } from 'react';
import { TreeSelect } from 'antd';
import { t as tr } from '../../i18n';
import { ApiError, Identity } from '../../api/types';
import { dataGraphApi, PickerNode } from '../../api/dataGraph';
import type { TreeSelectDataGraphConfig } from '../../formspike/schema';

// treeSelect bind graph dữ liệu generic (ADR-0013): nạp cây thật từ
// /api/data-graphs/{graph}/picker theo graphKey/root/relation/asOf
// khai trong properties. Loading/error/no-permission/empty rõ ràng,
// không placeholder giả.

interface Props {
  identity?: Identity;
  config: TreeSelectDataGraphConfig;
  multiple: boolean;
  checkable: boolean;
  onlyLeaf?: boolean;
  disabled?: boolean;
  placeholder?: string;
  ariaLabel?: string;
  value?: unknown;
  onChange?: (value: unknown) => void;
}

function toTreeData(node: PickerNode, onlyLeaf: boolean,
  path: string): {
  title: string; value: string; key: string;
  selectable: boolean; children: ReturnType<typeof toTreeData>[];
} {
  const key = path ? `${path}/${node.value}` : node.value;
  const children = node.children.map(
    (child) => toTreeData(child, onlyLeaf, key));
  return {
    title: node.masked ? tr('dataGraph.masked') : node.title,
    value: node.value,
    key,
    selectable: !onlyLeaf || children.length === 0,
    children,
  };
}

export default function DataGraphTreeField(props: Props) {
  const { identity, config } = props;
  const [root, setRoot] = useState<PickerNode | null>(null);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<ApiError | null>(null);

  const asOf = config.asOfMode === 'fixed' ? config.asOf : undefined;
  useEffect(() => {
    if (!identity || !config.graphKey || !config.rootNodeKey) {
      setRoot(null);
      return;
    }
    let cancelled = false;
    setLoading(true);
    setError(null);
    dataGraphApi.picker(identity, config.graphKey,
      config.rootNodeKey, asOf, config.maxDepth)
      .then((result) => {
        if (!cancelled) setRoot(result.root);
      })
      .catch((e: unknown) => {
        if (!cancelled) {
          setError(e instanceof ApiError ? e
            : new ApiError('NETWORK_ERROR',
              tr('dataGraph.loadFailed'), 0));
          setRoot(null);
        }
      })
      .finally(() => {
        if (!cancelled) setLoading(false);
      });
    return () => { cancelled = true; };
  }, [identity, config.graphKey, config.rootNodeKey, asOf,
    config.maxDepth]);

  const treeData = useMemo(
    () => (root ? [toTreeData(root, props.onlyLeaf === true, '')]
      : []),
    [root, props.onlyLeaf]);

  if (error) {
    return (
      <TreeSelect
        disabled
        style={{ width: '100%' }}
        placeholder={error.status === 403
          ? tr('dataGraph.noPermission')
          : tr('dataGraph.loadFailed')}
        treeData={[]}
        aria-label={props.ariaLabel}
        data-testid="datagraph-tree-select-error"
      />
    );
  }
  return (
    <TreeSelect
      disabled={props.disabled}
      placeholder={props.placeholder}
      style={{ width: '100%' }}
      aria-label={props.ariaLabel}
      treeData={treeData}
      treeCheckable={props.checkable}
      multiple={props.multiple}
      showSearch
      allowClear
      treeDefaultExpandAll
      treeNodeFilterProp="title"
      loading={loading}
      notFoundContent={loading ? undefined : tr('dataGraph.empty')}
      value={props.multiple
        ? (Array.isArray(props.value)
          ? props.value as string[] : [])
        : (props.value as string | undefined) || undefined}
      onChange={(value) => props.onChange?.(value ?? undefined)}
      data-testid="datagraph-tree-select"
    />
  );
}
