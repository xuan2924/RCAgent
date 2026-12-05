import { createRouter, createWebHistory } from 'vue-router'
import { useSession } from './stores/session'
import { ApiError } from './api/client'
import LoginView from './views/LoginView.vue'
import UnavailableView from './views/UnavailableView.vue'
import TasksView from './views/TasksView.vue'
import TaskDetailView from './views/task-detail/TaskDetailView.vue'
import LogsView from './views/LogsView.vue'
export const router = createRouter({ history: createWebHistory(), routes: [
  { path: '/', redirect: '/tasks' }, { path: '/login', component: LoginView },
  { path: '/unavailable', component: UnavailableView },
  { path: '/logs', component: LogsView },
  { path: '/alerts', component: () => import('./views/AlertsView.vue') },
  { path: '/knowledge', component: () => import('./views/knowledge/KnowledgeView.vue') },
  { path: '/deliveries', component: () => import('./views/DeliveriesView.vue') },
  { path: '/configuration', component: () => import('./views/configuration/AgentConfigurationView.vue') },
  { path: '/aliases', component: () => import('./views/AliasAdminView.vue') },
  { path: '/metrics', component: () => import('./views/MetricsView.vue') },
  { path: '/traces', component: () => import('./views/TracesView.vue') },
  { path: '/evidence', component: () => import('./views/EvidenceView.vue') },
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
