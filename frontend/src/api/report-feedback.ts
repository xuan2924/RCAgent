import { api, json } from './client'
import type { components } from './generated/schema'

export type ReportFeedback = components['schemas']['ReportFeedbackView']
export type ReportFeedbackInput = components['schemas']['ReportFeedbackRequest']

export const reportFeedback = {
  list: (task: string) => api<ReportFeedback[]>(`/tasks/${encodeURIComponent(task)}/report/feedback`),
  submit: (task: string, input: ReportFeedbackInput) => api<ReportFeedback>(`/tasks/${encodeURIComponent(task)}/report/feedback`, json(input)),
}
