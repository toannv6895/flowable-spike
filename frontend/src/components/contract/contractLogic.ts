// Typed contract BPMN/CMMN/DMN (P1): kiểu + hàm thuần.
export interface ContractField {
  name: string; type: string; required: boolean;
  description?: string;
}
export interface ContractView {
  modelType: string; modelKey: string; contractVersion: number;
  modelVersion: number; inputs: ContractField[];
  outputs: ContractField[]; updatedBy?: string | null;
}
export interface ContractSaveResult {
  contract: ContractView; breaking: boolean; changes: string[];
}
export interface ContractPin {
  consumerType: string; consumerKey: string; bindingMode: string;
  pinnedContractVersion?: number | null;
}
export interface ContractImpact {
  contractVersion: number; breaking: boolean; changes: string[];
  consumers: ContractPin[]; affectedConsumers: string[];
}
export const FIELD_TYPES = [
  'string', 'long', 'double', 'boolean', 'date', 'datetime',
  'object', 'array', 'any',
];

/** Mỗi dòng: name:type[:required] — required ghi dấu * cuối type. */
export function parseFields(text: string): ContractField[] {
  const fields: ContractField[] = [];
  for (const line of text.split('\n')) {
    const trimmed = line.trim();
    if (!trimmed) continue;
    const [name, rawType] = trimmed.split(':').map((s) => s.trim());
    if (!name) continue;
    const required = (rawType ?? '').endsWith('*');
    const type = (rawType ?? 'any').replace(/\*$/, '') || 'any';
    fields.push({ name, type, required, description: '' });
  }
  return fields;
}

export function formatFields(fields: ContractField[] | undefined): string {
  return (fields ?? []).map((field) =>
    `${field.name}:${field.type}${field.required ? '*' : ''}`)
    .join('\n');
}

export function fieldError(fields: ContractField[]): string | null {
  const names = new Set<string>();
  for (const field of fields) {
    if (!/^[A-Za-z_][A-Za-z0-9_]{0,63}$/.test(field.name)) {
      return field.name;
    }
    if (!FIELD_TYPES.includes(field.type)) return field.type;
    if (names.has(field.name)) return field.name;
    names.add(field.name);
  }
  return null;
}
