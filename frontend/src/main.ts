import { createApp } from 'vue'
import { createPinia } from 'pinia'
import { VueQueryPlugin, QueryClient } from '@tanstack/vue-query'
import { router } from './router'
import App from './App.vue'
import { installSessionExpiry } from './features/session/session-expiry'
import { useSession } from './features/session/store'
import { closeAllRunSubscriptions } from './features/tasks/detail/api/agent-run'
import './style.css'
const app = createApp(App)
const pinia = createPinia()
const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false, staleTime: 5000 } } })
app.use(pinia)
app.use(VueQueryPlugin, { queryClient })
app.use(router)
installSessionExpiry({ client: queryClient, router, session: useSession(pinia), closeStreams: closeAllRunSubscriptions })
app.mount('#app')
