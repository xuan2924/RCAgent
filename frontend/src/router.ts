import { createRouter, createWebHistory } from 'vue-router'
import { useSession } from './stores/session'
import { ApiError } from './api/client'
import LoginView from './views/LoginView.vue'
import TasksView from './views/TasksView.vue'
import TaskDetailView from './views/TaskDetailView.vue'
export const router = createRouter({ history: createWebHistory(), routes: [
  { path: '/', redirect: '/tasks' }, { path: '/login', component: LoginView },
  { path: '/tasks', component: TasksView }, { path: '/tasks/:id', component: TaskDetailView },
  { path: '/:pathMatch(.*)*', redirect: '/tasks' },
] })
router.beforeEach(async to => {
  if (to.path === '/login') return
  const session = useSession()
  try { await session.refresh() }
  catch (error) {
    session.username = null
    if (error instanceof ApiError && error.status === 401) return '/login'
    return '/login'
  }
})
