export interface FriendlyErrorGuide {
  title: string
  explanation: string
  actionHint?: string
}

const FAILURE_CATALOG: Record<string, FriendlyErrorGuide> = {
  REPORT_OBSERVATION_REFERENCE_INVALID: {
    title: '诊断证据校验失败：缺少有效的观测数据引用',
    explanation: '生成的关键观测仅引用了历史知识库或子角色摘要，未关联本轮真实遥测（日志 / 指标 / 调用链）查询结果。',
    actionHint: '请确认观测窗口内有数据入库，或在证据中查看 ingestion 标记，若为 INGESTION_LAGGING 请待入库水位追上后重新发起诊断。',
  },
  REPORT_SUPPORT_MISSING: {
    title: '诊断证据校验失败：候选根因缺少实质性观测支撑',
    explanation: '诊断报告的根因判断仅引用了空查询结果，服务端已拦截未获观测支持的结论。',
    actionHint: '建议检查时间窗口是否覆盖故障发生时刻，并在证据中核对 ingestion 标记（INGESTION_LAGGING 表示入库水位落后）。',
  },
  REPORT_SERVICE_INVALID: {
    title: '诊断证据校验失败：报告服务未获当前运行观测授权',
    explanation: '报告中引用的受影响服务或疑似故障源不在本轮真实观测记录中。',
  },
  REPORT_TRACE_INVALID: {
    title: '诊断证据校验失败：关联 Trace ID 与引用证据不匹配',
    explanation: '报告列出的关联调用链不在其引用的观测证据集合内。',
  },
  REPORT_REFERENCE_INVALID: {
    title: '诊断证据校验失败：引用了不属于当前运行的证据',
    explanation: '报告引用的证据 ID 未在当前租约运行记录中持久化。',
  },
  REPORT_RECOMMENDATION_INCOMPLETE: {
    title: '诊断报告结构校验失败：处置建议缺少必填字段',
    explanation: '模型生成的恢复建议未完整包含目标、排查步骤、前置条件与回滚说明。',
  },
  AGENT_REPORT_INVALID: {
    title: '模型输出格式异常：未能生成合法的结构化诊断报告',
    explanation: '模型最终输出未通过服务端结构化报告 Schema 校验。',
  },
  AGENT_BUDGET_EXHAUSTED: {
    title: '诊断任务执行失败：推理预算已耗尽',
    explanation: 'Agent 已达到单次运行允许的最大模型轮次或工具调用上限，未能完成报告发布。',
    actionHint: '可在「诊断配置」适当调高轮次/调用预算，或缩小诊断时间窗口后重新发起任务。',
  },
  AGENT_ROUND_BUDGET: {
    title: '诊断任务执行失败：已达最大推理轮次上限',
    explanation: '在设定的最大对话轮次内未能收敛出可发布的根因报告。',
    actionHint: '可在「诊断配置」适当调高「最多模型轮次」，或聚焦具体现象后重试。',
  },
  AGENT_TOOL_BUDGET: {
    title: '诊断任务执行失败：已达最大工具调用次数上限',
    explanation: '单轮或整次运行的只读/工具调用次数触及预设上限。',
    actionHint: '可在「诊断配置」调高「最多工具调用」上限后重试。',
  },
  AGENT_NO_QUERY: {
    title: '诊断任务执行失败：未触发有效观测数据源查询',
    explanation: '模型试图在未执行任何日志、指标或调用链真实查询的情况下直接结束，已被围栏拒绝。',
  },
  AGENT_CONTEXT_LIMIT: {
    title: '诊断任务执行失败：上下文长度超出安全预算',
    explanation: '工具返回数据或对话累计字符数超过当前配置上限。',
    actionHint: '建议缩短排查时间窗口，或在「诊断配置」提高上下文字符上限。',
  },
  AGENT_RESPONSE_LIMIT: {
    title: '诊断任务执行失败：模型单轮响应字符超限',
    explanation: '模型单次返回内容长度超过安全配置上限。',
  },
  AGENT_TOOL_DENIED: {
    title: '诊断任务执行失败：请求了未授权或禁用的工具',
    explanation: '当前工具策略或角色权限不允许调用该工具。',
  },
  AGENT_SCOPE_DENIED: {
    title: '诊断任务执行失败：跨服务查询超出当前观测边界',
    explanation: '试图查询未通过本轮无歧义调用链或拓扑边授权的服务。',
  },
  AGENT_INTERRUPTED: {
    title: '诊断运行已中断',
    explanation: '任务在执行过程中被人工取消或运行线程被中断。',
  },
  LEASE_LOST: {
    title: '诊断运行已失去执行租约',
    explanation: '当前工作线程租约超时或已被其他运行实例接管。',
  },
  CHECKPOINT_INVALID: {
    title: '安全检查点恢复受阻：检查点校验未通过',
    explanation: '为防止重复执行副作用，系统已停止自动重放，请人工核对时间轴。',
  },
}

const KNOWLEDGE_DEGRADED_LABELS: Record<string, string> = {
  EMBEDDING_NOT_CONFIGURED: '未配置向量检索模型或已关闭向量检索（当前自动降级为纯关键词检索）',
  KNOWLEDGE_INDEX_NOT_READY: '知识库向量索引尚未就绪（当前仅关键词检索）',
  EMBEDDING_PROVIDER_CHANGED_REINDEX_REQUIRED: '向量模型或维度配置已变更但尚未重建索引（已降级为关键词检索）',
  EMBEDDING_CONFIGURATION_CHANGED: '检索期间向量配置发生变更（本次结果仅含关键词匹配）',
  EMBEDDING_BUSY: '向量生成服务繁忙（已降级为关键词检索）',
  EMBEDDING_PROVIDER_FAILED: '向量服务调用失败（已降级为关键词检索）',
  EMBEDDING_QUERY_TIMEOUT: '向量检索超时（已降级为关键词检索）',
  EMBEDDING_DIMENSION_MISMATCH: '向量维度不匹配（已降级为关键词检索）',
  EMBEDDING_NONFINITE_VECTOR: '向量服务返回异常数值（已降级为关键词检索）',
  EMBEDDING_ZERO_VECTOR: '向量服务返回空向量（已降级为关键词检索）',
}

export function describeTaskFailure(
  status: string,
  failureCode?: string | null,
): { title: string; code: string | null; hint: string } | null {
  const trimmedCode = failureCode?.trim() || null
  if (status === 'FAILED') {
    const mapped = trimmedCode ? FAILURE_CATALOG[trimmedCode] : undefined
    return {
      title: mapped ? `诊断任务执行失败：${mapped.title.replace(/^诊断[^：]*：/, '')}` : '诊断任务执行失败',
      code: trimmedCode,
      hint:
        mapped?.actionHint ??
        mapped?.explanation ??
        '请查看下方时间轴与证据检视，并核对证据中的 ingestion 标记，确认遥测入库水位已覆盖窗口后重新发起诊断。',
    }
  }
  if (status === 'NEEDS_ATTENTION') {
    return {
      title: '任务需人工核对（存在不确定副作用，已禁止自动重放）',
      code: trimmedCode,
      hint: '请核对时间轴与隔离工作区操作记录，确认实际影响后再决定是否重新发起诊断。',
    }
  }
  if (status === 'CANCELLED') {
    return {
      title: '任务已取消',
      code: trimmedCode,
      hint: '如需继续排查，请返回诊断工作台发起新的诊断任务。',
    }
  }
  return null
}

export function describeKnowledgeDegraded(code?: string | null): string {
  if (!code) return ''
  return KNOWLEDGE_DEGRADED_LABELS[code] ?? `向量检索降级为关键词检索（${code}）`
}
