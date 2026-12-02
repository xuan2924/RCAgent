import { api, json } from './client'
import type { components } from './generated/schema'

export type ToolPolicy = components['schemas']['ToolPolicy']

export const toolPolicy = {
  get: (signal?: AbortSignal) => api<ToolPolicy>('/configuration/tool-policy', { signal }),
  update: (policy: ToolPolicy) => api<ToolPolicy>('/configuration/tool-policy', { ...json(policy), method: 'PUT' }),
}
