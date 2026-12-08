import type { Workspace } from './lab'

export interface InstalledSkill {
  id: string
  name: string
  description: string
  content: string
  enabled: boolean
}

export interface WorkspaceSettings {
  skill: InstalledSkill | null
  bankEnabled: boolean
}

async function request(workspace: Workspace, route = '', options: RequestInit = {}): Promise<WorkspaceSettings> {
  const params = workspace.path ? '?' + new URLSearchParams({ path: workspace.path }) : ''
  const response = await fetch('/api/workspaces/' + encodeURIComponent(workspace.id) + '/skills' + route + params, {
    ...options,
    cache: 'no-store',
    headers: { 'X-RateHelper': 'workspace', ...options.headers },
  })
  const data = await response.json().catch(() => null)
  if (response.status === 413) throw new Error('ZIP 最大支持 5 MB。')
  if (!response.ok || !data) throw new Error(data?.message || '无法读取或保存工作区配置。')
  return data
}

export const loadSettings = (workspace: Workspace) => request(workspace)

export function uploadRemoteSkill(workspace: Workspace, file: File) {
  const body = new FormData()
  body.append('file', file)
  return request(workspace, '', { method: 'POST', body })
}

export function setRemoteSetting(workspace: Workspace, enabled: boolean, skillId?: string) {
  return request(workspace, skillId ? '' : '/bank', {
    method: 'PUT',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ enabled, skillId }),
  })
}
