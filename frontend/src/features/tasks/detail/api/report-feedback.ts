import { api, json } from '../../../../shared/api/client'
import type { components } from '../../../../shared/api/generated/schema'

export type ReportFeedback = components['schemas']['ReportFeedbackView']
export type ReportFeedbackInput = components['schemas']['ReportFeedbackRequest']

export const reportFeedback = {
  list: (task: string, signal?: AbortSignal) => api<ReportFeedback[]>(`/tasks/${encodeURIComponent(task)}/report/feedback`, { signal }),
  submit: (task: string, input: ReportFeedbackInput) => api<ReportFeedback>(`/tasks/${encodeURIComponent(task)}/report/feedback`, json(input)),
}
