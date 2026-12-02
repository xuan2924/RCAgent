import { api, json } from './client'

export interface ToolPolicy { tools: Record<string, 'AUTO' | 'DENY'> }

export const toolPolicy = {
  get: () => api<ToolPolicy>('/configuration/tool-policy'),
  update: (policy: ToolPolicy) => api<ToolPolicy>('/configuration/tool-policy', { ...json(policy), method: 'PUT' }),
}
