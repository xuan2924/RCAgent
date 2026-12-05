import { createRouter, createWebHistory } from 'vue-router'
import { useSession } from './features/session/store'
import { ApiError } from './shared/api/client'
import LoginView from './features/session/LoginView.vue'
import UnavailableView from './features/session/UnavailableView.vue'
import TasksView from './features/tasks/TasksView.vue'
import TaskDetailView from './features/tasks/detail/TaskDetailView.vue'
import LogsView from './features/logs/LogsView.vue'
export const router = createRouter({ history: createWebHistory(), routes: [
  { path: '/', redirect: '/tasks' }, { path: '/login', component: LoginView },
  { path: '/unavailable', component: UnavailableView },
  { path: '/logs', component: LogsView },
  { path: '/alerts', component: () => import('./features/alerts/AlertsView.vue') },
  { path: '/knowledge', component: () => import('./features/knowledge/KnowledgeView.vue') },
  { path: '/deliveries', component: () => import('./features/deliveries/DeliveriesView.vue') },
  { path: '/configuration', component: () => import('./features/configuration/AgentConfigurationView.vue') },
  { path: '/aliases', component: () => import('./features/aliases/AliasAdminView.vue') },
  { path: '/metrics', component: () => import('./features/metrics/MetricsView.vue') },
  { path: '/traces', component: () => import('./features/traces/TracesView.vue') },
  { path: '/evidence', component: () => import('./features/evidence/EvidenceView.vue') },
  { path: '/tasks', component: TasksView }, { path: '/tasks/:id', component: TaskDetailView },
  { path: '/:pathMatch(.*)*', redirect: '/tasks' },
] })
router.beforeEach(async to => {
  if (['/login', '/unavailable'].includes(to.path)) return
  const session = useSession()
  try { await session.refresh() }
  catch (error) {
    session.username = null
    if (error instanceof ApiError && error.status === 401) return '/login'
    return '/unavailable'
  }
})
