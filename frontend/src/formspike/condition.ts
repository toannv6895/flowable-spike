import { Condition, ConditionNode } from './schema';

// Dịch cây điều kiện của mình sang biểu thức amis (nội dung trong ${...}).
// Chuỗi trần giữ nguyên để tương thích schema cũ.

const COMPARISON: Record<string, string> = {
  eq: '===', ne: '!==', gt: '>', gte: '>=', lt: '<', lte: '<=',
};

function literal(value: string | number | boolean): string {
  if (typeof value === 'string') {
    return `'${value.replace(/\\/g, '\\\\').replace(/'/g, "\\'")}'`;
  }
  return String(value);
}

function variableName(name: string): string {
  if (!/^[A-Za-z_$][A-Za-z0-9_$]*$/.test(name)) {
    throw new Error(`Invalid variable name in condition: ${name}`);
  }
  return name;
}

export function conditionNodeToExpression(node: ConditionNode): string {
  switch (node.op) {
    case 'and':
    case 'or': {
      if (node.conditions.length === 0) {
        return node.op === 'and' ? 'true' : 'false';
      }
      const joiner = node.op === 'and' ? ' && ' : ' || ';
      return `(${node.conditions.map(conditionNodeToExpression).join(joiner)})`;
    }
    case 'not':
      return `!${conditionNodeToExpression(node.condition)}`;
    case 'empty': {
      const v = variableName(node.variable);
      return `(${v} == null || ${v} === '')`;
    }
    case 'notEmpty': {
      const v = variableName(node.variable);
      return `(${v} != null && ${v} !== '')`;
    }
    case 'in': {
      const v = variableName(node.variable);
      const values = node.values.map(literal).join(', ');
      return `[${values}].includes(${v})`;
    }
    default: {
      const operator = COMPARISON[node.op];
      if (!operator) {
        throw new Error(`Unsupported condition op: ${(node as { op: string }).op}`);
      }
      return `${variableName(node.variable)} ${operator} ${literal(node.value)}`;
    }
  }
}

/** Trả về biểu thức amis dạng ${...} hoặc undefined nếu không có điều kiện. */
export function conditionToAmis(condition?: Condition): string | undefined {
  if (condition === undefined || condition === null || condition === '') {
    return undefined;
  }
  const expression = typeof condition === 'string'
    ? condition
    : conditionNodeToExpression(condition);
  return `\${${expression}}`;
}
