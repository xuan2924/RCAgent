import type { QueryClient } from '@tanstack/vue-query'
import { setUnauthorizedHandler } from '../../shared/api/client'

interface ExpiryRouter { currentRoute: { value: { path: string } }; replace: (to: string) => unknown }
interface ExpirySession { username: string | null }

/** On a protected 401: clear the session, cancel and drop every query (stops polling and SSE-driven refetches), then go to login. */
export function installSessionExpiry({ client, router, session, closeStreams }: { client: QueryClient; router: ExpiryRouter; session: ExpirySession; closeStreams: () => void }) {
  let handling = false
  setUnauthorizedHandler(() => {
    if (handling) return
    handling = true
    session.username = null
    closeStreams()
    void client.cancelQueries()
    client.clear()
    const redirect = router.currentRoute.value.path === '/login' ? Promise.resolve() : Promise.resolve(router.replace('/login'))
    void redirect.finally(() => { handling = false })
  })
}
