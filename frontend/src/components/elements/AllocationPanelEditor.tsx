import { t as tr } from '../../i18n';
import type { FormComponent } from '../../formspike/schema';
import { TextField } from '../../ui';

// Panel thuộc tính builder cho allocationPanel: designer bind
// pool/demand/nhóm cấn trừ bằng khoá; runtime gọi API thật, element
// không tự ghi tồn/số dư (ADR-0014).
export function AllocationPanelEditor({
  component, onPatch,
}: {
  component: FormComponent;
  onPatch: (patch: Partial<FormComponent>) => void;
}) {
  const config = component.allocationPanel ?? {};
  const patch = (next: Partial<typeof config>) => onPatch({
    allocationPanel: { ...config, ...next },
  });
  const field = (
    labelKey: 'allocation.poolKey' | 'allocation.poolKeys'
      | 'allocation.strategy' | 'allocation.demandTypeKey'
      | 'allocation.demandRef' | 'allocation.demandRefVariable'
      | 'allocation.matchGroupKey',
    value: string | undefined,
    apply: (value: string | undefined) => void,
  ) => (
    <div className="field">
      <label>{tr(labelKey)}</label>
      <TextField aria-label={tr(labelKey)} value={value ?? ''}
        onChange={(event) =>
          apply(event.target.value.trim() || undefined)} />
    </div>
  );
  return (
    <>
      {field('allocation.poolKey', config.poolKey,
        (poolKey) => patch({ poolKey }))}
      {field('allocation.poolKeys', config.poolKeys,
        (poolKeys) => patch({ poolKeys }))}
      {field('allocation.strategy', config.strategy,
        (strategy) => patch({
          strategy: strategy === 'FEFO' ? 'FEFO'
            : strategy === 'FIFO' ? 'FIFO' : undefined,
        }))}
      {field('allocation.demandTypeKey', config.demandTypeKey,
        (demandTypeKey) => patch({ demandTypeKey }))}
      {field('allocation.demandRef', config.demandRef,
        (demandRef) => patch({ demandRef }))}
      {field('allocation.demandRefVariable', config.demandRefVariable,
        (demandRefVariable) => patch({ demandRefVariable }))}
      {field('allocation.matchGroupKey', config.matchGroupKey,
        (matchGroupKey) => patch({ matchGroupKey }))}
    </>
  );
}
