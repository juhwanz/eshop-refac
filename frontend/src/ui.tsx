import { useEffect, useState } from 'react'
import type { ReactNode } from 'react'
import { errorMessage } from './api'

const currency = new Intl.NumberFormat('ko-KR')
export const won = (amount: number) => currency.format(amount) + '원'

export function Icon({ name, size = 20 }: {
  name: 'bag' | 'box' | 'search' | 'close' | 'clock' | 'check' | 'receipt'
  size?: number
}) {
  const paths: Record<typeof name, ReactNode> = {
    bag: <><path d="M4 8h16l1 13H3L4 8Z" /><path d="M8 9V6a4 4 0 1 1 8 0v3" /></>,
    box: <><path d="M12 3 3 8v8l9 5 9-5V8l-9-5Z" /><path d="m3 8 9 5 9-5m-9 5v8M7.5 5.5l9 5" /></>,
    search: <><circle cx="10.5" cy="10.5" r="6.5" /><path d="m16 16 4 4" /></>,
    close: <path d="m6 6 12 12M18 6 6 18" />,
    clock: <><circle cx="12" cy="12" r="9" /><path d="M12 7v5l3 2" /></>,
    check: <path d="m5 12 4 4L19 6" />,
    receipt: <><path d="M5 3h14v18l-3-2-4 2-4-2-3 2V3Z" /><path d="M8 8h8m-8 4h8" /></>,
  }
  return <svg width={size} height={size} viewBox="0 0 24 24" fill="none"
    stroke="currentColor" strokeWidth="1.6" strokeLinecap="round"
    strokeLinejoin="round" aria-hidden="true">{paths[name]}</svg>
}

export function Feedback({ error, onRetry }: { error: string; onRetry?: () => void }) {
  return <div className="feedback">
    <p role="alert">{error}</p>
    {onRetry && <button className="button secondary" onClick={onRetry}>다시 시도</button>}
  </div>
}

export function Stock({ count }: { count: number }) {
  return <span className={'pill ' + (count > 0 ? 'positive' : '')}>
    {count > 0 ? '재고 ' + count + '개' : '품절'}
  </span>
}

export function useResource<T>(load: (signal: AbortSignal) => Promise<T>) {
  const [data, setData] = useState<T>()
  const [error, setError] = useState('')
  const [loading, setLoading] = useState(true)
  const [version, setVersion] = useState(0)

  useEffect(() => {
    const controller = new AbortController()
    setLoading(true)
    setError('')
    load(controller.signal).then((value) => {
      if (!controller.signal.aborted) setData(value)
    }).catch((failure) => {
      if (!controller.signal.aborted) setError(errorMessage(failure))
    }).finally(() => {
      if (!controller.signal.aborted) setLoading(false)
    })
    return () => controller.abort()
  }, [load, version])

  return { data, error, loading, refresh: () => setVersion((value) => value + 1) }
}
