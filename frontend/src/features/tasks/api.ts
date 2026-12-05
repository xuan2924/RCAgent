import { api, json } from '../../shared/api/client'
import type { components } from '../../shared/api/generated/schema'
export type Task = components['schemas']['TaskView']
export type TaskInput = components['schemas']['TaskRequest']
export type TaskCreated = components['schemas']['TaskCreatedView']
export const tasks = {
  list: (before?: string, limit = 20, signal?: AbortSignal) => {
    const params = new URLSearchParams()
    if (before) params.set('before', before)
    if (limit !== 20) params.set('limit', String(limit))
    const query = params.toString()
    return api<Task[]>(`/tasks${query ? `?${query}` : ''}`, { signal })
  },
  get: (id: string, signal?: AbortSignal) => api<Task>(`/tasks/${encodeURIComponent(id)}`, { signal }),
  create: (input: TaskInput) => api<TaskCreated>('/tasks', json(input)),
  cancel: (id: string) => api<void>(`/tasks/${encodeURIComponent(id)}/cancel`, { method: 'POST' }),
}
const taskStatusLabels = {
  QUEUED: '待执行', RUNNING: '运行中', CANCELLED: '已取消', FAILED: '失败', COMPLETED: '已完成', NEEDS_ATTENTION: '需人工处理',
} as const
export type KnownTaskStatus = keyof typeof taskStatusLabels
export function isKnownTaskStatus(status: string): status is KnownTaskStatus {
  return Object.hasOwn(taskStatusLabels, status)
}
export function statusLabel(status: string): string {
  return isKnownTaskStatus(status) ? taskStatusLabels[status] : `未知任务状态（${status}）`
}
export function isTaskActive(status: string): boolean {
  return status === 'QUEUED' || status === 'RUNNING'
}
export function canCancelTask(status: string): boolean { return isTaskActive(status) }
