import type { Workspace } from './lab'

export interface ModelInfo {
  id: string
  url: string
  name: string
  hasKey: boolean
}

interface ModelDraft {
  url: string
  name: string
  apiKey: string
}

async function request<T>(workspace: Workspace, route = '', method = 'GET', draft?: ModelDraft): Promise<T> {
  const params = workspace.path ? '?' + new URLSearchParams({ path: workspace.path }) : ''
  const response = await fetch('/api/workspaces/' + encodeURIComponent(workspace.id) + '/models' + route + params, {
    method,
    cache: 'no-store',
    headers: { 'X-RateHelper': 'workspace', 'Content-Type': 'application/json' },
    body: draft ? JSON.stringify(draft) : undefined,
  })
  const result = await response.json().catch(() => null)
  if (!response.ok || !result) throw new Error(result?.message || '模型配置服务不可用。')
  return result
}

export const loadModels = (workspace: Workspace) => request<ModelInfo[]>(workspace)
export const saveModelConfig = (workspace: Workspace, slot: string, draft: ModelDraft) =>
  request<ModelInfo>(workspace, '/' + encodeURIComponent(slot), 'PUT', draft)
export const testModelConnection = (workspace: Workspace, slot: string, draft: ModelDraft) =>
  request<{ message: string }>(workspace, '/' + encodeURIComponent(slot) + '/test', 'POST', draft)
