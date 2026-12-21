// Negative cache cho task không gắn form (wave1 runtime-2):
// formKey=null đã biết chắc thì không gọi endpoint form; còn
// placeholder deep-link/search (formKey chưa biết) chỉ được dò
// endpoint đúng một lần cho mỗi tenant+task trong phiên, các lần
// mount/identity đổi sau đó hiện "Chưa gắn form" ngay thay vì
// nhận 404 lặp lại.
const noFormTasks = new Set<string>();

export function noFormCacheKey(tenant: string, taskId: string): string {
  return `${tenant}:${taskId}`;
}

export function isKnownNoFormTask(tenant: string, taskId: string): boolean {
  return noFormTasks.has(noFormCacheKey(tenant, taskId));
}

export function rememberNoFormTask(tenant: string, taskId: string): void {
  noFormTasks.add(noFormCacheKey(tenant, taskId));
}

/** Chỉ dùng trong test để cô lập các case. */
export function clearNoFormCacheForTest(): void {
  noFormTasks.clear();
}
