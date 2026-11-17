<script setup lang="ts">
import { ref, watch, toRaw } from 'vue'
import { useMutation, useQuery, useQueryClient } from '@tanstack/vue-query'
import { TabsRoot, TabsList, TabsTrigger, TabsContent, TooltipProvider, TooltipRoot, TooltipTrigger, TooltipPortal, TooltipContent, TooltipArrow } from 'reka-ui'
import { Bot, ShieldCheck, Cpu, SlidersHorizontal, CheckCircle2, AlertTriangle } from 'lucide-vue-next'
import { agent, type AgentSettings, type DiagnosticRole } from '../api/agent'
import Button from '../components/ui/button/Button.vue'
import PendingButton from '../components/PendingButton.vue'
import ToolPolicyForm from '../components/ToolPolicyForm.vue'
import EmbeddingPanel from '../components/EmbeddingPanel.vue'
import HelpTip from '../components/HelpTip.vue'
import StatusBadge from '../components/StatusBadge.vue'
import SlideDrawer from '../components/SlideDrawer.vue'
import { fieldLabel, fieldInput, fieldTextarea, checkboxLabel, checkboxInput, noticeBox } from '../components/ui/recipes'

const client = useQueryClient(), form = ref<AgentSettings>(), saved = ref(false)
const activeTab = ref('orchestration')
const editingRole = ref<DiagnosticRole | null>(null)
const drawerOpen = ref(false)

const roleLabels: Record<DiagnosticRole, string> = { LOGS: '日志角色', METRICS: '指标角色', TRACES: '链路角色' }
const queryTools = ['query_logs', 'aggregate_log_patterns', 'query_metrics', 'compare_metric_baseline', 'query_histogram_quantiles', 'list_metrics', 'search_traces', 'get_trace', 'query_topology', 'search_knowledge', 'workspace']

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

function onDrawerToggle(open: boolean) {
  drawerOpen.value = open
  if (!open) editingRole.value = null
}

function formatK(chars: number): string {
  return chars >= 1000 ? `${Math.round((chars / 1000) * 10) / 10}k` : String(chars)
}
</script>
<template>
  <div class="flex-1 flex flex-col min-w-0">
    <TabsRoot v-model="activeTab" class="flex-1 flex flex-col min-w-0">
      <header class="sticky top-0 z-30 px-4 h-12 bg-surface/95 backdrop-blur-md border-b border-border shadow-subtle flex items-center justify-between gap-4 shrink-0">
        <div class="flex items-center gap-4 h-full">
          <h1 class="m-0 text-sm font-semibold tracking-tight text-foreground shrink-0">诊断配置</h1>
          <div class="h-4 w-px bg-border" aria-hidden="true" />
          <TabsList class="flex items-center gap-5 h-full" aria-label="诊断配置分类">
            <TabsTrigger
              value="orchestration"
              class="h-full inline-flex items-center gap-1.5 text-xs font-medium border-0 border-b-2 border-transparent bg-transparent text-secondary cursor-pointer transition-colors hover:text-foreground data-[state=active]:border-primary data-[state=active]:text-primary"
            >
              <Bot :size="14" aria-hidden="true" />模型与编排
            </TabsTrigger>
            <TabsTrigger
              value="security"
              class="h-full inline-flex items-center gap-1.5 text-xs font-medium border-0 border-b-2 border-transparent bg-transparent text-secondary cursor-pointer transition-colors hover:text-foreground data-[state=active]:border-primary data-[state=active]:text-primary"
            >
              <ShieldCheck :size="14" aria-hidden="true" />安全与审批
            </TabsTrigger>
            <TabsTrigger
              value="embedding"
              class="h-full inline-flex items-center gap-1.5 text-xs font-medium border-0 border-b-2 border-transparent bg-transparent text-secondary cursor-pointer transition-colors hover:text-foreground data-[state=active]:border-primary data-[state=active]:text-primary"
            >
              <Cpu :size="14" aria-hidden="true" />语义检索
            </TabsTrigger>
          </TabsList>
        </div>
        <span class="hidden sm:inline text-[11px] text-tertiary">修改后下次运行生效</span>
      </header>

      <div class="flex-1 p-4 lg:p-6">
        <div class="max-w-4xl mx-auto">
          <TabsContent value="orchestration">
            <p class="text-xs text-secondary" v-if="query.isPending.value" role="status">正在读取配置…</p>
            <div v-else-if="query.error.value" role="alert" :class="noticeBox({ tone: 'danger' })">
              <span>{{ query.error.value.message }}</span>
              <Button variant="outline" @click="query.refetch()">重试</Button>
            </div>
            <form v-else-if="form" class="bg-surface border border-border rounded-lg divide-y divide-border-subtle" @submit.prevent="save.mutate()">
              <!-- Section 1: Model & Prompt -->
              <div class="p-4 space-y-3">
                <div class="flex items-center justify-between gap-2 flex-wrap">
                  <h2 class="m-0 text-sm font-semibold text-foreground">模型与提示词</h2>
                  <TooltipProvider :delay-duration="120">
                    <TooltipRoot>
                      <TooltipTrigger as-child>
                        <span
                          class="inline-flex items-center gap-1.5 text-[11px] font-medium px-2.5 py-0.5 rounded-full border cursor-help"
                          :class="query.data.value?.keyConfigured
                            ? 'bg-success-subtle text-success border-success-border'
                            : 'bg-warning-subtle text-warning border-warning-border'"
                        >
                          <CheckCircle2 v-if="query.data.value?.keyConfigured" :size="12" aria-hidden="true" />
                          <AlertTriangle v-else :size="12" aria-hidden="true" />
                          {{ query.data.value?.keyConfigured ? 'ENV 密钥已注入' : '未配置 ENV 密钥' }}
                        </span>
                      </TooltipTrigger>
                      <TooltipPortal>
                        <TooltipContent
                          class="z-50 max-w-xs rounded-lg bg-foreground/95 px-3 py-2 text-xs leading-relaxed text-white shadow-lg"
                          :side-offset="6"
                        >
                          模型地址与密钥由服务端环境变量 RCAGENT_MODEL_API_KEY 注入，页面不保存或回显密钥。
                          <TooltipArrow class="fill-foreground/95" />
                        </TooltipContent>
                      </TooltipPortal>
                    </TooltipRoot>
                  </TooltipProvider>
                </div>

                <div class="grid grid-cols-1 sm:grid-cols-[minmax(220px,320px)_1fr] gap-3 items-start">
                  <label :class="fieldLabel">
                    <span>模型名称</span>
                    <input :class="[fieldInput, 'font-mono']" v-model="form.model" required maxlength="128" pattern="[a-zA-Z0-9._:-]+" />
                  </label>
                </div>

                <label :class="fieldLabel">
                  诊断系统提示词
                  <textarea :class="fieldTextarea" v-model="form.prompt" required maxlength="8000" rows="3" />
                </label>
              </div>

              <!-- Section 2: Compact 4-Column Run Budget -->
              <div class="p-4 space-y-2.5">
                <div class="flex items-center gap-2">
                  <h2 class="m-0 text-sm font-semibold text-foreground">运行预算</h2>
                  <HelpTip text="单次模型请求上限 30 秒 / 4096 输出 token；达到预算将明确中止。" />
                </div>
                <div class="grid grid-cols-2 sm:grid-cols-4 gap-3 max-w-2xl">
                  <label :class="fieldLabel">最多模型轮次<input :class="[fieldInput, 'font-mono tabular-nums']" v-model.number="form.limits.rounds" type="number" min="1" max="32" required /></label>
                  <label :class="fieldLabel">最多工具调用<input :class="[fieldInput, 'font-mono tabular-nums']" v-model.number="form.limits.toolCalls" type="number" min="1" max="64" required /></label>
                  <label :class="fieldLabel">上下文字符上限<input :class="[fieldInput, 'font-mono tabular-nums']" v-model.number="form.limits.contextCharacters" type="number" min="1000" max="200000" required /></label>
                  <label :class="fieldLabel">单轮响应字符上限<input :class="[fieldInput, 'font-mono tabular-nums']" v-model.number="form.limits.responseCharacters" type="number" min="1000" max="32000" required /></label>
                </div>
              </div>

              <!-- Section 3: Sub-Roles -->
              <div class="p-4 space-y-3">
                <div class="flex items-center gap-2">
                  <h2 class="m-0 text-sm font-semibold text-foreground">预定义子角色</h2>
                  <HelpTip text="主 Agent 按需委派；委派深度 1、全局并发 2，子角色共享总预算。" />
                </div>
                <div class="grid grid-cols-1 md:grid-cols-3 gap-3">
                  <article v-for="(role, name) in form.roles" :key="name" class="bg-muted/50 border border-border rounded-md p-3 flex flex-col gap-2" :aria-label="roleLabels[name]">
                    <div class="flex items-center justify-between gap-2">
                      <div class="flex items-center gap-2">
                        <strong class="text-xs text-foreground">{{ roleLabels[name] }}</strong>
                        <StatusBadge :status="role.tools.length ? 'READY' : 'QUEUED'" :dot="false">
                          {{ role.tools.length ? '启用' : '停用' }}
                        </StatusBadge>
                      </div>
                      <Button variant="outline" type="button" class="h-7 px-2 text-xs" @click="openRoleEditor(name)">
                        <SlidersHorizontal :size="12" aria-hidden="true" />编辑
                      </Button>
                    </div>
                    <p class="m-0 text-xs text-secondary line-clamp-2" :title="role.prompt">{{ role.prompt }}</p>
                    <div class="flex flex-wrap gap-1">
                      <span v-for="tool in role.tools" :key="tool" class="font-mono text-[11px] text-code bg-surface border border-border-subtle px-1.5 py-0.5 rounded">
                        {{ tool }}
                      </span>
                      <span v-if="!role.tools.length" class="text-[11px] text-tertiary">无查询工具</span>
                    </div>
                    <div class="mt-auto pt-2 border-t border-border-subtle text-[11px] font-mono text-tertiary tabular-nums">
                      最大 {{ role.limits.rounds }} 轮 · {{ role.limits.toolCalls }} 次调用 · {{ formatK(role.limits.contextCharacters) }} 字符上下文
                    </div>
                  </article>
                </div>
              </div>

              <div class="px-4 py-3 bg-muted/40 flex items-center justify-between gap-3 flex-wrap">
                <div class="flex-1 min-w-0">
                  <p v-if="save.error.value" :class="noticeBox({ tone: 'danger' })" class="m-0" role="alert">{{ save.error.value.message }}</p>
                  <p v-else-if="saved" role="status" class="m-0 text-xs text-success font-medium">配置已保存，下次运行生效</p>
                </div>
                <PendingButton :pending="save.isPending.value" reason="正在保存配置" type="submit">保存配置</PendingButton>
              </div>
            </form>

            <SlideDrawer
              :open="drawerOpen && editingRole !== null"
              :title="editingRole ? `编辑${roleLabels[editingRole]}` : '编辑角色'"
              description="权限在父任务允许范围内生效，清空工具即停用角色"
              @update:open="onDrawerToggle"
            >
              <fieldset v-if="editingRole && form?.roles[editingRole]" class="border-0 p-0 m-0 flex flex-col gap-3">
                <legend class="sr-only">{{ roleLabels[editingRole] }}</legend>
                <label :class="fieldLabel">
                  角色提示词
                  <textarea :class="fieldTextarea" v-model="form.roles[editingRole].prompt" required maxlength="4000" rows="4" />
                </label>
                <div>
                  <span class="text-xs font-medium text-secondary block mb-1.5">授权查询工具</span>
                  <div class="flex flex-wrap gap-1.5">
                    <label v-for="tool in queryTools" :key="tool" :class="[checkboxLabel, 'font-mono']">
                      <input :class="checkboxInput" v-model="form.roles[editingRole].tools" type="checkbox" :value="tool" />
                      {{ tool }}
                    </label>
                  </div>
                </div>
                <div class="grid grid-cols-2 gap-3">
                  <label :class="fieldLabel">最多轮次<input :class="[fieldInput, 'font-mono tabular-nums']" v-model.number="form.roles[editingRole].limits.rounds" type="number" min="1" max="32" required /></label>
                  <label :class="fieldLabel">最多调用<input :class="[fieldInput, 'font-mono tabular-nums']" v-model.number="form.roles[editingRole].limits.toolCalls" type="number" min="1" max="64" required /></label>
                  <label :class="fieldLabel">上下文字符<input :class="[fieldInput, 'font-mono tabular-nums']" v-model.number="form.roles[editingRole].limits.contextCharacters" type="number" min="1000" max="200000" required /></label>
                  <label :class="fieldLabel">响应字符<input :class="[fieldInput, 'font-mono tabular-nums']" v-model.number="form.roles[editingRole].limits.responseCharacters" type="number" min="1000" max="32000" required /></label>
                </div>
              </fieldset>
            </SlideDrawer>
          </TabsContent>

          <TabsContent value="security">
            <ToolPolicyForm />
          </TabsContent>

          <TabsContent value="embedding">
            <EmbeddingPanel />
          </TabsContent>
        </div>
      </div>
    </TabsRoot>
  </div>
</template>
