<script setup lang="ts">
import { ref, watch, toRaw } from 'vue'
import { useMutation, useQuery, useQueryClient } from '@tanstack/vue-query'
import { TabsRoot, TabsList, TabsTrigger, TabsContent, DialogRoot, DialogOverlay, DialogContent, DialogTitle, DialogDescription, DialogClose } from 'reka-ui'
import { Bot, ShieldCheck, Cpu, SlidersHorizontal, X } from 'lucide-vue-next'
import { agent, type AgentSettings, type DiagnosticRole } from '../api/agent'
import Button from '../components/ui/button/Button.vue'
import PendingButton from '../components/PendingButton.vue'
import ToolPolicyForm from '../components/ToolPolicyForm.vue'
import EmbeddingPanel from '../components/EmbeddingPanel.vue'
import HelpTip from '../components/HelpTip.vue'
import StatusBadge from '../components/StatusBadge.vue'

const client = useQueryClient(), form = ref<AgentSettings>(), saved = ref(false)
const activeTab = ref('orchestration')
const editingRole = ref<DiagnosticRole | null>(null)
const drawerOpen = ref(false)

const roleLabels: Record<DiagnosticRole, string> = { LOGS: '日志角色', METRICS: '指标角色', TRACES: '链路角色' }
const queryTools = ['query_logs', 'query_metrics', 'search_traces', 'get_trace', 'query_topology', 'search_knowledge', 'workspace']
const toolIcons: Record<string, string> = {
  query_logs: '🔍',
  query_metrics: '📊',
  search_traces: '🔎',
  get_trace: '🔗',
  query_topology: '🕸️',
  search_knowledge: '📚',
  workspace: '💻',
}

const query = useQuery({ queryKey: ['agent-configuration'], queryFn: agent.configuration })
watch(query.data, value => { if (value && !form.value) form.value = structuredClone(toRaw(value.settings)) }, { immediate: true })
const save = useMutation({
  mutationFn: () => agent.configure(form.value!),
  onMutate: () => { saved.value = false },
  onSuccess: result => { client.setQueryData(['agent-configuration'], result); saved.value = true },
})

function openRoleEditor(name: DiagnosticRole) {
  editingRole.value = name
  drawerOpen.value = true
}

function closeRoleEditor() {
  drawerOpen.value = false
  editingRole.value = null
}

function formatK(chars: number): string {
  return chars >= 1000 ? `${Math.round((chars / 1000) * 10) / 10}k` : String(chars)
}
</script>
<template>
  <header>
    <div>
      <h1>诊断配置</h1>
      <p class="help">管理系统级模型参数、Agent 子角色编排、工具安全审批与语义检索引擎。修改仅影响下一次运行。</p>
    </div>
  </header>

  <TabsRoot v-model="activeTab">
    <TabsList class="config-tabs-list" aria-label="诊断配置分类">
      <TabsTrigger value="orchestration" class="config-tab-trigger">
        <Bot :size="15" aria-hidden="true" />模型与 Agent 编排
      </TabsTrigger>
      <TabsTrigger value="security" class="config-tab-trigger">
        <ShieldCheck :size="15" aria-hidden="true" />安全与工具审批
      </TabsTrigger>
      <TabsTrigger value="embedding" class="config-tab-trigger">
        <Cpu :size="15" aria-hidden="true" />语义检索引擎
      </TabsTrigger>
    </TabsList>

    <TabsContent value="orchestration">
      <p v-if="query.isPending.value" role="status">正在读取配置…</p>
      <p v-else-if="query.error.value" role="alert" class="error">
        {{ query.error.value.message }}
        <Button variant="outline" @click="query.refetch()">重试</Button>
      </p>
      <form v-else-if="form" class="panel detail" @submit.prevent="save.mutate()">
        <div class="section-heading">
          <div class="flex items-center gap-2">
            <h2>模型与提示词</h2>
            <HelpTip text="默认 deepseek-chat；模型地址由部署环境管理。追加诊断风格与检查建议，不能改变服务器权限、证据引用或报告格式规则。" />
          </div>
          <StatusBadge :status="query.data.value?.keyConfigured ? 'READY' : 'WARN'">
            模型密钥：{{ query.data.value?.keyConfigured ? '已配置' : '未配置' }}
          </StatusBadge>
        </div>
        <p class="notice">模型密钥：{{ query.data.value?.keyConfigured ? '已配置' : '未配置' }}。请在服务环境设置 RCAGENT_MODEL_API_KEY；页面不保存或回显密钥。对话模型不代表已具备 Embedding 能力。</p>

        <div class="time-range">
          <label>
            模型名称
            <input v-model="form.model" required maxlength="128" pattern="[a-zA-Z0-9._:-]+" />
          </label>
        </div>
        <label>
          诊断提示词
          <textarea v-model="form.prompt" required maxlength="8000" rows="3" />
        </label>

        <div class="mt-2 pt-3 border-t border-border-subtle">
          <div class="flex items-center gap-2 mb-2">
            <h2>运行预算</h2>
            <HelpTip text="达到预算会明确失败，不会静默丢弃证据。字符预算不是精确 token 或费用上限。模型单次请求最多 30 秒、4096 输出 token。" />
          </div>
          <div class="time-range">
            <label>最多模型轮次<input v-model.number="form.limits.rounds" type="number" min="1" max="32" required /></label>
            <label>最多工具调用<input v-model.number="form.limits.toolCalls" type="number" min="1" max="64" required /></label>
            <label>上下文字符上限<input v-model.number="form.limits.contextCharacters" type="number" min="1000" max="200000" required /></label>
            <label>单轮响应字符上限<input v-model.number="form.limits.responseCharacters" type="number" min="1000" max="32000" required /></label>
          </div>
        </div>

        <div class="mt-2 pt-3 border-t border-border-subtle">
          <div class="flex items-center gap-2 mb-1">
            <h2>预定义子角色</h2>
            <HelpTip text="主 Agent 按需委派，不保证每次启用所有角色。委派深度 1、全局并发 2；同一运行每角色最多一次。子角色共享总预算，并为主 Agent 汇总保留一轮模型调用。" />
          </div>
          <p class="help">点击角色卡片右上角「编辑」抽屉调整提示词、工具权限与执行限制。</p>

          <div class="role-bento-grid">
            <article v-for="(role, name) in form.roles" :key="name" class="role-card" :aria-label="roleLabels[name]">
              <div class="role-card-header">
                <div class="flex items-center gap-2">
                  <strong>{{ roleLabels[name] }}</strong>
                  <StatusBadge :status="role.tools.length ? 'READY' : 'QUEUED'">
                    {{ role.tools.length ? '已启用' : '已停用' }}
                  </StatusBadge>
                </div>
                <Button variant="outline" type="button" @click="openRoleEditor(name)">
                  <SlidersHorizontal :size="13" aria-hidden="true" />编辑
                </Button>
              </div>
              <p class="role-prompt-preview" :title="role.prompt">{{ role.prompt }}</p>
              <div class="tool-tag-list">
                <template v-if="role.tools.length">
                  <span v-for="tool in role.tools" :key="tool" class="tool-tag">
                    <span aria-hidden="true">{{ toolIcons[tool] ?? '🔧' }}</span>{{ tool }}
                  </span>
                </template>
                <span v-else class="badge badge-neutral">无查询工具（角色停用）</span>
              </div>
              <div class="role-limits-summary">
                最大 {{ role.limits.rounds }} 轮 · {{ role.limits.toolCalls }} 次调用 · {{ formatK(role.limits.contextCharacters) }} 字符上下文 · {{ formatK(role.limits.responseCharacters) }} 响应
              </div>
            </article>
          </div>
        </div>

        <DialogRoot v-model:open="drawerOpen">
          <DialogOverlay class="dialog-backdrop" />
          <DialogContent v-if="editingRole && form.roles[editingRole]" class="drawer-panel">
            <div class="section-heading">
              <DialogTitle as="h3" class="m-0 text-base font-semibold">
                编辑{{ roleLabels[editingRole] }}
              </DialogTitle>
              <DialogClose as-child>
                <Button variant="outline" type="button" aria-label="关闭角色编辑" @click="closeRoleEditor">
                  <X :size="14" aria-hidden="true" />完成
                </Button>
              </DialogClose>
            </div>
            <DialogDescription class="help m-0">
              权限只能在父任务允许范围内缩小；不允许递归委派。取消全部查询工具可停用此角色。实际限制取角色与父限制的较小值。
            </DialogDescription>
            <fieldset class="detail">
              <legend>{{ roleLabels[editingRole] }}</legend>
              <label>
                角色提示词
                <textarea v-model="form.roles[editingRole].prompt" required maxlength="4000" rows="4" />
              </label>
              <div>
                <span class="text-xs font-semibold text-secondary block mb-1.5">授权查询工具</span>
                <div class="flex flex-wrap gap-2">
                  <label v-for="tool in queryTools" :key="tool">
                    <input v-model="form.roles[editingRole].tools" type="checkbox" :value="tool" />
                    {{ toolIcons[tool] ?? '🔧' }} {{ tool }}
                  </label>
                </div>
              </div>
              <div class="time-range">
                <label>角色最多轮次<input v-model.number="form.roles[editingRole].limits.rounds" type="number" min="1" max="32" required /></label>
                <label>角色最多工具调用<input v-model.number="form.roles[editingRole].limits.toolCalls" type="number" min="1" max="64" required /></label>
                <label>角色上下文字符<input v-model.number="form.roles[editingRole].limits.contextCharacters" type="number" min="1000" max="200000" required /></label>
                <label>角色响应字符<input v-model.number="form.roles[editingRole].limits.responseCharacters" type="number" min="1000" max="32000" required /></label>
              </div>
            </fieldset>
          </DialogContent>
        </DialogRoot>

        <p v-if="save.error.value" class="error" role="alert">{{ save.error.value.message }}</p>
        <p v-if="saved" role="status" class="notice">配置已保存，下次运行生效。</p>
        <PendingButton :pending="save.isPending.value" reason="正在保存配置" type="submit">保存配置</PendingButton>
      </form>
    </TabsContent>

    <TabsContent value="security">
      <ToolPolicyForm />
    </TabsContent>

    <TabsContent value="embedding">
      <EmbeddingPanel />
    </TabsContent>
  </TabsRoot>
</template>
