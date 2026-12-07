<script setup lang="ts">
import { ref } from 'vue'
import { useMutation, useQuery, useQueryClient } from '@tanstack/vue-query'
import { aliases, domains } from './api'
import { errorText } from '../../shared/api/client'
import Button from '../../shared/ui/button/Button.vue'
import PendingButton from '../../shared/ui/PendingButton.vue'
import { noticeBox, fieldInput, fieldLabel, sectionHeader, sectionTitle } from '../../shared/ui/recipes'

const client = useQueryClient()
const error = ref('')
const domainList = useQuery({ queryKey: ['domains'], queryFn: ({ signal }) => domains.list(signal) })
const aliasList = useQuery({ queryKey: ['service-aliases'], queryFn: ({ signal }) => aliases.list(undefined, signal) })

const alias = ref(''), sourceSystem = ref(''), canonicalService = ref(''), domainId = ref('')
const domainKey = ref(''), domainName = ref('')

function refresh() { return Promise.all([client.invalidateQueries({ queryKey: ['domains'] }), client.invalidateQueries({ queryKey: ['service-aliases'] })]) }
function fail(e: unknown) { const message = errorText(e); if (message) error.value = message }

const addAlias = useMutation({
  mutationFn: () => aliases.create({ alias: alias.value.trim(), sourceSystem: sourceSystem.value.trim(), canonicalService: canonicalService.value.trim(), domainId: domainId.value }),
  onSuccess: async () => { alias.value = ''; sourceSystem.value = ''; canonicalService.value = ''; await refresh() },
  onError: fail,
})
const removeAlias = useMutation({ mutationFn: (row: { alias: string; sourceSystem: string; domainId: string }) => aliases.remove(row), onSuccess: refresh, onError: fail })
const addDomain = useMutation({
  mutationFn: () => domains.create({ id: domainKey.value.trim(), name: domainName.value.trim() }),
  onSuccess: async () => { domainKey.value = ''; domainName.value = ''; await refresh() },
  onError: fail,
})
const removeDomain = useMutation({ mutationFn: (id: string) => domains.remove(id), onSuccess: refresh, onError: fail })

function submitAlias() { error.value = ''; addAlias.mutate() }
function submitDomain() { error.value = ''; addDomain.mutate() }
function domainLabel(id: string) { return domainList.data.value?.find(d => d.id === id)?.name ?? id }
</script>
<template>
  <div class="flex-1 min-w-0 p-4 flex flex-col gap-4 bg-muted">
    <h1 class="m-0 text-base font-semibold">别名与业务域</h1>
    <p v-if="error" role="alert" :class="noticeBox({ tone: 'danger' })">{{ error }}</p>

    <section class="bg-surface border border-border rounded-lg p-4 flex flex-col gap-3" aria-label="业务域">
      <div :class="sectionHeader" class="mb-0"><h2 :class="sectionTitle">业务域</h2></div>
      <p v-if="errorText(domainList.error.value)" role="alert" :class="noticeBox({ tone: 'danger' })">{{ errorText(domainList.error.value) }}</p>
      <p v-else-if="domainList.isPending.value" class="m-0 text-xs text-secondary" role="status">正在读取业务域…</p>
      <p v-else-if="!domainList.data.value?.length" class="m-0 text-xs text-tertiary">暂无业务域</p>
      <ul v-else class="list-none p-0 m-0 flex flex-col gap-1.5">
        <li v-for="d in domainList.data.value" :key="d.id" class="px-3 py-1.5 bg-muted border border-border-subtle rounded text-xs flex items-center justify-between gap-2">
          <span><span class="font-mono">{{ d.id }}</span> · {{ d.name }}</span>
          <Button variant="outline" type="button" :aria-label="`删除业务域 ${d.id}`" @click="error = ''; removeDomain.mutate(d.id)">删除</Button>
        </li>
      </ul>
      <form class="flex flex-wrap items-end gap-2" aria-label="添加业务域" @submit.prevent="submitDomain">
        <label :class="fieldLabel">域标识<input v-model="domainKey" required maxlength="64" pattern="[a-z0-9][a-z0-9._\-]{0,63}" aria-label="域标识" placeholder="例如 shop" :class="fieldInput" /></label>
        <label :class="fieldLabel">域名称<input v-model="domainName" required maxlength="200" aria-label="域名称" :class="fieldInput" /></label>
        <PendingButton :pending="addDomain.isPending.value" reason="正在添加业务域" type="submit">添加业务域</PendingButton>
      </form>
    </section>

    <section class="bg-surface border border-border rounded-lg p-4 flex flex-col gap-3" aria-label="服务别名">
      <div :class="sectionHeader" class="mb-0"><h2 :class="sectionTitle">服务别名</h2></div>
      <p v-if="errorText(aliasList.error.value)" role="alert" :class="noticeBox({ tone: 'danger' })">{{ errorText(aliasList.error.value) }}</p>
      <p v-else-if="aliasList.isPending.value" class="m-0 text-xs text-secondary" role="status">正在读取服务别名…</p>
      <p v-else-if="!aliasList.data.value?.length" class="m-0 text-xs text-tertiary">暂无服务别名</p>
      <ul v-else class="list-none p-0 m-0 flex flex-col gap-1.5">
        <li v-for="a in aliasList.data.value" :key="`${a.sourceSystem}:${a.domainId}:${a.alias}`" class="px-3 py-1.5 bg-muted border border-border-subtle rounded text-xs flex items-center justify-between gap-2">
          <span class="min-w-0 truncate" :title="`${a.alias} → ${a.canonicalService}`">
            <span class="font-mono">{{ a.alias }}</span> → <span class="font-mono font-medium">{{ a.canonicalService }}</span>
            <span class="text-tertiary"> · {{ a.sourceSystem }} · {{ domainLabel(a.domainId) }}</span>
          </span>
          <Button variant="outline" type="button" :aria-label="`删除别名 ${a.alias}（${a.sourceSystem} / ${a.domainId}）`" @click="error = ''; removeAlias.mutate(a)">删除</Button>
        </li>
      </ul>
      <form class="flex flex-wrap items-end gap-2" aria-label="添加别名" @submit.prevent="submitAlias">
        <label :class="fieldLabel">别名<input v-model="alias" required maxlength="128" aria-label="别名" :class="fieldInput" /></label>
        <label :class="fieldLabel">来源系统<input v-model="sourceSystem" required maxlength="64" aria-label="来源系统" placeholder="prometheus / zabbix / itsm" :class="fieldInput" /></label>
        <label :class="fieldLabel">规范服务<input v-model="canonicalService" required maxlength="128" aria-label="规范服务" :class="fieldInput" /></label>
        <label :class="fieldLabel">业务域
          <select v-model="domainId" required aria-label="业务域" :class="fieldInput">
            <option value="" disabled>选择业务域</option>
            <option v-for="d in domainList.data.value ?? []" :key="d.id" :value="d.id">{{ d.name }}</option>
          </select>
        </label>
        <PendingButton :pending="addAlias.isPending.value" reason="正在添加别名" type="submit">添加别名</PendingButton>
      </form>
    </section>
  </div>
</template>
