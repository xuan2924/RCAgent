import { api, json } from '../../../shared/api/client'
import type { components } from '../../../shared/api/generated/schema'
export type AgentLimits = components['schemas']['AgentLimits']
export type AgentSettings = components['schemas']['AgentSettings']
export type AgentSettingsView = components['schemas']['AgentSettingsView']
export const agent = {
  configuration: (signal?: AbortSignal) => api<AgentSettingsView>('/configuration/agent', { signal }),
  configure: (settings: AgentSettings) => api<AgentSettingsView>('/configuration/agent', { ...json(settings), method: 'PUT' }),
}
