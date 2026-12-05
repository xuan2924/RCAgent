import { api } from '../../shared/api/client'
import type { components } from '../../shared/api/generated/schema'

/** Generated from the backend OpenAPI contract; do not hand-maintain DTO shapes. */
export type OutboundEvent = components['schemas']['OutboundEventView']

export const outboundEvents = {
  dead: (signal?: AbortSignal) => api<OutboundEvent[]>('/outbound-events/dead', { signal }),
  retry: (eventId: string) =>
    api<OutboundEvent>(`/outbound-events/${encodeURIComponent(eventId)}/retry`, { method: 'POST' }),
}
