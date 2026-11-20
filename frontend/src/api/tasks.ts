import { api, json } from './client'
export interface Task {
  id: string; symptom: string; service: string; start: string; end: string;
  status: string; createdBy: string; createdAt: string; failure: string | null
}
export interface TaskInput { requestId: string; symptom: string; service: string; start: string; end: string }
export const tasks = {
  list: (before?: string, limit = 20) => {
    const params = new URLSearchParams()
    if (before) params.set('before', before)
    if (limit !== 20) params.set('limit', String(limit))
    const query = params.toString()
    return api<Task[]>(`/tasks${query ? `?${query}` : ''}`)
  },
  get: (id: string) => api<Task>(`/tasks/${encodeURIComponent(id)}`),
  create: (input: TaskInput) => api<Task>('/tasks', json(input)),
  cancel: (id: string) => api<void>(`/tasks/${encodeURIComponent(id)}/cancel`, { method: 'POST' }),
}
const taskStatusLabels = {
  QUEUED: '待执行', RUNNING: '运行中', CANCELLED: '已取消', FAILED: '失败', COMPLETED: '已完成', WAITING_APPROVAL: '待审批', NEEDS_ATTENTION: '需人工处理',
} as const
export type KnownTaskStatus = keyof typeof taskStatusLabels
export function isKnownTaskStatus(status: string): status is KnownTaskStatus {
  return Object.hasOwn(taskStatusLabels, status)
}
export function statusLabel(status: string): string {
  return isKnownTaskStatus(status) ? taskStatusLabels[status] : `未知任务状态（${status}）`
}
export function isTaskActive(status: string): boolean {
  return status === 'QUEUED' || status === 'RUNNING' || status === 'WAITING_APPROVAL'
}
export function canCancelTask(status: string): boolean { return isTaskActive(status) }
export function canDecideTaskApproval(status: string): boolean {
  return status === 'RUNNING' || status === 'WAITING_APPROVAL'
}
export function canCleanTaskWorkspace(status: string): boolean {
  return status === 'COMPLETED' || status === 'FAILED' || status === 'CANCELLED' || status === 'NEEDS_ATTENTION'
}
