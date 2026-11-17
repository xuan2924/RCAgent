<script setup lang="ts">
import type { TraceCoverage } from '../api/traces'
import { noticeBox } from './ui/recipes'

defineProps<{ coverage: TraceCoverage }>()
</script>
<template>
  <p :class="noticeBox({ tone: 'evidence' })"><strong>采样证据边界：</strong>{{ coverage.notice }}</p>
</template>
