// Logic thuần panel sổ cái: format tiền từ chuỗi thập phân
// (không qua float), nhãn trạng thái kỳ, tổng debit/credit journal.

export function formatAmount(value: string | number | null | undefined,
                             locale: string): string {
  if (value === null || value === undefined || value === '') return '—';
  const text = String(value);
  const match = /^(-?)(\d+)(?:\.(\d+))?$/.exec(text);
  if (!match) return text;
  const [, sign, intPart, fracPart] = match;
  const groupSep = locale.startsWith('vi') ? '.' : ',';
  const decimalSep = locale.startsWith('vi') ? ',' : '.';
  const grouped = intPart.replace(/\B(?=(\d{3})+(?!\d))/g, groupSep);
  const frac = fracPart ? fracPart.replace(/0+$/, '') : '';
  return `${sign}${grouped}${frac ? decimalSep + frac : ''}`;
}

export type PeriodStatus = 'OPEN' | 'CLOSED' | 'LOCKED';

export function periodTagColor(status: PeriodStatus): string {
  return status === 'OPEN' ? 'green'
    : status === 'CLOSED' ? 'gold' : 'default';
}

export function nextPeriodActions(
  status: PeriodStatus,
): Array<{ target: PeriodStatus; needsReason: boolean }> {
  if (status === 'OPEN') return [{ target: 'CLOSED', needsReason: false }];
  if (status === 'CLOSED') {
    return [
      { target: 'OPEN', needsReason: true },
      { target: 'LOCKED', needsReason: true },
    ];
  }
  return [];
}
