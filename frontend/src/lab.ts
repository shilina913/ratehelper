import { reactive } from 'vue'
import type { Conditions, Fixture, Query, Quote, RunEvent } from './agent'

export interface Run {
  id: number
  prefix?: string
  input: string
  status: string
  calls: number
  events: RunEvent[]
  answer?: string
  query?: Query
  quote?: Quote
  bankQuotes?: Quote[]
  planned?: boolean
}
export interface Session {
  id: number
  title: string
  runs: Run[]
  model: string
  remoteModelId?: string
  plan: boolean
  manualSkill: boolean
  remoteSkillId?: string
  conditions: Conditions
  usage: number
  summary: string
}
export interface Workspace {
  path?: string
  documents?: Record<string, string>
  loadedAt?: number
  id: string
  name: string
  files: string[]
  instructions: string
  sessions: Session[]
  selected: number
  skill: { name: string; content: string; enabled: boolean }
  plugin: { name: string; url: string; enabled: boolean; timeout: number; fixture: Fixture }
  models: { id: string; name: string; url: string; configured: boolean }[]
  autoCompact: boolean
}
export const storageKey = 'ratehelper-vue-v1'

export function newSession(id: number): Session {
  return { id, title: '新对话', runs: [], model: 'balanced', plan: false, manualSkill: false,
    conditions: {}, usage: 460, summary: '' }
}

export function newWorkspace(id: string, name: string, sessionId: number, demo = false): Workspace {
  return {
    id, name, files: ['Agent.md'],
    instructions: demo ? '回答本行挂牌价，先核对币种与牌价类型。保留银行单位、时间和来源。' : '当前工作区独立保留自己的会话和配置。',
    sessions: [newSession(sessionId)], selected: sessionId,
    skill: { name: demo ? '汇率问询规范' : '', content: '', enabled: demo },
    plugin: { name: '银行挂牌价', url: 'mock://demo/query', enabled: demo, timeout: 3000, fixture: 'ok' },
    models: [
      { id: 'balanced', name: 'test-balanced', url: 'mock://model', configured: true },
      { id: 'fast', name: 'test-fast', url: 'mock://model', configured: true },
    ],
    autoCompact: true,
  }
}

interface LabState { next: number; selected: string; workspaces: Workspace[] }

function load(): LabState {
  try {
    const saved = JSON.parse(localStorage.getItem(storageKey) ?? 'null') as LabState | null
    if (saved?.workspaces.some(space => space.id === saved.selected)) {
      for (const workspace of saved.workspaces) {
        for (const session of workspace.sessions) {
          for (const run of session.runs) {
            if (run.status === '运行中') run.status = '已中断'
            if (run.status === '待确认') run.status = '已失效'
          }
        }
      }
      return saved
    }
  } catch {
    // Start a fresh demonstration if local storage cannot be read.
  }
  return { next: 2, selected: 'fx', workspaces: [
    newWorkspace('fx', '汇率演练', 1, true), newWorkspace('empty', '空白练习', 2),
  ] }
}

export const lab = reactive(load())
