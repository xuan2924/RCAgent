import { computed, ref, type Ref } from 'vue'
import { useQuery } from '@tanstack/vue-query'
import {
  createDefaultDiscoveryWindow,
  discoverMetrics,
  discoverServices,
  isValidServiceName,
  normalizeDiscoveryWindow,
  type DiscoveryWindow,
} from '../api/discovery'

export function useServiceDiscovery(start?: Ref<string>, end?: Ref<string>, extraEnabled?: Ref<boolean>) {
  const defaultWindow = ref<DiscoveryWindow>(createDefaultDiscoveryWindow())

  const window = computed<DiscoveryWindow | null>(() => {
    if (!start || !end) return defaultWindow.value
    if (!start.value && !end.value) return defaultWindow.value
    return normalizeDiscoveryWindow(start.value, end.value)
  })

  const query = useQuery({
    queryKey: computed(() => ['telemetry-services', window.value] as const),
    queryFn: ({ queryKey, signal }) => discoverServices(queryKey[1]!, signal),
    enabled: computed(() => window.value !== null && (extraEnabled ? extraEnabled.value : true)),
  })

  function refresh() {
    if (!start?.value && !end?.value) {
      const next = createDefaultDiscoveryWindow()
      const same = next.start === defaultWindow.value.start && next.end === defaultWindow.value.end
      defaultWindow.value = next
      if (same) return query.refetch()
      return Promise.resolve()
    }
    return query.refetch()
  }

  return {
    window,
    usingDefaultWindow: computed(() => !start?.value && !end?.value),
    services: computed(() => (Array.isArray(query.data.value?.services) ? query.data.value.services : [])),
    truncated: computed(() => query.data.value?.truncated ?? false),
    isPending: query.isPending,
    isFetching: query.isFetching,
    error: query.error,
    refresh,
  }
}

export function useMetricDiscovery(
  service: Ref<string>,
  start?: Ref<string>,
  end?: Ref<string>,
  sharedWindow?: Ref<DiscoveryWindow | null>,
  extraEnabled?: Ref<boolean>,
) {
  const defaultWindow = ref<DiscoveryWindow>(createDefaultDiscoveryWindow())

  const window = computed<DiscoveryWindow | null>(() => {
    if (sharedWindow) return sharedWindow.value
    if (!start || !end) return defaultWindow.value
    if (!start.value && !end.value) return defaultWindow.value
    return normalizeDiscoveryWindow(start.value, end.value)
  })

  const validService = computed(() => {
    const trimmed = service.value.trim()
    return isValidServiceName(trimmed) ? trimmed : ''
  })

  const query = useQuery({
    queryKey: computed(() => ['telemetry-metrics', validService.value, window.value] as const),
    queryFn: ({ queryKey, signal }) => discoverMetrics(queryKey[1], queryKey[2]!, signal),
    enabled: computed(() => validService.value !== '' && window.value !== null && (extraEnabled ? extraEnabled.value : true)),
  })

  function refresh() {
    if (!sharedWindow && !start?.value && !end?.value) {
      const next = createDefaultDiscoveryWindow()
      const same = next.start === defaultWindow.value.start && next.end === defaultWindow.value.end
      defaultWindow.value = next
      if (same) return query.refetch()
      return Promise.resolve()
    }
    return query.refetch()
  }

  return {
    window,
    validService,
    metrics: computed(() => (Array.isArray(query.data.value?.metrics) ? query.data.value.metrics : [])),
    truncated: computed(() => query.data.value?.truncated ?? false),
    isPending: query.isPending,
    isFetching: query.isFetching,
    error: query.error,
    refresh,
  }
}
