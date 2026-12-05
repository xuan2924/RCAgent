import { defineStore } from 'pinia'
import { ref } from 'vue'
import { api } from '../../shared/api/client'
export const useSession = defineStore('session', () => {
  const username = ref<string | null>(null)
  const roles = ref<string[]>([])
  async function refresh() {
    const result = await api<{ username: string; roles?: string[] }>('/session')
    username.value = result.username
    roles.value = result.roles ?? []
  }
  async function login(name: string, password: string) {
    await api('/session/login', { method: 'POST', body: new URLSearchParams({ username: name, password }) })
    await refresh()
  }
  async function logout() { await api('/session/logout', { method: 'POST' }); username.value = null; roles.value = [] }
  return { username, roles, refresh, login, logout }
})

/** The server enforces the hierarchy; this only decides which controls the current console shows. */
export function hasRole(roles: string[], role: 'VIEWER' | 'OPERATOR' | 'APPROVER' | 'ADMIN') {
  const order = ['VIEWER', 'OPERATOR', 'APPROVER', 'ADMIN']
  const own = Math.max(...roles.map(r => order.indexOf(r)))
  return own >= order.indexOf(role)
}
