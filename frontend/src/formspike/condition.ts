import { Condition, ConditionNode } from './schema';

// Dịch cây điều kiện + chuỗi điều kiện flw.* của mình sang biểu thức amis
// (nội dung trong ${...}), nhất quán semantics phía server:
//   flw.isEmpty(var)     <=> var null / '' / mảng rỗng
//   flw.isNotEmpty(var)  <=> phủ định của isEmpty
//   flw.currentUser      <=> user hiện tại (adapter bơm vào form data
//                            dưới tên __flwCurrentUser)
// Chuỗi trần không chứa flw.* giữ nguyên để tương thích schema cũ.

export const FLW_CURRENT_USER_VARIABLE = '__flwCurrentUser';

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

export function isEmptyExpression(argument: string): string {
  return `(${argument} == null || ${argument} === ''`
    + ` || (Array.isArray(${argument}) && ${argument}.length === 0))`;
}

export function isNotEmptyExpression(argument: string): string {
  return `(${argument} != null && ${argument} !== ''`
    + ` && !(Array.isArray(${argument}) && ${argument}.length === 0))`;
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
    case 'empty':
      return isEmptyExpression(variableName(node.variable));
    case 'notEmpty':
      return isNotEmptyExpression(variableName(node.variable));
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

const FLW_CALL = /^flw\.(isEmpty|isNotEmpty)\s*\(\s*([A-Za-z_$][A-Za-z0-9_$]*(?:\.[A-Za-z_$][A-Za-z0-9_$]*)*|'(?:\\.|[^'\\])*'|"(?:\\.|[^"\\])*"|-?\d+(?:\.\d+)?|true|false|null)\s*\)/;
const FLW_CURRENT_USER = /^flw\.currentUser(?![A-Za-z0-9_$])/;
const FLW_ANY = /^flw\.([A-Za-z_$][A-Za-z0-9_$]*)/;

/**
 * Dịch flw.* trong chuỗi điều kiện trần sang biểu thức amis.
 * Không đụng vào nội dung trong string literal; flw.* không hỗ trợ thì
 * throw rõ ràng thay vì để amis evaluate sai lặng lẽ.
 */
export function translateFlwExpression(expression: string): string {
  let result = '';
  let index = 0;
  while (index < expression.length) {
    const char = expression[index];
    // String literal: sao nguyên văn.
    if (char === "'" || char === '"' || char === '`') {
      let end = index + 1;
      while (end < expression.length) {
        if (expression[end] === '\\') {
          end += 2;
          continue;
        }
        if (expression[end] === char) {
          end += 1;
          break;
        }
        end += 1;
      }
      result += expression.slice(index, end);
      index = end;
      continue;
    }
    const rest = expression.slice(index);
    // Chỉ nhận flw. ở đầu một identifier (không phải xflw. hay a.flw.).
    const precededByIdentifier = index > 0 && /[A-Za-z0-9_$.]/.test(expression[index - 1]);
    if (!precededByIdentifier && rest.startsWith('flw.')) {
      const call = FLW_CALL.exec(rest);
      if (call) {
        result += call[1] === 'isEmpty'
          ? isEmptyExpression(call[2])
          : isNotEmptyExpression(call[2]);
        index += call[0].length;
        continue;
      }
      const currentUser = FLW_CURRENT_USER.exec(rest);
      if (currentUser) {
        result += FLW_CURRENT_USER_VARIABLE;
        index += currentUser[0].length;
        continue;
      }
      const unknown = FLW_ANY.exec(rest);
      throw new Error(
        `Unsupported flw helper in condition: flw.${unknown?.[1] ?? ''} `
        + '(hỗ trợ flw.isEmpty(var), flw.isNotEmpty(var), flw.currentUser)',
      );
    }
    result += char;
    index += 1;
  }
  return result;
}

/** Trả về biểu thức amis dạng ${...} hoặc undefined nếu không có điều kiện. */
export function conditionToAmis(condition?: Condition): string | undefined {
  if (condition === undefined || condition === null || condition === '') {
    return undefined;
  }
  if (typeof condition !== 'string') {
    return `\${${conditionNodeToExpression(condition)}}`;
  }
  const trimmed = condition.trim();
  const unwrapped = trimmed.startsWith('${') && trimmed.endsWith('}')
    ? trimmed.slice(2, -1)
    : trimmed;
  return `\${${translateFlwExpression(unwrapped)}}`;
}

/** Phủ định điều kiện (enabledWhen -> amis disabledOn). */
export function negatedConditionToAmis(condition?: Condition): string | undefined {
  const expression = conditionToAmis(condition);
  if (!expression) {
    return undefined;
  }
  return `\${!(${expression.slice(2, -1)})}`;
}
