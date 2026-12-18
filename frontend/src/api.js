const unsafe = method => !['GET', 'HEAD', 'OPTIONS', 'TRACE'].includes(method)

export async function apiFetch(path, options = {}) {
  const headers = new Headers(options.headers)
  if (unsafe((options.method || 'GET').toUpperCase())) {
    const response = await fetch('/api/auth/csrf', { cache: 'no-store' })
    if (!response.ok) throw new Error('Could not initialize a secure request. Try again.')
    const { headerName, token } = await response.json()
    headers.set(headerName, token)
  }

  const response = await fetch(path, { ...options, headers })
  if (response.status === 401 && path.startsWith('/api/expenses')) {
    window.dispatchEvent(new Event('ledger-session-ended'))
  }
  return response
}
