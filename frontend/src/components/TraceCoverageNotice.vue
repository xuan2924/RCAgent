<script setup lang="ts">
import type { TraceCoverage } from '../api/traces'
// Optional for cached responses from before the additive coverage contract.
defineProps<{ coverage?: TraceCoverage }>()
</script>
<template>
  <p v-if="coverage" class="notice"><strong>采样证据边界：</strong>{{ coverage.notice }}</p>
</template>
