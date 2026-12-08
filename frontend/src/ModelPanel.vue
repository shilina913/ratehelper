<script setup lang="ts">
import { computed, nextTick, ref, watch } from 'vue'
import type { Workspace } from './lab'
import { saveModelConfig, testModelConnection, type ModelInfo } from './remoteModels'

const props = defineProps<{
  workspace: Workspace
  models: ModelInfo[]
  selected: string
  error: string
}>()
const emit = defineEmits<{ select: [id: string]; saved: [workspace: string, model: ModelInfo] }>()
const slot = ref(props.selected)
const url = ref('')
const name = ref('')
const apiKey = ref('')
const pending = ref(false)
const feedback = ref('')
const saved = computed(() => props.models.find(model => model.id === slot.value))

watch(saved, (model) => {
  url.value = model?.url ?? ''
  name.value = model?.name ?? ''
  apiKey.value = ''
  feedback.value = ''
}, { immediate: true })

async function submit(action: 'save' | 'test') {
  pending.value = true
  feedback.value = ''
  const draft = { url: url.value, name: name.value, apiKey: apiKey.value }
  try {
    if (action === 'test') {
      feedback.value = (await testModelConnection(props.workspace, slot.value, draft)).message
    } else {
      const model = await saveModelConfig(props.workspace, slot.value, draft)
      apiKey.value = ''
      emit('saved', props.workspace.id, model)
      await nextTick()
      feedback.value = '已保存模型配置。'
    }
  } catch (error) {
    feedback.value = error instanceof Error ? error.message : '模型操作失败。'
  } finally {
    pending.value = false
  }
}
</script>

<template>
  <h3>配置模型</h3>
  <p v-if="error" role="alert">{{ error }}</p>
  <p v-else-if="!models.length" role="status">正在加载模型配置…</p>
  <fieldset v-else :disabled="pending" style="border: 0; padding: 0; margin: 0">
    <div class="fields">
      <label class="field">正在编辑
        <select v-model="slot">
          <option v-for="model in models" :key="model.id" :value="model.id">
            {{ model.id === 'balanced' ? '默认模型' : '备用模型' }}{{ model.name ? ' · ' + model.name : '' }}
          </option>
        </select>
      </label>
      <label class="field">模型名称<input v-model="name" maxlength="100" /></label>
      <label class="field">Base URL<input v-model="url" maxlength="500" placeholder="https://api.deepseek.com/v1" /></label>
      <label class="field">API Key
        <input v-model="apiKey" type="password" maxlength="2048" autocomplete="new-password"
          :placeholder="saved?.hasKey ? '已配置，留空保留' : '输入 API Key'" />
      </label>
    </div>
    <div class="card-actions">
      <button class="primary" @click="submit('save')">保存模型</button>
      <button class="ghost" @click="submit('test')">测试连接</button>
      <button class="ghost" :disabled="!saved?.name || !saved.hasKey" @click="emit('select', slot); feedback = '已切换当前会话模型。'">
        设为当前模型
      </button>
    </div>
  </fieldset>
  <p v-if="pending" role="status">正在请求后端…</p>
  <p v-else-if="feedback" role="status" class="panel-feedback">{{ feedback }}</p>
</template>
