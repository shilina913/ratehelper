<script setup lang="ts">
import { computed, ref } from 'vue'
import Icon from './Icon.vue'
import { demoQuote, interpret, toQuery, type Currency, type RateType } from './agent'
import { currencies, labels } from './agent'
import { lab, newWorkspace, type Session, type Workspace } from './lab'
import { readSkillZip } from './skill'

const props = defineProps<{ workspace: Workspace; session: Session; compact: () => string }>()
const emit = defineEmits<{ workspace: [id: string]; session: [id: number]; changed: []; 'new-session': [] }>()
const tabs = { workspace: 'Workspace', skill: 'Skills', plugin: 'API 插件', model: '模型', context: '上下文', review: '回放评测' }
type Tab = keyof typeof tabs
const tab = ref<Tab>('workspace')
const dialog = ref<HTMLDialogElement>()
const loadFeedback = ref('')
const loading = ref(false)
const draftPlugin = ref({ ...props.workspace.plugin })
const draftModel = ref({ ...props.workspace.models[0]! })
const key = ref('')
const trialCurrency = ref<Currency>('JPY')
const trialType = ref<RateType>('CASH_SELL')
const fields = computed(() => JSON.stringify({
  request: { baseCurrency: trialCurrency.value, quoteCurrency: 'CNY', rateType: trialType.value },
  response: { status: 'ok | stale | missing | timeout', price: 'string', unit: 'integer', publishedAt: 'ISO 8601', source: 'string' },
}, null, 2))

function selectModel(id: string) {
  const found = props.workspace.models.find(model => model.id === id)
  if (found) draftModel.value = { ...found }
  key.value = ''
}

function selectTab(value: Tab) {
  tab.value = value
  loadFeedback.value = ''
  draftPlugin.value = { ...props.workspace.plugin }
  selectModel(props.session.model)
}

function open(value: Tab = 'workspace') {
  selectTab(value)
  if (!dialog.value?.open) dialog.value?.showModal()
}

function close() {
  key.value = ''
  dialog.value?.close()
}

defineExpose({ open })

async function addDirectory(event: Event) {
  const element = event.target as HTMLInputElement
  const files = Array.from(element.files ?? [])
  element.value = ''
  const first = files[0]?.webkitRelativePath
  const name = first?.split('/')[0]
  const agent = files.find(file => file.webkitRelativePath === name + '/Agent.md')
  if (!name || !agent || agent.size > 64 * 1024 || files.length > 500) {
    loadFeedback.value = '请选择根目录含 Agent.md 的文件夹。目录最多 500 个文件，Agent.md 最大 64 KB。'
    return
  }
  try {
    const instructions = (await agent.text()).trim()
    if (!instructions) throw new Error('Agent.md 为空。')
    if (!dialog.value?.open || tab.value !== 'workspace') return
    const workspace = newWorkspace('dir-' + (++lab.next), name, ++lab.next)
    workspace.instructions = instructions
    workspace.files = files.map(file => file.webkitRelativePath.slice(name.length + 1)).sort()
    lab.workspaces.push(workspace)
    emit('workspace', workspace.id)
    loadFeedback.value = '已添加目录并读取 Agent.md。'
  } catch (error) {
    loadFeedback.value = error instanceof Error ? error.message : '无法读取目录。'
  }
}

async function uploadSkill(event: Event) {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (!file) return
  const workspace = props.workspace
  try {
    const { name, body } = await readSkillZip(file)
    if (!dialog.value?.open || workspace !== props.workspace || tab.value !== 'skill') return
    emit('changed')
    workspace.skill = { name, content: body, enabled: true }
    loadFeedback.value = '已安装 ' + name
  } catch (error) {
    loadFeedback.value = error instanceof Error ? error.message : '无法读取 Skill ZIP。'
  }
}

function savePlugin() {
  const plugin = draftPlugin.value
  if (!plugin.name.trim() || !plugin.url.trim() || !Number.isInteger(plugin.timeout) || plugin.timeout < 100 || plugin.timeout > 10000) {
    loadFeedback.value = '请填写名称、地址及 100 至 10000 毫秒的超时。'
    return
  }
  emit('changed')
  props.workspace.plugin = { ...plugin }
  loadFeedback.value = '已保存插件配置。'
}

async function trial() {
  if (draftPlugin.value.url !== 'mock://demo/query') {
    loadFeedback.value = '模拟试调请使用 mock://demo/query。'
    return
  }
  loading.value = true
  const query = { baseCurrency: trialCurrency.value, quoteCurrency: 'CNY' as const, rateType: trialType.value }
  const result = await demoQuote(query, draftPlugin.value.fixture, draftPlugin.value.timeout, new AbortController().signal)
  loading.value = false
  if (tab.value === 'plugin') loadFeedback.value = JSON.stringify({ request: query, response: result }, null, 2)
}

function saveModel() {
  const model = draftModel.value
  if (!model.url.trim() || !model.name.trim()) {
    loadFeedback.value = '请填写 Base URL 和模型名称。'
    return
  }
  emit('changed')
  Object.assign(props.workspace.models.find(item => item.id === model.id)!, model, { configured: model.configured || !!key.value.trim() })
  selectModel(model.id)
  loadFeedback.value = '已保存模型配置。'
}

async function review() {
  const first = interpret('我想用人民币买美元。', {}).conditions ?? {}
  const second = interpret('我要现汇。', first).conditions ?? {}
  const query = toQuery(second)
  const timeout = query && await demoQuote(query, 'timeout', 100, new AbortController().signal)
  if (tab.value !== 'review') return
  loadFeedback.value = [
    (!toQuery(first) ? '通过' : '失败') + ' · 缺少牌价条件时等待补充',
    (query?.rateType === 'SPOT_SELL' ? '通过' : '失败') + ' · 跨轮补齐银行卖出口径',
    (timeout?.status === 'timeout' && !('price' in timeout) ? '通过' : '失败') + ' · 超时结果无价格',
  ].join('\n')
}
</script>

<template>
  <dialog ref="dialog" aria-labelledby="config-title" @close="key = ''">
    <div class="dialog-top"><h2 id="config-title">Harness 配置台</h2><button class="ghost" aria-label="关闭配置" @click="close"><Icon name="close" /></button></div>
    <div class="tabs">
      <button v-for="(label, name) in tabs" :key="name" :aria-current="tab === name" @click="selectTab(name)">{{ label }}</button>
    </div>
    <div class="panel">
      <template v-if="tab === 'workspace'">
        <h3>选择工作目录</h3>
        <p>各工作区分别保存会话和配置。选择本地目录后读取根目录的 Agent.md。</p>
        <div class="fields">
          <label class="field">当前工作区<select :value="workspace.id" @change="emit('workspace', ($event.target as HTMLSelectElement).value); loadFeedback = ''">
            <option v-for="space in lab.workspaces" :key="space.id" :value="space.id">{{ space.name }}</option>
          </select></label>
          <label class="field">添加本地目录<input type="file" webkitdirectory multiple @change="addDirectory" /></label>
        </div>
        <details class="file-summary"><summary>查看 Agent.md 和文件清单（{{ workspace.files.length }}）</summary><pre>{{ workspace.files.join('\n') }}</pre><pre>{{ workspace.instructions }}</pre></details>
        <div class="section-label">当前工作区的对话</div>
        <div class="history"><button v-for="chat in workspace.sessions" :key="chat.id" :class="{ active: chat.id === session.id }" @click="emit('session', chat.id); close()"><Icon name="chat" /><span>{{ chat.title }}</span></button></div>
        <div class="card-actions"><button class="primary" @click="emit('new-session'); close()">新建对话</button></div>
      </template>
      <template v-else-if="tab === 'skill'">
        <h3>上传 Skill ZIP</h3>
        <p>ZIP 根目录或一级子目录须包含一份带名称、说明和正文的 SKILL.md。 <a href="./counter-fx-skill.zip" download="柜面汇率Skill.zip">下载样例 ZIP</a></p>
        <label class="field">选择 Skill ZIP<input type="file" accept=".zip,application/zip" @change="uploadSkill" /></label>
        <template v-if="workspace.skill.name">
          <details class="file-summary"><summary>{{ workspace.skill.name }}</summary><pre>{{ workspace.skill.content || '查询前核对币种、牌价类型、报价单位和发布时间。' }}</pre></details>
          <label class="check"><input v-model="workspace.skill.enabled" type="checkbox" @change="emit('changed')" />在当前工作区启用</label>
        </template>
        <p v-else>当前工作区还没有 Skill。</p>
      </template>
      <template v-else-if="tab === 'plugin'">
        <h3>配置 API 插件</h3>
        <p>试调使用本地样例，可查看请求参数与响应。</p>
        <label class="check"><input v-model="draftPlugin.enabled" type="checkbox" />在当前工作区启用</label>
        <div class="fields">
          <label class="field">插件名称<input v-model="draftPlugin.name" maxlength="60" /></label>
          <label class="field">请求方法<input value="GET" readonly /></label>
          <label class="field wide">接口地址<input v-model="draftPlugin.url" /></label>
          <label class="field">超时（毫秒）<input v-model.number="draftPlugin.timeout" type="number" min="100" max="10000" /></label>
          <label class="field">模拟银行响应<select v-model="draftPlugin.fixture"><option value="ok">正常</option><option value="missing">未挂牌</option><option value="stale">上期报价</option><option value="timeout">超时</option></select></label>
          <label class="field">试调币种<select v-model="trialCurrency"><option v-for="(label, code) in currencies" :key="code" :value="code">{{ label }}</option></select></label>
          <label class="field">试调牌价<select v-model="trialType"><option v-for="(label, type) in labels" :key="type" :value="type">{{ label }}</option></select></label>
        </div>
        <details class="file-summary"><summary>查看接口字段</summary><pre>{{ fields }}</pre></details>
        <div class="card-actions"><button class="primary" @click="savePlugin">保存插件</button><button class="ghost" :disabled="loading" @click="trial">{{ loading ? '试调中…' : '模拟试调' }}</button></div>
      </template>
      <template v-else-if="tab === 'model'">
        <h3>配置模型</h3><p>演练支持测试地址 mock://model。测试 Key 仅记录填写状态。</p>
        <div class="fields">
          <label class="field">正在编辑<select :value="draftModel.id" @change="selectModel(($event.target as HTMLSelectElement).value)">
            <option v-for="model in workspace.models" :key="model.id" :value="model.id">{{ model.name }}</option>
          </select></label>
          <label class="field">模型名称<input v-model="draftModel.name" maxlength="60" /></label>
          <label class="field">Base URL<input v-model="draftModel.url" /></label>
          <label class="field">测试 Key<input v-model="key" type="password" autocomplete="new-password" :placeholder="draftModel.configured ? '已配置' : '输入测试 Key'" /></label>
        </div>
        <div class="card-actions">
          <button class="primary" @click="saveModel">保存模型</button>
          <button class="ghost" @click="loadFeedback = draftModel.url === 'mock://model' && draftModel.name.trim() && (draftModel.configured || key.trim()) ? '模拟连接通过。' : '模拟连接失败，请核对配置。'">测试连接</button>
          <button class="ghost" @click="emit('changed'); session.model = draftModel.id; loadFeedback = '已切换当前会话模型。'">设为当前模型</button>
        </div>
      </template>
      <template v-else-if="tab === 'context'">
        <h3>观察长对话如何继续</h3><p>上下文用量为本地演练估算。压缩保留查询条件和历史消息。</p>
        <div class="metrics"><div class="metric"><b>{{ session.usage.toLocaleString('zh-CN') }}</b><small>当前模拟用量</small></div><div class="metric"><b>2,400</b><small>自动压缩阈值</small></div></div>
        <label class="check"><input v-model="workspace.autoCompact" type="checkbox" />超过阈值时自动压缩</label>
        <div class="card-actions"><button class="primary" @click="loadFeedback = compact()">立即压缩</button><button class="ghost" @click="session.usage += 2200; loadFeedback = '已载入长会话模拟用量。'">载入长会话</button></div>
        <p v-if="session.summary">{{ session.summary }}</p>
      </template>
      <template v-else>
        <h3>回放固定样例</h3><p>核对缺参、跨轮补充和超时行为。回放使用本地样例。</p>
        <div class="card-actions"><button class="primary" @click="review">运行样例</button></div>
      </template>
      <pre v-if="loadFeedback" class="panel-feedback config-feedback" role="status">{{ loadFeedback }}</pre>
    </div>
  </dialog>
</template>
