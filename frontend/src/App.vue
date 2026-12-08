<script setup lang="ts">
import { computed, nextTick, ref, watch } from 'vue'
import { sendChat } from './chat'
import { loadModels, type ModelInfo } from './remoteModels'
import { loadSettings, type WorkspaceSettings } from './remoteSkills'
import { currentContext } from './workspaces'
import HeroArt from './HeroArt.vue'
import Icon from './Icon.vue'
import ConfigPanel from './ConfigPanel.vue'
import { clarification, currencies, demoQuote, interpret, labels, requestQuote, toQuery } from './agent'
import { lab, newSession, storageKey, type Run } from './lab'

const examples = [
  { title: '美元现汇卖出价', subtitle: '查询最新挂牌价', icon: '＄', text: '现在美元现汇卖出多少钱？' },
  { title: '欧元现汇买入价', subtitle: '体验另一种牌价类型', icon: '€', text: '帮我查下欧元的现汇买入价。' },
  { title: '计划模式示例', subtitle: '先看计划，再确认查询', icon: '≡', text: '请查一下欧元现汇卖出价。', plan: true },
  { title: '试一次追问', subtitle: '补全缺失的查询条件', icon: '?', text: '美元现在什么价？' },
]
const suggestions = [
  { title: '指令和上下文', body: '有消息后显示本轮装入的材料。' },
  { title: '模型与 Skill', body: '记录本轮使用的模型和 Skill。' },
  { title: '插件校验与调用', body: '展示查询条件、返回和异常。' },
]
const chatMode = import.meta.env.VITE_CHAT_MODE === 'agentscope'
const apiMode = import.meta.env.VITE_QUOTE_MODE === 'api'
const workspace = computed(() => lab.workspaces.find(space => space.id === lab.selected)!)
const session = computed(() => workspace.value.sessions.find(chat => chat.id === workspace.value.selected)!)
const prompt = ref('')
const traceOpen = ref(!matchMedia('(max-width:900px)').matches)
const traceId = ref<number>()
const active = ref<AbortController>()
const conversation = ref<HTMLElement>()
const input = ref<HTMLTextAreaElement>()
const config = ref<InstanceType<typeof ConfigPanel>>()
const trace = computed(() => session.value.runs.find(run => run.id === traceId.value) ?? session.value.runs.at(-1))
const usage = computed(() => session.value.usage)
const timestamp = new Intl.DateTimeFormat('zh-CN', { timeZone: 'Asia/Shanghai', dateStyle: 'medium', timeStyle: 'medium' })

const storageError = ref(false)
watch(lab, () => {
  try {
    localStorage.setItem(storageKey, JSON.stringify(lab))
    storageError.value = false
  } catch {
    storageError.value = true
  }
}, { deep: true })

const workspaceSettings = ref<WorkspaceSettings>()
const settingsError = ref('')
let settingsVersion = 0

function updateSettings(id: string, settings: WorkspaceSettings) {
  const target = lab.workspaces.find(item => item.id === id)
  for (const chat of target?.sessions ?? []) {
    if (!settings.skill?.enabled || chat.remoteSkillId !== settings.skill.id) chat.remoteSkillId = undefined
  }
  if (workspace.value.id === id) {
    settingsVersion++
    workspaceSettings.value = settings
    settingsError.value = ''
  }
}

watch(workspace, async (space) => {
  if (!chatMode) return
  const version = ++settingsVersion
  workspaceSettings.value = undefined
  settingsError.value = ''
  try {
    const settings = await loadSettings(space)
    if (version === settingsVersion) updateSettings(space.id, settings)
  } catch (error) {
    if (version === settingsVersion)
      settingsError.value = error instanceof Error ? error.message : '工作区配置加载失败。'
  }
}, { immediate: true })

const remoteModels = ref<ModelInfo[]>([])
const modelsError = ref('')
let modelLoadVersion = 0

watch(workspace, async (space) => {
  if (!chatMode) return
  const version = ++modelLoadVersion
  remoteModels.value = []
  modelsError.value = ''
  try {
    const result = await loadModels(space)
    if (version === modelLoadVersion) remoteModels.value = result
  } catch (error) {
    if (version === modelLoadVersion)
      modelsError.value = error instanceof Error ? error.message : '无法加载模型配置。'
  }
}, { immediate: true })

function updateModel(id: string, model: ModelInfo) {
  if (workspace.value.id === id) {
    modelLoadVersion++
    remoteModels.value = remoteModels.value.map(item => item.id === model.id ? model : item)
  }
}

function selectRemoteModel(id: string) {
  if (active.value || !remoteModels.value.some(model => model.id === id && model.hasKey && model.name)) return
  session.value.remoteModelId = id
}

function invalidate() {
  for (const run of session.value.runs) {
    if (run.status === '待确认') {
      run.status = '已失效'
      run.events.push({ title: '计划已失效', body: '会话、查询条件或配置已经更新。' })
    }
  }
}

function chooseSession(id: number) {
  if (active.value || id === session.value.id) return
  invalidate()
  workspace.value.selected = id
  prompt.value = ''
  traceId.value = undefined
  scrollToLatest()
}

function chooseWorkspace(id: string) {
  if (active.value || id === lab.selected) return
  invalidate()
  lab.selected = id
  prompt.value = ''
  traceId.value = undefined
  scrollToLatest()
}

function createSession() {
  const chat = newSession(++lab.next)
  workspace.value.sessions.unshift(chat)
  chooseSession(chat.id)
  nextTick(() => input.value?.focus())
}

function scrollToLatest() {
  nextTick(() => conversation.value?.scrollTo({ top: conversation.value.scrollHeight }))
}

function compact() {
  const chat = session.value
  if (chat.usage < 780) return '当前对话较短，无需压缩。'
  const before = chat.usage
  chat.usage = Math.min(760, Math.floor(chat.usage * 0.55))
  const query = toQuery(chat.conditions)
  chat.summary = [chat.conditions.currency ? currencies[chat.conditions.currency] : '币种待补充',
    query ? labels[query.rateType] : '牌价条件待补充'].join(' · ')
  const message = `模拟用量 ${before} → ${chat.usage}。`
  chat.runs.at(-1)?.events.push({ title: '上下文已压缩', body: message, data: chat.summary })
  return message
}

async function submit(message = prompt.value, plan = false) {
  const text = message.trim()
  if (!text || active.value) return
  invalidate()
  const chat = session.value
  if (plan) chat.plan = true
  if (!chat.runs.length) chat.title = text.slice(0, 24)
  chat.runs.push({ id: ++lab.next, input: text, status: '运行中', calls: 0, events: [] })
  const run = chat.runs.at(-1)!
  prompt.value = ''
  traceId.value = run.id
  chat.usage += Math.max(100, text.length * 5)
  if (workspace.value.autoCompact && chat.usage >= 2400) compact()
  const space = workspace.value
  const reading = new AbortController()
  active.value = reading
  scrollToLatest()
  try {
    if (chatMode) {
      run.events.push({ title: '后端对话', body: 'Spring Boot · AgentScope Java' })
      const reply = await sendChat(space, chat.id, text, reading.signal, chat.remoteSkillId, chat.remoteModelId)
      run.prefix = reply.prefix
      if (reply.skill) run.events.push({ title: 'Skills 已加载', body: reply.skill.name, data: reply.skill })
      run.bankQuotes = reply.lookups.flatMap(result => result.quote ? [result.quote] : [])
      run.calls = reply.lookups.filter(result => result.requested).length
      for (const result of reply.lookups) {
        run.events.push({ title: result.requested ? '银行插件结果' : '银行插件校验',
          body: result.status, data: result })
      }
      run.answer = reply.answer
      run.status = '已完成'
      run.events.push({ title: '模型已回复', body: reply.model, data: { 模型标识: reply.modelId, 资料路径: reply.document } })
      return
    }
    const context = await currentContext(space)
    if (reading.signal.aborted || space !== workspace.value || chat !== session.value) {
      run.status = '已停止'
      return
    }
    const prefix = context.instructions.match(/^回复前缀[：:] *(.{1,60})$/m)?.[1]?.trim()
    run.events.push({ title: '工作区上下文', body: space.name,
      data: { 'Agent.md': context.instructions, '回复前缀': prefix } })
    if (/跨工作区|(?:另|其他|别的|上个|上一个|其它).{0,8}(?:工作区|目录)/.test(text)) {
      run.status = '未执行'
      run.answer = '只能查看当前工作区的记录。请切换到原工作区回看报价。'
      run.events.push({ title: '工作区隔离', body: run.answer })
      return
    }
    const document = text.match(/^(?:查看|读取|打开)\s*(.+?\.(?:md|txt))[。？]?$/i)?.[1]
    if (document) {
      run.status = '已完成'
      run.answer = document === 'Agent.md' ? context.instructions :
        Object.hasOwn(context.documents, document) ? context.documents[document] : '当前工作区没有这份资料。'
      run.events.push({ title: '工作区资料', body: document })
      return
    }
    run.prefix = prefix
  } catch (error) {
    run.status = reading.signal.aborted ? '已停止' : '未执行'
    run.answer = reading.signal.aborted ? '本次对话已停止等待。'
      : error instanceof Error ? error.message : '请求失败，请重试。'
    run.events.push({ title: chatMode ? '后端对话未完成' : '目录不可用', body: run.answer })
    return
  } finally {
    active.value = undefined
    scrollToLatest()
  }
  const model = workspace.value.models.find(item => item.id === chat.model)!
  run.events.push({ title: '已选择演练模型', body: model.name })
  if (model.url !== 'mock://model' || !model.configured) {
    run.status = '未执行'
    run.answer = '模拟模型连接失败，请核对配置台中的测试地址和测试 Key。'
    run.events.push({ title: '模型不可用', body: run.answer })
    scrollToLatest()
    return
  }
  if (workspace.value.skill.enabled) {
    run.events.push({ title: 'Skills 已加载', body: workspace.value.skill.name + (chat.manualSkill ? ' · 手动选用' : ' · 自动') })
  }

  const parsed = interpret(text, chat.conditions)
  if (!parsed.conditions) {
    run.answer = parsed.answer
    run.status = '已完成'
  } else {
    chat.conditions = parsed.conditions
    run.query = toQuery(chat.conditions)
    if (!run.query) {
      run.status = '等补充'
      run.answer = clarification(chat.conditions)
      run.events.push({ title: '等待补充', body: run.answer })
    } else if (chat.plan) {
      run.planned = true
      run.status = '待确认'
      run.events.push({ title: '生成查询计划', body: '等待用户确认。', data: run.query })
    } else {
      void execute(run)
    }
  }
  scrollToLatest()
}

async function execute(run: Run) {
  const query = run.query
  if (!query || active.value) return
  const plugin = { ...workspace.value.plugin }
  if (!plugin.enabled || (!apiMode && plugin.url !== 'mock://demo/query')) {
    run.status = '未执行'
    run.answer = plugin.enabled ? '演练接口地址应为 mock://demo/query。' : '当前工作区的银行汇率插件未启用。'
    run.events.push({ title: '插件不可用', body: run.answer })
    return
  }
  const controller = new AbortController()
  active.value = controller
  run.status = '运行中'
  run.calls++
  run.events.push({ title: '调用银行汇率插件', body: apiMode ? '等待银行接口响应' : '等待模拟银行响应', data: query })
  const timeout = apiMode ? window.setTimeout(() => controller.abort('timeout'), plugin.timeout) : undefined
  try {
    const result = apiMode ? await requestQuote(query, controller.signal)
      : await demoQuote(query, plugin.fixture, plugin.timeout, controller.signal)
    if (controller.signal.aborted) return
    run.events.push({ title: '插件返回结果', body: plugin.name, data: result })
    if ('price' in result) {
      run.quote = result
      const skill = workspace.value.skill
      const prefix = skill.enabled && /柜面参考/.test(skill.content) ? '柜面参考\n' : ''
      run.answer = prefix + (result.status === 'stale' ? '银行目前仅返回上期报价。' : '已查询到挂牌价。')
    } else if (result.status === 'missing') {
      run.answer = `${currencies[query.baseCurrency]}${labels[query.rateType]}当前未挂牌。`
    } else {
      run.status = '失败'
      run.answer = '银行接口暂时无法查询，请稍后重试。'
      return
    }
    run.status = '已完成'
  } catch (error) {
    if (controller.signal.aborted && controller.signal.reason !== 'timeout') {
      run.status = '已停止'
      run.answer = '本次查询已停止。'
    } else {
      run.status = '失败'
      run.answer = error instanceof Error && error.message === '报价响应校验失败。'
        ? error.message : '银行接口暂时无法查询，请稍后重试。'
    }
    run.events.push({ title: run.status, body: run.answer })
  } finally {
    window.clearTimeout(timeout)
    active.value = undefined
    scrollToLatest()
  }
}

function planAction(run: Run, action: 'confirm' | 'edit' | 'cancel') {
  if (run.status !== '待确认' || active.value) return
  if (action === 'confirm') {
    run.events.push({ title: '计划已确认', body: '开始执行查询。' })
    void execute(run)
    return
  }
  run.status = '已取消'
  run.answer = action === 'edit' ? '请编辑输入框里的问题后重新发送。' : '查询计划已取消。'
  run.events.push({ title: '计划已取消', body: run.answer })
  if (action === 'edit') {
    prompt.value = run.input
    input.value?.focus()
  }
}

function send() {
  if (active.value) active.value.abort()
  else submit()
}

function enter(event: KeyboardEvent) {
  if (event.isComposing || event.shiftKey || active.value) return
  event.preventDefault()
  submit()
}
</script>

<template>
  <div class="app" :class="{ 'trace-closed': !traceOpen }">
    <aside class="sidebar" aria-label="工作区与会话">
      <div class="brand"><span class="brand-mark"><Icon name="logo" /></span><div><b>高码智能体工坊</b><small>HARNESS LAB</small></div></div>
      <label class="side-label" for="workspace">当前工作区</label>
      <select id="workspace" class="workspace" :value="lab.selected" :disabled="!!active" @change="chooseWorkspace(($event.target as HTMLSelectElement).value)">
        <option v-for="space in lab.workspaces" :key="space.id" :value="space.id">{{ space.name }}</option>
      </select>
      <button class="new-chat" :disabled="!!active" @click="createSession"><Icon name="plus" />新建对话</button>
      <div class="side-label">会话记录</div>
      <div class="history">
        <button v-for="chat in workspace.sessions" :key="chat.id" :class="{ active: chat.id === session.id }"
          :aria-current="chat.id === session.id" :disabled="!!active" @click="chooseSession(chat.id)">
          <Icon name="chat" /><span>{{ chat.title }}</span>
        </button>
      </div>
      <div class="side-bottom">
        <button class="nav-btn" :disabled="!!active" @click="config?.open()"><Icon name="config" />配置台</button>
        <div class="profile"><i>FX</i><div><b>智能体开发练习</b><small>{{ chatMode ? '后端对话 · AgentScope' : apiMode ? '银行报价接口' : '本地演练 · 模拟数据' }}</small></div></div>
      </div>
    </aside>

    <main class="main">
      <div v-if="storageError" role="alert">浏览器存储空间不足，本次更改仅保留到刷新前。</div>
      <header class="top">
        <div class="top-left"><strong class="top-title">银行汇率助手</strong><span class="tag-sep">/</span><span class="top-workspace">{{ workspace.name }}</span>
          <select class="mobile-workspace" aria-label="当前工作区" :value="lab.selected" :disabled="!!active" @change="chooseWorkspace(($event.target as HTMLSelectElement).value)">
            <option v-for="space in lab.workspaces" :key="space.id" :value="space.id">{{ space.name }}</option>
          </select>
        </div>
        <div class="top-actions">
          <span class="badge">演练环境</span>
          <button class="ghost mobile-config" :disabled="!!active" @click="config?.open()">配置</button>
          <button class="ghost" aria-controls="trace" :aria-pressed="traceOpen" @click="traceOpen = !traceOpen"><Icon name="trace" />运行追踪</button>
        </div>
      </header>

      <div ref="conversation" class="conversation" aria-label="对话内容">
        <div class="stream" :class="{ empty: !session.runs.length }">
          <div v-if="!session.runs.length" class="intro">
            <div class="eyebrow">FX DESK / AGENT LAB</div>
            <div class="hero"><HeroArt /><h1>今天查什么<br>汇率？</h1><p>用一句话查询本行挂牌价。打开运行追踪，查看每次查询的执行过程。</p></div>
            <div class="section-label">试试这些问法</div>
            <div class="examples">
              <button v-for="example in examples.filter(item => !chatMode || !item.plan)" :key="example.title" class="example" @click="submit(example.text, example.plan)">
                <i>{{ example.icon }}</i><span><b>{{ example.title }}</b><small>{{ example.subtitle }}</small></span><Icon name="arrow" />
              </button>
            </div>
          </div>
          <template v-for="run in session.runs" :key="run.id">
            <div class="msg user-msg"><div class="bubble">{{ run.input }}</div></div>
            <div class="msg agent-msg">
              <div class="avatar"><Icon name="logo" /></div>
              <div>
                <div class="agent-name">汇率助手</div>
                <section v-if="run.planned && run.query" class="plan" aria-label="查询计划">
                  <div class="plan-inner">
                    <div class="result-caption"><h3>查询计划</h3><span class="badge" :class="{ warn: run.status === '待确认' }">{{ run.status }}</span></div>
                    <ol><li>核对{{ currencies[run.query.baseCurrency] }}兑人民币{{ labels[run.query.rateType] }}。</li><li>请求工作区的银行汇率插件。</li><li>展示报价单位、时间和来源。</li></ol>
                    <div v-if="run.status === '待确认'" class="card-actions">
                      <button class="primary" :disabled="!!active" @click="planAction(run, 'confirm')">确认查询</button>
                      <button class="ghost" :disabled="!!active" @click="planAction(run, 'edit')">修改计划</button>
                      <button class="ghost" :disabled="!!active" @click="planAction(run, 'cancel')">取消</button>
                    </div>
                  </div>
                </section>
                <p v-if="run.answer" class="answer">{{ run.prefix ? run.prefix + ' · ' : '' }}{{ run.answer }}</p>
                <div v-if="run.status === '运行中'" class="running" role="status">{{ chatMode ? '等待 AgentScope 回复…' : run.calls ? '正在请求银行挂牌价…' : '正在读取工作区…' }}</div>
                <section v-for="quote in run.bankQuotes ?? (run.quote ? [run.quote] : [])" :key="quote.baseCurrency + quote.rateType" class="result" aria-label="牌价卡">
                  <div class="result-top">
                    <div class="result-caption"><span>{{ currencies[quote.baseCurrency] }} / 人民币</span><span class="badge" :class="{ warn: quote.status === 'stale' }">{{ quote.status === 'stale' ? '上期报价' : (chatMode || apiMode ? '银行挂牌价' : '模拟挂牌') }}</span></div>
                    <div class="rate-row"><span>{{ labels[quote.rateType] }}</span><b>{{ quote.unit }} {{ quote.baseCurrency }} = {{ quote.price }} CNY</b></div>
                  </div>
                  <footer>{{ quote.source }} · 发布时间 {{ timestamp.format(new Date(quote.publishedAt)) }}（北京时间）</footer>
                </section>
                <button class="text-btn" @click="traceId = run.id; traceOpen = true">查看本次运行</button>
              </div>
            </div>
          </template>
        </div>
      </div>

      <footer class="chat-footer">
        <form class="composer" @submit.prevent="send">
          <label for="prompt" class="sr">请输入消息</label>
          <textarea id="prompt" ref="input" v-model="prompt" rows="2" maxlength="2000" placeholder="输入你的问题，例如：现在美元现汇卖出多少钱？" @keydown.enter="enter" />
          <div class="composer-tools">
            <select v-if="chatMode" class="bar-btn" aria-label="会话模型" :value="session.remoteModelId ?? 'balanced'"
              :disabled="!!active || !remoteModels.length"
              @change="selectRemoteModel(($event.target as HTMLSelectElement).value)">
              <option v-if="!remoteModels.length" value="balanced">后端模型 · AgentScope</option>
              <option v-for="model in remoteModels" :key="model.id" :value="model.id" :disabled="!model.hasKey || !model.name">
                {{ model.name || (model.id === 'balanced' ? '默认模型未配置' : '备用模型未配置') }}
              </option>
            </select>
            <select v-else v-model="session.model" class="bar-btn" aria-label="会话模型" :disabled="!!active" @change="invalidate">
              <option v-for="model in workspace.models" :key="model.id" :value="model.id">{{ model.name }}</option>
            </select>
            <select v-if="chatMode" :value="session.remoteSkillId ?? ''" class="bar-btn" aria-label="Skill 选用方式"
              :disabled="!!active || !workspaceSettings?.skill?.enabled"
              @change="session.remoteSkillId = ($event.target as HTMLSelectElement).value || undefined">
              <option value="">{{ workspaceSettings?.skill?.enabled ? '不选用 Skill' : '无可用 Skill' }}</option>
              <option v-if="workspaceSettings?.skill?.enabled" :value="workspaceSettings.skill.id">指定 {{ workspaceSettings.skill.name }}</option>
            </select>
            <select v-else v-model="session.manualSkill" class="bar-btn" aria-label="Skill 选用方式" :disabled="!!active || !workspace.skill.enabled" @change="invalidate">
              <option :value="false">{{ workspace.skill.enabled ? 'Skills 自动' : '无可用 Skill' }}</option>
              <option v-if="workspace.skill.enabled" :value="true">指定 {{ workspace.skill.name }}</option>
            </select>
            <button v-if="!chatMode" class="bar-btn" type="button" :aria-pressed="session.plan" :disabled="!!active" @click="invalidate(); session.plan = !session.plan"><Icon name="plan" />计划模式</button>
            <button class="send" type="submit" :aria-label="active ? '停止生成' : '发送消息'" :disabled="!active && !prompt.trim()"><Icon :name="active ? 'stop' : 'send'" /></button>
          </div>
        </form>
        <div class="footer-note">{{ chatMode ? '当前对话使用后端配置的模型' : apiMode ? '实际成交价以银行交易系统为准' : '模拟牌价仅用于展示查询流程' }}</div>
      </footer>
    </main>

    <aside id="trace" class="trace" aria-label="运行追踪">
      <div class="trace-head"><div><small>RUN INSPECTOR</small><h2>运行追踪</h2></div><button class="ghost tiny" aria-label="关闭运行追踪" @click="traceOpen = false"><Icon name="close" /></button></div>
      <div class="trace-inner">
        <div class="metrics">
          <div class="metric"><b>{{ trace?.calls ?? 0 }}</b><small>{{ chatMode || apiMode ? '接口调用' : '模拟调用' }} · 本轮</small></div>
          <div class="metric"><b>{{ usage.toLocaleString('zh-CN') }}</b><small>上下文用量 · 模拟</small></div>
        </div>
        <div class="meter" aria-hidden="true"><i :style="{ width: Math.min(100, usage / 32) + '%' }"></i></div>
        <div v-if="session.summary" class="trace-summary">当前上下文摘要 · {{ session.summary }}</div>
        <div class="section-label">{{ trace ? '执行事件 · ' + trace.status : '还没有运行记录' }}</div>
        <div v-for="(event, index) in trace?.events ?? suggestions" :key="index" class="event">
          <b>{{ event.title }}</b><small>{{ event.body }}</small>
          <details v-if="'data' in event"><summary>查看数据</summary><pre>{{ JSON.stringify(event.data, null, 2) }}</pre></details>
        </div>
        <div class="card-actions" style="margin-top: 16px">
          <button class="ghost" :disabled="!!active" @click="config?.open('context')">查看上下文</button>
          <button class="ghost" :disabled="!!active" @click="config?.open('review')">回放评测</button>
        </div>
      </div>
    </aside>
  </div>
  <ConfigPanel ref="config" :workspace="workspace" :session="session" :compact="compact" :chat-mode="chatMode" :settings="workspaceSettings" :settings-error="settingsError" @settings="updateSettings" :remote-models="remoteModels" :models-error="modelsError" @model="selectRemoteModel" @model-saved="updateModel"
    @workspace="chooseWorkspace" @session="chooseSession" @new-session="createSession" @changed="invalidate" />
</template>
