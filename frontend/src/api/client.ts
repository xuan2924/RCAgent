export class ApiError extends Error {
  constructor(public status: number, public code: string, message: string) { super(message) }
}

let unauthorizedHandler: (() => void) | null = null
/** Session expiry hook: the app registers cleanup (clear session, stop polling/SSE, go to login). */
export function setUnauthorizedHandler(handler: (() => void) | null) { unauthorizedHandler = handler }

export function isAbortError(error: unknown): boolean {
  return typeof error === 'object' && error !== null && 'name' in error && (error as { name?: unknown }).name === 'AbortError'
}

/** Aborts are lifecycle signals, not failures: never render them as an error notice. */
export function visibleError(error: unknown): Error | null {
  return error instanceof Error && !isAbortError(error) ? error : null
}
export function errorText(error: unknown): string {
  return visibleError(error)?.message ?? ''
}

export async function api<T>(path: string, options: RequestInit = {}): Promise<T> {
  const headers = new Headers(options.headers)
  if (options.method && !['GET', 'HEAD'].includes(options.method)) {
    const csrf = await api<{ headerName: string; token: string }>('/session/csrf')
    headers.set(csrf.headerName, csrf.token)
  }
  let response: Response
  try { response = await fetch(`/api${path}`, { ...options, headers, credentials: 'same-origin' }) }
  catch (error) {
    // Callers own cancellation: propagate AbortError unchanged so a query can be
    // discarded silently instead of being reported as a connectivity failure.
    if (isAbortError(error)) throw error
    throw new ApiError(0, 'NETWORK', '无法连接服务，请检查网络后重试')
  }
  if (!response.ok) {
    const body = await response.json().catch(() => ({}))
    if (response.status === 401) {
      // A wrong password is feedback for the login form, not an expired session.
      if (body.code !== 'INVALID_CREDENTIALS') unauthorizedHandler?.()
      throw new ApiError(401, body.code ?? 'UNAUTHENTICATED', body.message ?? '请先登录或重新登录')
    }
    throw new ApiError(response.status, body.code ?? 'REQUEST_FAILED', body.message ?? '请求失败，请刷新后重试')
  }
  if (response.status === 204) return undefined as T
  // Create endpoints answer 201 with no body; an empty success body is not a parse error.
  const text = await response.text()
  return (text ? JSON.parse(text) : undefined) as T
}
export function queryParams(query: object): URLSearchParams {
  const params = new URLSearchParams()
  for (const [key, value] of Object.entries(query)) if (value !== undefined && value !== null && value !== '') params.set(key, String(value))
  return params
}
export function json(body: unknown): RequestInit {
  return { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body) }
}
