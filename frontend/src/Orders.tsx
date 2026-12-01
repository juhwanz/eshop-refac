import { useCallback, useState } from 'react'
import { api, errorMessage } from './api'
import { Feedback, Icon, useResource, won } from './ui'

const orderDate = new Intl.DateTimeFormat('ko-KR', { dateStyle: 'medium', timeStyle: 'short' })

export function Orders({ token, onCancel }: { token: string; onCancel: (orderId: number) => void }) {
  const [page, setPage] = useState(0)
  return <OrderPage key={page} {...{ token, onCancel, page, setPage }} />
}

function OrderPage({ token, onCancel, page, setPage }: {
  token: string
  onCancel: (orderId: number) => void
  page: number
  setPage: (page: number) => void
}) {
  const load = useCallback((signal: AbortSignal) => api.orders(page, token, signal), [page, token])
  const orders = useResource(load)
  const [cancelled, setCancelled] = useState<number[]>([])
  const [cancelling, setCancelling] = useState<number | null>(null)
  const [error, setError] = useState('')

  async function cancel(orderId: number) {
    if (cancelling !== null || !window.confirm('이 주문을 취소할까요?')) return
    setError('')
    setCancelling(orderId)
    try {
      await api.cancel(orderId, token)
      setCancelled((previous) => [...previous, orderId])
      onCancel(orderId)
      orders.refresh()
    } catch (failure) {
      setError(errorMessage(failure))
    } finally {
      setCancelling(null)
    }
  }

  return <section className="orders" aria-labelledby="orders-title">
    <div className="section-heading"><h2 id="orders-title">내 주문</h2></div>
    {orders.error && <Feedback error={orders.error} onRetry={orders.refresh} />}
    {error && <Feedback error={error} />}
    {orders.loading && <p role="status" className="muted">주문 내역을 불러오는 중…</p>}
    {orders.data?.content.length === 0 && <p className="empty">아직 주문 내역이 없어요.</p>}
    <ul className="order-list">
      {orders.data?.content.map((order) => {
        const isCancelled = order.orderStatus === 'CANCEL' || cancelled.includes(order.orderId)
        const date = new Date(order.orderDate)
        return <li className="panel order-card" key={order.orderId}>
          <div className="section-heading">
            <div className="order-ref"><Icon name="receipt" /><h3>주문 #{order.orderId}</h3></div>
            <span className={'pill ' + (isCancelled ? '' : 'positive')}>{isCancelled ? '취소 완료' : '주문 완료'}</span>
          </div>
          <time className="muted small" dateTime={order.orderDate}>{Number.isNaN(date.getTime()) ? order.orderDate : orderDate.format(date)}</time>
          <ul className="order-items">
            {order.orderItems.map((item, index) => <li key={index}>
              <span>{item.productName} · {item.count}개</span><strong>{won(item.orderPrice * item.count)}</strong>
            </li>)}
          </ul>
          {!isCancelled && <button className="button danger" disabled={cancelling !== null}
            onClick={() => void cancel(order.orderId)}>{cancelling === order.orderId ? '취소 중…' : '주문 취소'}</button>}
        </li>
      })}
    </ul>
    {orders.data && (page > 0 || !orders.data.last) && <nav className="pagination" aria-label="주문 페이지">
      <button className="button secondary" disabled={page === 0 || cancelling !== null} onClick={() => setPage(page - 1)}>이전</button>
      <span>{page + 1} 페이지</span>
      <button className="button secondary" disabled={orders.data.last || cancelling !== null} onClick={() => setPage(page + 1)}>다음</button>
    </nav>}
  </section>
}
