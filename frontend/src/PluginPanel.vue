<script setup lang="ts">
import { onMounted, ref } from 'vue'
import type { Workspace } from './lab'
import { currencies, labels } from './agent'

interface Field { path: string; type: string; required: boolean }
interface Plugin {
  name: string; url: string; method: string; timeout: number; enabled: boolean
  input: Record<string, Field>; output: Record<string, Field>
}
const props = defineProps<{ workspace: Workspace }>()
const emit = defineEmits<{ changed: [] }>()
const plugin = ref<Plugin>()
const input = ref('')
const output = ref('')
const source = ref('')
const currency = ref('JPY')
const rateType = ref('CASH_SELL')
const busy = ref(false)
const message = ref('')
const result = ref<unknown>()
async function request(route = '', method = 'GET', body?: unknown) {
  const params = props.workspace.path ? '?' + new URLSearchParams({ path: props.workspace.path }) : ''
  const response = await fetch('/api/workspaces/' + props.workspace.id + '/plugin' + route + params, {
    method, cache: 'no-store', headers: { 'X-RateHelper': 'workspace', 'Content-Type': 'application/json' },
    body: body ? JSON.stringify(body) : undefined,
  })
  const data = await response.json().catch(() => null)
  if (!response.ok || !data) throw new Error(data?.message || '插件服务不可用。')
  return data
}
onMounted(async () => {
  busy.value = true
  try {
    const view = await request()
    plugin.value = view.configuration
    input.value = JSON.stringify(view.configuration.input, null, 2)
    output.value = JSON.stringify(view.configuration.output, null, 2)
    source.value = view.source
  } catch (error) { message.value = error instanceof Error ? error.message : '读取失败。' }
  finally { busy.value = false }
})
async function run(trial: boolean) {
  if (!plugin.value) return
  busy.value = true
  message.value = ''
  result.value = undefined
  try {
    let configuration
    try { configuration = { ...plugin.value, input: JSON.parse(input.value), output: JSON.parse(output.value) } }
    catch { throw new Error('输入输出定义须为有效 JSON。') }
    if (trial) {
      const lookup = await request('/trial', 'POST', {
        configuration, query: { baseCurrency: currency.value, quoteCurrency: 'CNY', rateType: rateType.value },
      })
      result.value = lookup
      message.value = ({
        ok: '试调成功。', stale: '试调成功，上期报价。', missing: '当前未挂牌。',
        rejected: '银行拒绝请求，请检查插件入参。', badResponse: '银行返回结果校验失败。',
        disabled: '插件不可用，银行请求次数为零。', unconfigured: '请先填写接口地址。',
        unavailable: '接口暂时不可用或超时。',
      } as Record<string,string>)[lookup.status] || '试调未执行。'
    } else {
      const view = await request('', 'PUT', configuration)
      source.value = view.source
      message.value = '已保存插件配置。'
      emit('changed')
    }
  } catch (error) { message.value = error instanceof Error ? error.message : '操作失败。' }
  finally { busy.value = false }
}
</script>

<template>
  <p v-if="!plugin && busy" role="status">正在加载插件配置…</p>
  <fieldset v-if="plugin" :disabled="busy" style="border:0;padding:0;margin:0">
    <p>配置来源 · {{ source }}。试调使用当前表单，聊天使用已保存配置。</p>
    <label class="check"><input v-model="plugin.enabled" type="checkbox" />在当前工作区启用此插件</label>
    <div class="fields">
      <label class="field">插件名称<input v-model="plugin.name" maxlength="80" /></label>
      <label class="field">请求方法<input value="GET" readonly /></label>
      <label class="field wide">接口地址<input v-model="plugin.url" placeholder="http://127.0.0.1:9000/quotes" /></label>
      <label class="field">超时（毫秒）<input v-model.number="plugin.timeout" type="number" min="100" max="30000" /></label>
    </div>
    <p>输入的 path 为发给银行的参数名。输出的 path 为 JSON Pointer，例如 /price 或 /data/price。unit 为 integer，其余为 string。</p>
    <div class="fields">
      <label class="field">入参定义（JSON）<textarea v-model="input" rows="10" spellcheck="false" /></label>
      <label class="field">出参定义（JSON）<textarea v-model="output" rows="10" spellcheck="false" /></label>
      <label class="field">试调币种<select v-model="currency"><option v-for="(name, code) in currencies" :key="code" :value="code">{{ name }}</option></select></label>
      <label class="field">试调牌价<select v-model="rateType"><option v-for="(name, code) in labels" :key="code" :value="code">{{ name }}</option></select></label>
    </div>
    <div class="card-actions">
      <button class="primary" @click="run(false)">保存插件</button>
      <button class="ghost" @click="run(true)">试调当前配置</button>
    </div>
  </fieldset>
  <p v-if="busy" role="status">正在请求后端…</p>
  <p v-if="message" role="status" class="panel-feedback">{{ message }}</p>
  <details v-if="result" open class="file-summary"><summary>请求、银行返回和校验结果</summary><pre>{{ JSON.stringify(result, null, 2) }}</pre></details>
</template>
