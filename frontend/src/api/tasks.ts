import { api, json } from './client'
export interface Task {
  id: string; symptom: string; service: string; start: string; end: string;
  status: string; createdBy: string; createdAt: string; failure: string | null
}
export interface TaskInput { symptom: string; service: string; start: string; end: string }
export const tasks = {
  list: (before?: string) => api<Task[]>(`/tasks${before ? `?before=${encodeURIComponent(before)}` : ''}`),
  get: (id: string) => api<Task>(`/tasks/${encodeURIComponent(id)}`),
  create: (input: TaskInput) => api<Task>('/tasks', json(input)),
  cancel: (id: string) => api<void>(`/tasks/${encodeURIComponent(id)}/cancel`, { method: 'POST' }),
}
export function statusLabel(status: string): string {
  return ({ QUEUED: '待执行', RUNNING: '运行中', CANCELLED: '已取消', FAILED: '失败', COMPLETED: '已完成', WAITING_APPROVAL: '待审批', NEEDS_ATTENTION: '需人工处理' } as Record<string, string>)[status] ?? status
}
