export const currencies = { USD: '美元', EUR: '欧元', JPY: '日元', HKD: '港币' }
export const labels = { SPOT_BUY: '现汇买入', SPOT_SELL: '现汇卖出', CASH_BUY: '现钞买入', CASH_SELL: '现钞卖出' }
export type Currency = keyof typeof currencies
type Form = 'SPOT' | 'CASH'
type Direction = 'BUY' | 'SELL'
export type RateType = keyof typeof labels
export type Fixture = 'ok' | 'stale' | 'missing' | 'timeout'
export interface Conditions { currency?: Currency; form?: Form; direction?: Direction }
export interface Query { baseCurrency: Currency; quoteCurrency: 'CNY'; rateType: RateType }
export interface Quote extends Query { price: string; unit: number; publishedAt: string; source: string; status: 'ok' | 'stale' }
export interface RunEvent { title: string; body: string; data?: unknown }

export function interpret(text: string, previous: Conditions): { conditions?: Conditions; answer?: string } {
  if (/其他银行|别的银行|昨天|昨日|历史|去年|上周|英镑|澳元|加元|韩元|兑美元|兑欧元|兑日元|兑港币/i.test(text)) {
    return { answer: '当前只查询本行美元、欧元、日元和港币兑人民币的最新挂牌价。' }
  }
  if (/下单|转账|直接.*(?:换|兑换)/.test(text)) {
    return { answer: '助手可以查询挂牌价，实际换汇请通过银行交易系统办理。' }
  }
  const currency = (Object.entries({ USD: /美元|美金|usd/i, EUR: /欧元|eur/i, JPY: /日元|日圆|jpy/i, HKD: /港币|港元|hkd/i })
    .find(([, pattern]) => pattern.test(text))?.[0]) as Currency | undefined
  const form = /现汇/.test(text) ? 'SPOT' : /现钞|现金|钞票/.test(text) ? 'CASH' : undefined
  const direction = /买入/.test(text) ? 'BUY' : /卖出/.test(text) ? 'SELL'
    : /买.*(?:美元|欧元|日元|港币)|想买/.test(text) ? 'SELL'
    : /想卖|手上有.*换.*人民币/.test(text) ? 'BUY' : undefined
  if (!(currency || form || direction || /汇率|挂牌|什么价|多少钱|再查|重查|报价/.test(text))) {
    return { answer: '我可以帮你查本行外币挂牌价，例如「现在美元现汇卖出多少钱？」。' }
  }
  return { conditions: {
    currency: currency ?? previous.currency,
    form: form ?? previous.form,
    direction: direction ?? previous.direction,
  } }
}

export function toQuery(conditions: Conditions): Query | undefined {
  const { currency, form, direction } = conditions
  if (currency && form && direction) {
    return { baseCurrency: currency, quoteCurrency: 'CNY', rateType: `${form}_${direction}` }
  }
}

export function clarification(conditions: Conditions) {
  const missing = []
  if (!conditions.currency) missing.push('哪种外币')
  if (!conditions.form) missing.push('现汇还是现钞')
  if (!conditions.direction) missing.push('银行买入还是卖出')
  return `请补充${missing.join('、')}？`
}

const prices = {
  USD: ['704.30', '708.26', '699.85', '710.40'],
  EUR: ['754.20', '760.60', '748.15', '765.20'],
  JPY: ['4.61', '4.68', '4.51', '4.72'],
  HKD: ['90.49', '91.20', '89.90', '91.60'],
}
const stalePublishedAt = new Date(Date.now() - 3600000).toISOString()

export function delay(ms: number, signal: AbortSignal) {
  return new Promise<void>((resolve, reject) => {
    if (signal.aborted) return reject(signal.reason)
    const timer = window.setTimeout(() => {
      signal.removeEventListener('abort', cancel)
      resolve()
    }, ms)
    function cancel() {
      window.clearTimeout(timer)
      reject(signal.reason)
    }
    signal.addEventListener('abort', cancel, { once: true })
  })
}

export async function demoQuote(query: Query, fixture: Fixture, timeout: number, signal: AbortSignal):
  Promise<Quote | { status: 'missing' | 'timeout' }> {
  await delay(Math.min(700, timeout), signal)
  if (timeout < 700 || fixture === 'timeout') return { status: 'timeout' }
  if (fixture === 'missing') return { status: 'missing' }
  return {
    ...query,
    status: fixture,
    price: prices[query.baseCurrency][Object.keys(labels).indexOf(query.rateType)]!,
    unit: 100,
    publishedAt: fixture === 'stale' ? stalePublishedAt : new Date().toISOString(),
    source: '教学银行挂牌价服务',
  }
}

// Spring Boot can expose the read-only quote contract under the Vite /api proxy.
export async function requestQuote(query: Query, signal: AbortSignal): ReturnType<typeof demoQuote> {
  const params = new URLSearchParams({ ...query })
  const response = await fetch('/api/quotes?' + params, { signal })
  if (!response.ok) throw new Error('银行接口暂时无法查询。')
  const data = await response.json()
  if (data?.status === 'missing' || data?.status === 'timeout') return { status: data.status }
  if (!['ok', 'stale'].includes(data?.status) || data.baseCurrency !== query.baseCurrency ||
      data.quoteCurrency !== query.quoteCurrency || data.rateType !== query.rateType ||
      typeof data.price !== 'string' || !/^\d+(\.\d+)?$/.test(data.price) ||
      !Number.isInteger(data.unit) || data.unit <= 0 || typeof data.source !== 'string' ||
      !data.source.trim() || typeof data.publishedAt !== 'string' || !Number.isFinite(Date.parse(data.publishedAt))) {
    throw new Error('报价响应校验失败。')
  }
  return data
}
