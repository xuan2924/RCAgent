<script setup lang="ts">
import { ref, watch } from 'vue'
import { useQuery, useMutation, useQueryClient } from '@tanstack/vue-query'
import { BookOpen } from 'lucide-vue-next'
import { knowledge, type KnowledgeEntry, type KnowledgeWrite } from '../api/knowledge'
import Button from './ui/button/Button.vue'
import PendingButton from './PendingButton.vue'
const client = useQueryClient(), keyword = ref(''), submitted = ref(''), offset = ref(0), editing = ref('')
const blank = (): KnowledgeWrite => ({ title: '', content: '', source: '', version: null, confirmed: false })
const form = ref(blank()), consent = ref<Record<string, boolean>>({})
watch(() => [editing.value, form.value.title, form.value.content, form.value.source, form.value.version],
  () => { form.value.confirmed = false }, { flush: 'sync' })
const query = useQuery({ queryKey: ['knowledge', submitted, offset], queryFn: () => knowledge.list(submitted.value, offset.value) })
const save = useMutation({ mutationFn: () => {
  const input = { ...form.value }
  return editing.value ? knowledge.update(editing.value, input) : knowledge.create(input)
},
  onSuccess: () => { reset(); void client.invalidateQueries({ queryKey: ['knowledge'] }); void client.invalidateQueries({ queryKey: ['embedding'] }) } })
const remove = useMutation({ mutationFn: (entry: KnowledgeEntry) => knowledge.remove(entry.id, entry.version, consent.value[`${entry.id}:${entry.version}`] === true),
  onSuccess: () => { consent.value = {}; void client.invalidateQueries({ queryKey: ['knowledge'] }); void client.invalidateQueries({ queryKey: ['embedding'] }) } })
function reset() { editing.value = ''; form.value = blank() }
function edit(entry: KnowledgeEntry) { editing.value = entry.id; form.value = { title: entry.title, content: entry.content, source: entry.source, version: entry.version, confirmed: false } }
function search() {
  const next = keyword.value.trim()
  if (submitted.value === next && offset.value === 0) void query.refetch()
  else { submitted.value = next; offset.value = 0 }
}
</script>
<template>
  <section class="panel detail" aria-label="知识管理">
    <h2>知识管理</h2><p class="help">导入运维手册和历史案例。内容是辅助参考，不是当前故障观测；不预置案例，诊断报告也不会自动入库。</p>
    <form class="detail" @submit.prevent="save.mutate()">
      <h3>{{ editing ? '更新条目' : '导入条目' }}</h3>
      <label>标题<input v-model="form.title" required maxlength="200" /></label>
      <label>来源<input v-model="form.source" required maxlength="1000" placeholder="手册名称、版本或案例出处（仅文本）" /></label>
      <label>内容<textarea v-model="form.content" required maxlength="20000" rows="6" /></label>
      <p class="help">最多 20000 字符；请先移除凭证与敏感数据。服务端另作可识别凭证的尽力脱敏，不是任意秘密分类器。</p>
      <label><input v-model="form.confirmed" type="checkbox" />我已核对来源和内容，确认此知识变更</label>
      <p v-if="save.error.value" role="alert" class="error">{{ save.error.value.message }}</p>
      <div class="pagination"><PendingButton :pending="save.isPending.value || !form.confirmed" :reason="!form.confirmed ? '请先勾选确认知识变更' : '正在保存知识'" type="submit">{{ editing ? '保存知识更新' : '导入知识' }}</PendingButton>
        <Button v-if="editing && !save.isPending.value" variant="outline" type="button" @click="reset">取消编辑</Button></div>
    </form>
    <form class="detail" @submit.prevent="search"><label>关键词<input v-model="keyword" maxlength="200" placeholder="不区分大小写的字面子串；留空列出条目" /></label><Button variant="outline" type="submit">检索知识</Button></form>
    <p v-if="query.isPending.value" role="status">正在读取知识…</p>
    <p v-else-if="query.error.value" role="alert" class="error">{{ query.error.value.message }} <Button variant="outline" @click="query.refetch()">重试</Button></p>
    <div v-else-if="!query.data.value?.entries.length" class="empty"><BookOpen aria-hidden="true" /><p>暂无匹配知识。空库是正常状态，可在上方显式导入。</p></div>
    <p v-if="remove.error.value" role="alert" class="error">{{ remove.error.value.message }}</p>
    <article v-for="entry in query.data.value?.entries ?? []" :key="entry.id" class="log-record">
      <h3 class="evidence-message">{{ entry.title }}</h3><p class="help evidence-message">来源：{{ entry.source }}</p>
      <p class="help">版本 {{ entry.version }} · 创建人 {{ entry.createdBy }} · 最近更新 {{ entry.updatedBy }} / {{ entry.updatedAt }}</p>
      <p v-if="entry.reportRun" class="help">原始报告：{{ entry.reportTask }} / {{ entry.reportRun }}（更新不改变此来源身份）</p>
      <details><summary>查看内容与标识</summary><p>{{ entry.id }}</p><pre class="evidence-message">{{ entry.content }}</pre></details>
      <Button v-if="!save.isPending.value" variant="outline" @click="edit(entry)">编辑此条</Button>
      <label><input v-model="consent[`${entry.id}:${entry.version}`]" type="checkbox" />确认删除此版本（不可撤销）</label>
      <PendingButton :pending="remove.isPending.value || !consent[`${entry.id}:${entry.version}`]" :reason="!consent[`${entry.id}:${entry.version}`] ? '请先勾选确认删除此版本' : '正在删除知识'" @click="remove.mutate(entry)">删除此条</PendingButton>
    </article>
    <div class="pagination"><Button v-if="offset > 0" variant="outline" @click="offset = Math.max(0, offset - 20)">上一页</Button>
      <Button v-if="query.data.value?.nextOffset != null" variant="outline" @click="offset = query.data.value.nextOffset">下一页</Button>
      <p v-else-if="query.data.value?.hasMore" class="help">达到分页上限，请缩小关键词范围。</p></div>
  </section>
</template>
