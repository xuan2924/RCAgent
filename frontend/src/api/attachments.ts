import { api } from './client'
import type { components } from './generated/schema'

export type TaskAttachment = components['schemas']['AttachmentView']

export const MAX_ATTACHMENT_BYTES = 1048576

export const attachments = {
  list: (task: string) => api<TaskAttachment[]>(`/tasks/${encodeURIComponent(task)}/attachments`),
  upload: (task: string, file: File) => {
    const body = new FormData()
    body.append('file', file)
    return api<void>(`/tasks/${encodeURIComponent(task)}/attachments`, { method: 'POST', body })
  },
}
