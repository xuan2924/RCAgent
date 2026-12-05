import { api } from '../../../../shared/api/client'
import type { components } from '../../../../shared/api/generated/schema'

export type TaskAttachment = components['schemas']['AttachmentView']

export const MAX_ATTACHMENT_BYTES = 1048576

export const attachments = {
  list: (task: string, signal?: AbortSignal) => api<TaskAttachment[]>(`/tasks/${encodeURIComponent(task)}/attachments`, { signal }),
  upload: (task: string, file: File) => {
    const body = new FormData()
    body.append('file', file)
    return api<void>(`/tasks/${encodeURIComponent(task)}/attachments`, { method: 'POST', body })
  },
}
