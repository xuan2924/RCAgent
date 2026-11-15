import { defineStore } from 'pinia'
import { ref } from 'vue'
import { api } from '../api/client'
export const useSession = defineStore('session', () => {
  const username = ref<string | null>(null)
  async function refresh() {
    const result = await api<{ username: string }>('/session')
    username.value = result.username
  }
  async function login(name: string, password: string) {
    await api('/session/login', { method: 'POST', body: new URLSearchParams({ username: name, password }) })
    await refresh()
  }
  async function logout() { await api('/session/logout', { method: 'POST' }); username.value = null }
  return { username, refresh, login, logout }
})
