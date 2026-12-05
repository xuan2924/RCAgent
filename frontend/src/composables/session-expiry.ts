import type { QueryClient } from '@tanstack/vue-query'
import { setUnauthorizedHandler } from '../api/client'
import { closeAllRunSubscriptions } from '../api/agent'

interface ExpiryRouter { currentRoute: { value: { path: string } }; replace: (to: string) => unknown }
interface ExpirySession { username: string | null }

/** On a protected 401: clear the session, cancel and drop every query (stops polling and SSE-driven refetches), then go to login. */
export function installSessionExpiry({ client, router, session }: { client: QueryClient; router: ExpiryRouter; session: ExpirySession }) {
  let handling = false
  setUnauthorizedHandler(() => {
    if (handling) return
    handling = true
    session.username = null
    closeAllRunSubscriptions()
    void client.cancelQueries()
    client.clear()
    const redirect = router.currentRoute.value.path === '/login' ? Promise.resolve() : Promise.resolve(router.replace('/login'))
    void redirect.finally(() => { handling = false })
  })
}
