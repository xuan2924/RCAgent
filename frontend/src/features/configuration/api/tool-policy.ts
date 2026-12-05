import { api, json } from '../../../shared/api/client'
import type { components } from '../../../shared/api/generated/schema'

export type ToolPolicy = components['schemas']['ToolPolicy']

export const toolPolicy = {
  get: (signal?: AbortSignal) => api<ToolPolicy>('/configuration/tool-policy', { signal }),
  update: (policy: ToolPolicy) => api<ToolPolicy>('/configuration/tool-policy', { ...json(policy), method: 'PUT' }),
}
