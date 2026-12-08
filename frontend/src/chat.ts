import type { Workspace } from './lab'

interface ChatReply {
  answer: string
  model: string
  document?: string
}

export async function sendChat(workspace: Workspace, sessionId: number, message: string, signal: AbortSignal): Promise<ChatReply> {
  const response = await fetch('/api/chat', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', 'X-RateHelper': 'workspace' },
    signal,
    body: JSON.stringify({
      workspaceId: workspace.id,
      path: workspace.path,
      sessionId,
      message,
      instructions: workspace.path ? undefined : workspace.instructions,
    }),
  })
  const data = await response.json().catch(() => null)
  if (!response.ok || typeof data?.answer !== 'string')
    throw new Error(data?.message || '后端对话服务不可用，请检查 Spring Boot。')
  return data
}
