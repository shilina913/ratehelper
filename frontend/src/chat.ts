import type { Workspace } from './lab'
import type { Query, Quote } from './agent'

interface ChatReply {
  answer: string
  model: string
  modelId: string
  document?: string
  skill?: { id: string; name: string }
  prefix?: string
  lookups: { query: Query; status: string; quote: Quote | null; requested: boolean }[]
}

export async function sendChat(workspace: Workspace, sessionId: number, message: string, signal: AbortSignal, skillId?: string, modelId?: string): Promise<ChatReply> {
  const response = await fetch('/api/chat', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', 'X-RateHelper': 'workspace' },
    signal,
    body: JSON.stringify({
      workspaceId: workspace.id,
      path: workspace.path,
      sessionId,
      message,
      skillId,
      modelId,
      instructions: workspace.path ? undefined : workspace.instructions,
    }),
  })
  const data = await response.json().catch(() => null)
  if (!response.ok || typeof data?.answer !== 'string')
    throw new Error(data?.message || '后端对话服务不可用，请检查 Spring Boot。')
  return data
}
