/**
 * Shared fetch with timeout/abort (Robert L77).
 *
 * Raw fetch( call sites previously had no deadline: a hung backend
 * or proxy left the UI spinning forever and the request could not
 * be cancelled. fetchWithTimeout merges a per-request deadline
 * with an optional caller signal; whichever fires first aborts.
 * A timeout surfaces as a DOMException named "TimeoutError"
 * (AbortSignal.timeout semantics), a caller abort as "AbortError",
 * so callers can tell them apart. Streaming/SSE call sites keep
 * their own long-lived AbortController and must not use the
 * default deadline.
 */

export const DEFAULT_REQUEST_TIMEOUT_MS = 30_000;

export interface FetchWithTimeoutInit extends RequestInit {
  /** Deadline in ms; 0 or negative disables the deadline. */
  timeoutMs?: number;
}

export async function fetchWithTimeout(
  input: RequestInfo | URL,
  init: FetchWithTimeoutInit = {},
): Promise<Response> {
  const { timeoutMs = DEFAULT_REQUEST_TIMEOUT_MS, signal, cache, ...rest } =
    init;
  const signals: AbortSignal[] = [];
  if (signal) signals.push(signal);
  if (timeoutMs > 0) signals.push(AbortSignal.timeout(timeoutMs));
  const merged =
    signals.length === 0
      ? undefined
      : signals.length === 1
        ? signals[0]
        : AbortSignal.any(signals);
  // API responses must never be served stale from the HTTP cache
  // (L54 freshness); callers may opt back in explicitly.
  return fetch(input, { ...rest, cache: cache ?? 'no-store', signal: merged });
}

export function isTimeoutError(error: unknown): boolean {
  return (
    error instanceof DOMException && error.name === 'TimeoutError'
  );
}
