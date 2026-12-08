import { lab, newWorkspace, type Workspace } from './lab'

export interface Directory {
  path: string
  id: string
  instructions: string
  documents: Record<string, string>
}

async function request<T>(url: string, options: RequestInit = {}): Promise<T> {
  const response = await fetch('/api/workspaces' + url, {
    ...options,
    cache: 'no-store',
    headers: { 'X-RateHelper': 'workspace', 'Content-Type': 'application/json' },
  })
  const data = await response.json().catch(() => null)
  if (!response.ok || !data) throw new Error(data?.message || '本机目录服务不可用，请启动 Spring Boot。')
  return data
}

export const listDirectories = () => request<{ root: string; directories: string[] }>('')
export const openDirectory = (path: string) =>
  request<Directory>('/context?' + new URLSearchParams({ path }))
export const createDirectory = (path: string) =>
  request<Directory>('', { method: 'POST', body: JSON.stringify({ path }) })
export const saveInstructions = (path: string, instructions: string, previous: string) =>
  request<Directory>('', { method: 'PUT', body: JSON.stringify({ path, instructions, previous }) })

export function registerDirectory(entry: Directory) {
  const id = 'disk-' + entry.id
  let workspace = lab.workspaces.find(item => item.id === id)
  if (!workspace) {
    workspace = newWorkspace(id, '本机 · ' + entry.path, ++lab.next)
    lab.workspaces.push(workspace)
  }
  workspace.path = entry.path
  workspace.instructions = entry.instructions
  workspace.files = ['Agent.md', ...Object.keys(entry.documents)]
  workspace.loadedAt = Date.now()
  return id
}

export async function currentContext(workspace: Workspace) {
  if (!workspace.path) return { instructions: workspace.instructions, documents: workspace.documents ?? {} }
  const context = await openDirectory(workspace.path)
  if (workspace.id !== 'disk-' + context.id) throw new Error('目录位置已更改，请重新打开。')
  registerDirectory(context)
  return context
}

export async function readSnapshot(files: File[]) {
  if (!files.length || files.length > 500) throw new Error('请选择包含 1 至 500 个文件的目录。')
  const paths = files.map(file => file.webkitRelativePath.split('/').slice(1).join('/'))
  const nested = paths.filter(path => path.endsWith('/Agent.md')).map(path => path.slice(0, -8))
  const documents: Record<string, string> = {}
  let total = 0
  let instructions = ''
  for (const [index, file] of files.entries()) {
    const path = paths[index]!
    if (!/\.(md|txt)$/i.test(path) || path.split('/').some(part => part.startsWith('.'))
        || nested.some(prefix => path.startsWith(prefix))) continue
    if (file.size > 65536) throw new Error(path + ' 超过 64 KB。')
    if (path === 'Agent.md') instructions = await file.text()
    else {
      total += file.size
      if (total > 524288) throw new Error('文本资料合计超过 512 KB。')
      documents[path] = await file.text()
    }
  }
  if (!instructions.trim()) throw new Error('根目录需要一份非空的 Agent.md。')
  const name = files[0]!.webkitRelativePath.split('/')[0]
  let label = name
  let count = 1
  while (lab.workspaces.some(space => space.name === label)) label = name + '（' + ++count + '）'
  const workspace = newWorkspace('dir-' + ++lab.next, label, ++lab.next)
  return { ...workspace, instructions, documents, files: paths, loadedAt: Date.now() }
}
