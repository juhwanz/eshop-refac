import { useCallback, useEffect, useState } from 'react'
import type { FormEvent } from 'react'
import { api, errorMessage } from './api'
import type { OrderRequest, Product, QueueState } from './api'
import { Feedback, Icon, Stock, useResource, won } from './ui'

export interface CheckoutAttempt extends OrderRequest {
  orderId?: number
  replayedOrderId?: number
  cancelled?: boolean
}

function useQueue(productId: number, token: string | undefined) {
  const [state, setState] = useState<QueueState>()
  const [error, setError] = useState('')
  const [version, setVersion] = useState(0)

  useEffect(() => {
    if (!token) return
    const controller = new AbortController()
    let timer: number

    async function poll(accessToken: string) {
      try {
        const value = await api.queue(productId, accessToken, controller.signal)
        if (controller.signal.aborted) return
        setState(value)
        setError('')
        if (value.status !== 'NOT_REGISTERED') {
          timer = window.setTimeout(() => void poll(accessToken), 1200)
        }
      } catch (failure) {
        if (!controller.signal.aborted) {
          setState(undefined)
          setError(errorMessage(failure))
        }
      }
    }

    void poll(token)
    return () => {
      controller.abort()
      window.clearTimeout(timer)
    }
  }, [productId, token, version])

  return { state, error, refresh: (registered?: QueueState) => {
    if (registered) setState(registered)
    setError('')
    setVersion((value) => value + 1)
  } }
}

export function Checkout({ productId, token, attempt, onAttempt, onProduct, onLogin, onClose }: {
  productId: number
  token?: string
  attempt?: CheckoutAttempt
  onAttempt: (attempt: CheckoutAttempt | null, expectedKey?: string) => void
  onProduct: (product: Product) => void
  onLogin: () => void
  onClose: () => void
}) {
  const load = useCallback((signal: AbortSignal) => api.product(productId, signal), [productId])
  const product = useResource(load)
  const queue = useQueue(productId, token)
  const [quantity, setQuantity] = useState('1')
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')

  useEffect(() => {
    if (product.data) onProduct(product.data)
  }, [product.data, onProduct])

  async function action(run: () => Promise<void>) {
    setError('')
    setBusy(true)
    try {
      await run()
    } catch (failure) {
      setError(errorMessage(failure))
    } finally {
      setBusy(false)
    }
  }

  async function submitOrder(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (!token || !product.data || busy || (!attempt && queue.state?.status !== 'ACTIVE')) return
    const request = attempt ?? { productId, count: Number(quantity), key: crypto.randomUUID() }
    if (!attempt && (!Number.isInteger(request.count) || request.count < 1 || request.count > product.data.stockQuantity)) return
    onAttempt(request)
    await action(async () => {
      try {
        const { orderId } = await api.order(request, token)
        onAttempt({ ...request, orderId }, request.key)
      } finally {
        product.refresh()
        queue.refresh()
      }
    })
  }

  function replayOrder() {
    if (!token || !attempt?.orderId) return
    void action(async () => {
      const { orderId } = await api.order(attempt, token)
      onAttempt({ ...attempt, replayedOrderId: orderId }, attempt.key)
      product.refresh()
    })
  }

  function cancelOrder() {
    if (!token || !attempt?.orderId || !window.confirm('이 주문을 취소할까요?')) return
    const orderId = attempt.orderId
    void action(async () => {
      await api.cancel(orderId, token)
      onAttempt({ ...attempt, cancelled: true }, attempt.key)
      product.refresh()
    })
  }

  const queueState = queue.state
  const loginNeeded = !token
  const prompt = loginNeeded ? '로그인이 필요해요' : queue.error ? '상태를 불러오지 못했어요'
    : queueState?.status === 'ACTIVE' ? '지금 주문할 수 있어요'
    : queueState?.status === 'WAITING' ? '입장 대기 중'
    : queueState ? '대기열에 입장해 주세요' : '대기열 확인 중…'

  return <section className="panel checkout" aria-labelledby="product-title">
    <div className="section-heading">
      <h2 id="product-title">상품 상세</h2>
      <button className="icon-button" aria-label="상품 상세 닫기" onClick={onClose} disabled={busy}><Icon name="close" /></button>
    </div>
    {product.error && <Feedback error={product.error} onRetry={product.refresh} />}
    {!product.data && !product.error && <p role="status" className="muted">상품을 불러오는 중…</p>}
    {product.data && <>
      <div className="detail-product">
        <span className="product-icon"><Icon name="box" size={29} /></span>
        <div><h3>{product.data.name}</h3><strong>{won(product.data.price)}</strong></div>
        <Stock count={product.data.stockQuantity} />
      </div>
      {attempt?.orderId ? <div className="receipt stack">
        <div className="queue-label"><Icon name="check" /><h3>{attempt.cancelled ? '주문 취소 완료' : '주문이 완료됐어요'}</h3></div>
        <p>주문 번호 <strong>#{attempt.orderId}</strong> · 수량 {attempt.count}개</p>
        {attempt.replayedOrderId !== undefined && <p role="status" className="notice">
          {attempt.replayedOrderId === attempt.orderId ? '같은 주문 번호가 반환됐어요.' : '다른 주문 번호가 반환됐어요.'}
          {' '}#{attempt.replayedOrderId}
        </p>}
        <button className="button secondary" disabled={busy} onClick={replayOrder}>같은 요청 다시 보내기</button>
        {!attempt.cancelled && <button className="button danger" disabled={busy} onClick={cancelOrder}>이 주문 취소</button>}
        <button className="text-button" disabled={busy} onClick={() => {
          onAttempt(null)
          setError('')
          setQuantity('1')
          queue.refresh()
        }}>새 주문 시작</button>
      </div> : <>
        <div className="queue-box" data-state={queueState?.status}>
          <div className="queue-label"><Icon name={queueState?.status === 'ACTIVE' ? 'check' : 'clock'} /><h3>상품 대기열</h3></div>
          <p role="status">{prompt}
            {queueState?.status === 'WAITING' && queueState.rank !== null && <> · 내 순번 <strong>{queueState.rank}번</strong></>}
          </p>
          {queue.error && <Feedback error={queue.error} onRetry={() => queue.refresh()} />}
          {loginNeeded && <button className="button secondary" onClick={onLogin}>로그인하기</button>}
          {token && queueState?.status === 'NOT_REGISTERED' && <button className="button secondary"
            disabled={busy || (!attempt && product.data.stockQuantity === 0)} onClick={() => void action(async () => {
              queue.refresh(await api.joinQueue(productId, token))
            })}>대기열 입장</button>}
          <details className="backend-note">
            <summary>상품마다 대기열이 따로 있어요</summary>
            <p>상품 A의 입장 권한을 사용하거나 제거해도 상품 B의 입장 권한은 유지돼요.</p>
            <a href="https://github.com/juhwanz/eshop-refac/blob/855c5e50a85cac337d51dd7e72acf5b390195721/src/test/java/com/project/eshop_refact/integration/WaitingQueueIntegrationTest.java#L41"
              target="_blank" rel="noreferrer">대기열 격리 테스트 코드<span className="demo-sr-only"> (새 탭)</span></a>
          </details>
        </div>
        {token && <form className="stack checkout-form" onSubmit={submitOrder}>
          {attempt ? <p className="muted small">앞서 전송한 {attempt.count}개 주문을 같은 키로 다시 확인할 수 있어요.</p>
            : <label>수량<input type="number" min={1} max={product.data.stockQuantity} value={quantity} required
              disabled={busy || product.data.stockQuantity === 0}
              onChange={(event) => setQuantity(event.target.value)} /></label>}
          <button className="button primary" disabled={
            busy || product.loading || (!attempt && (queueState?.status !== 'ACTIVE' || product.data.stockQuantity === 0))
          }>{busy ? '처리 중…' : attempt ? '같은 주문 다시 확인' : '주문하기'}</button>
        </form>}
      </>}
    </>}
    {error && <Feedback error={error} />}
  </section>
}
