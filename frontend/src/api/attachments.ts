import { api } from './client'

export interface TaskAttachment {
  id: string
  filename: string
  mediaType: string
  byteLength: number
  uploadedBy: string
  uploadedAt: string
}

export const MAX_ATTACHMENT_BYTES = 1048576

export const attachments = {
  list: (task: string) => api<TaskAttachment[]>(`/tasks/${encodeURIComponent(task)}/attachments`),
  upload: (task: string, file: File) => {
    const body = new FormData()
    body.append('file', file)
    return api<void>(`/tasks/${encodeURIComponent(task)}/attachments`, { method: 'POST', body })
  },
}
