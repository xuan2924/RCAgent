import { defineStore } from 'pinia'
import { ref } from 'vue'
import type { EmbeddingIndexRequest } from '../api/embedding'

/** Non-secret client intent survives login-route changes; server state stays in Vue Query. */
export const useEmbeddingIntent = defineStore('embedding-intent', () => {
  const pendingRequest = ref<Pick<EmbeddingIndexRequest, 'requestId' | 'version'>>()
  function clear(requestId: string | undefined) {
    // A late response from an unmounted panel must not discard a newer intent.
    if (pendingRequest.value?.requestId === requestId) pendingRequest.value = undefined
  }
  return { pendingRequest, clear }
})
