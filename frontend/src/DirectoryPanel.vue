<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { lab, type Workspace } from './lab'
import { createDirectory, currentContext, listDirectories, openDirectory, readSnapshot, registerDirectory, saveInstructions } from './workspaces'

const props = defineProps<{ workspace: Workspace }>()
const emit = defineEmits<{ select: [id: string]; changed: [] }>()
const root = ref('')
const paths = ref<string[]>([])
const name = ref('')
const path = ref('')
const draft = ref('')
const previous = ref('')
const feedback = ref('')
const busy = ref(false)
let generation = 0

async function run(action: (valid: () => boolean) => Promise<void>) {
  const ticket = ++generation
  const valid = () => ticket === generation && props.workspace === workspace && mounted
  const workspace = props.workspace
  feedback.value = ''
  busy.value = true
  try {
    await action(valid)
  } catch (error) {
    if (valid()) feedback.value = error instanceof Error ? error.message : '读取工作区失败。'
  } finally {
    if (ticket === generation) busy.value = false
  }
}

function reload() {
  draft.value = previous.value = props.workspace.instructions
  run(async valid => {
    if (props.workspace.path) {
      const context = await currentContext(props.workspace)
      if (valid()) draft.value = previous.value = context.instructions
    }
    const result = await listDirectories()
    if (!valid()) return
    root.value = result.root
    paths.value = result.directories
    path.value = props.workspace.path ?? ''
  })
}

function connect(create: boolean) {
  run(async valid => {
    const entry = create ? await createDirectory(name.value.trim()) : await openDirectory(path.value)
    if (!valid()) return
    name.value = ''
    const id = registerDirectory(entry)
    if (props.workspace.id === id) reload()
    else emit('select', id)
  })
}

function save() {
  const workspace = props.workspace
  run(async valid => {
    if (workspace.path) {
      const entry = await saveInstructions(workspace.path, draft.value, previous.value)
      if (!valid()) return
      registerDirectory(entry)
    } else {
      if (!draft.value.trim() || new Blob([draft.value]).size > 65536) throw new Error('指令不能为空，最大 64 KB。')
      workspace.instructions = draft.value
    }
    previous.value = draft.value
    emit('changed')
    feedback.value = workspace.path ? '已写入 Agent.md。' : '已保存到当前浏览器。'
  })
}

function importFiles(event: Event) {
  const input = event.target as HTMLInputElement
  const files = Array.from(input.files ?? [])
  input.value = ''
  if (!files.length) return
  run(async valid => {
    const workspace = await readSnapshot(files)
    if (!valid()) return
    lab.workspaces.push(workspace)
    emit('select', workspace.id)
  })
}

let mounted = true
onBeforeUnmount(() => { mounted = false })
watch(() => props.workspace.id, reload)
onMounted(reload)
</script>

<template>
  <h3>工作目录</h3>
  <label class="field">当前工作区
    <select :value="workspace.id" :disabled="busy" @change="emit('select', ($event.target as HTMLSelectElement).value)">
      <option v-for="item in lab.workspaces" :key="item.id" :value="item.id">{{ item.name }}</option>
    </select>
  </label>
  <p v-if="root">本机根目录 · {{ root }}</p>
  <div class="fields">
    <label class="field">新工作区名称<input v-model="name" placeholder="例如：柜面练习" maxlength="80" /></label>
    <label class="field">已有目录<select v-model="path"><option value="">请选择目录</option>
      <option v-for="item in paths" :key="item">{{ item }}</option>
    </select></label>
  </div>
  <div class="card-actions">
    <button class="primary" :disabled="busy || !name.trim()" @click="connect(true)">新建工作区</button>
    <button class="ghost" :disabled="busy || !path" @click="connect(false)">打开已有目录</button>
    <button class="ghost" :disabled="busy" @click="reload">重新读取</button>
  </div>
  <p v-if="feedback" role="status" class="panel-feedback">{{ feedback }}</p>
  <label class="field">工作区指令（Agent.md）<textarea v-model="draft" :disabled="busy" rows="5" /></label>
  <div class="card-actions"><button class="primary" :disabled="busy || draft === previous" @click="save">保存指令</button></div>
  <p>{{ workspace.path ? '本机目录每轮重读，保存会写入磁盘。' : '此工作区的编辑保存在浏览器中。' }}演练规则示例：回复前缀：柜面参考</p>
  <details class="file-summary"><summary>资料清单（{{ workspace.files.length }}）</summary>
    <p v-if="workspace.loadedAt">读取于 {{ new Date(workspace.loadedAt).toLocaleString() }}</p>
    <pre>{{ workspace.files.join('\n') }}</pre>
  </details>
  <details class="file-summary"><summary>从其他目录导入只读快照</summary>
    <p>导入 Agent.md 及 Markdown、TXT 资料至浏览器。文件更新后请重新导入。单文件最大 64 KB，资料合计最大 512 KB。</p>
    <input type="file" webkitdirectory multiple :disabled="busy" @change="importFiles" />
  </details>
</template>
