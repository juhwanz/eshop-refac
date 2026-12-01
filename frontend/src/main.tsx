import { StrictMode, useCallback, useEffect, useRef, useState } from 'react'
import { createRoot } from 'react-dom/client'
import { ApiError, api, errorMessage } from './api'
import type { Product } from './api'
import { Auth } from './Auth'
import type { Session } from './Auth'
import { AdminProducts } from './AdminProducts'
import { Catalog } from './Catalog'
import { Checkout } from './Checkout'
import type { CheckoutAttempt } from './Checkout'
import { Orders } from './Orders'
import { Feedback, Icon } from './ui'
import './styles.css'

type AttemptMap = Partial<Record<number, CheckoutAttempt>>
type StoreSession = Session & { attempts: AttemptMap }

const pageCopy = {
  catalog: { title: '스토어', description: '상품을 선택하고 대기열에 입장해 주문하세요.' },
  orders: { title: '주문 내역', description: '주문 상태를 확인하고 필요한 주문을 취소하세요.' },
  admin: { title: '상품 관리', description: '신규 상품을 등록하거나 목록에서 상품을 골라 가격을 수정하세요.' },
}

function App() {
  const [session, setSession] = useState<StoreSession | null>(null)
  const [authOpen, setAuthOpen] = useState(false)
  const [view, setView] = useState<keyof typeof pageCopy>('catalog')
  const [selected, setSelected] = useState<number | null>(null)
  const [updates, setUpdates] = useState<Record<number, Product>>({})
  const [catalogVersion, setCatalogVersion] = useState(0)
  const [logoutError, setLogoutError] = useState('')
  const [loggingOut, setLoggingOut] = useState(false)
  const side = useRef<HTMLElement>(null)
  const revealPanel = useRef(false)
  const admin = session?.canManageProducts ? session : null

  useEffect(() => {
    if (!revealPanel.current) return
    revealPanel.current = false
    side.current?.scrollIntoView({ behavior: 'instant', block: 'nearest' })
  }, [selected, authOpen, view])

  const updateProduct = useCallback((product: Product) => {
    setUpdates((previous) => ({ ...previous, [product.id]: product }))
  }, [])

  function selectProduct(id: number) {
    if (selected === id && !authOpen) {
      side.current?.scrollIntoView({ behavior: 'instant', block: 'nearest' })
      return
    }
    revealPanel.current = true
    setAuthOpen(false)
    setSelected(id)
  }

  function openAuth() {
    revealPanel.current = true
    setAuthOpen(true)
  }

  function updateAttempts(update: (attempts: AttemptMap) => AttemptMap) {
    const token = session?.token
    setSession((current) => current && current.token === token
      ? { ...current, attempts: update(current.attempts) }
      : current)
  }

  function refreshCatalog() {
    setUpdates({})
    setCatalogVersion((version) => version + 1)
  }

  function orderCancelled(orderId: number) {
    refreshCatalog()
    updateAttempts((attempts) => {
      const attempt = Object.values(attempts).find((item) => item?.orderId === orderId)
      return attempt ? { ...attempts, [attempt.productId]: { ...attempt, cancelled: true } } : attempts
    })
  }

  function clearSession() {
    setSession(null)
    setView((current) => current === 'admin' ? 'catalog' : current)
  }

  async function logout() {
    if (!session) return
    setLogoutError('')
    setLoggingOut(true)
    try {
      await api.logout(session.token)
      clearSession()
    } catch (failure) {
      if (failure instanceof ApiError && failure.status === 401) clearSession()
      else setLogoutError(errorMessage(failure))
    } finally {
      setLoggingOut(false)
    }
  }

  return <>
    <header className="site-header">
      <div className={admin ? 'header-inner has-admin' : 'header-inner'}>
        <button className="brand" onClick={() => setView('catalog')} aria-label="E-Shop 상품 목록">
          <span><Icon name="bag" size={21} /></span>E-Shop
        </button>
        <nav aria-label="주 메뉴" className="site-nav">
          <button className="nav-button" aria-current={view === 'catalog' ? 'page' : undefined} onClick={() => setView('catalog')}>스토어</button>
          <button className="nav-button" aria-current={view === 'orders' ? 'page' : undefined} onClick={() => setView('orders')}>내 주문</button>
          {admin && <button className="nav-button" aria-current={view === 'admin' ? 'page' : undefined} onClick={() => setView('admin')}>상품 관리</button>}
        </nav>
        <div className="header-account">
          {session ? <>
            <span className="account-email" title={session.email}>{session.email}</span>
            <button className="button secondary" disabled={loggingOut} onClick={() => void logout()}>{loggingOut ? '처리 중…' : '로그아웃'}</button>
          </> : <button className="button secondary" onClick={openAuth}>로그인</button>}
        </div>
      </div>
    </header>

    <main className="workspace">
      <div className="page-heading">
        <h1>{pageCopy[view].title}</h1>
        <p>{pageCopy[view].description}</p>
      </div>
      {logoutError && <Feedback error={logoutError} />}
      {view === 'admin' && admin && <AdminProducts token={admin.token}
        updates={updates} version={catalogVersion} onChange={refreshCatalog} />}
      <div className="layout" hidden={view === 'admin'}>
        <div hidden={view !== 'catalog'}>
          <Catalog selected={selected} onSelect={selectProduct} updates={updates} version={catalogVersion} />
        </div>
        {view === 'orders' && (session ? <Orders token={session.token} onCancel={orderCancelled} /> :
          <section className="panel stack">
            <h2>내 주문</h2><p className="muted">로그인하면 주문 내역을 확인할 수 있어요.</p>
            <button className="button primary" onClick={openAuth}>로그인하기</button>
          </section>)}
        <aside className="sidebar" ref={side} aria-label="상품 상세 및 계정">
          {authOpen ? <Auth onClose={() => setAuthOpen(false)} onLogin={(value) => {
            setSession({ ...value, attempts: {} })
            setAuthOpen(false)
          }} /> : view === 'catalog' && (selected !== null
            ? <Checkout key={selected + ':' + (session?.email ?? '')} productId={selected} token={session?.token}
                attempt={session?.attempts[selected]}
                onAttempt={(value, expectedKey) => updateAttempts((attempts) => {
                  const current = attempts[selected]
                  if (expectedKey && current?.key !== expectedKey) return attempts
                  const next = value && current?.key === value.key ? { ...current, ...value } : value
                  return { ...attempts, [selected]: next ?? undefined }
                })}
                onProduct={updateProduct} onLogin={openAuth} onClose={() => setSelected(null)} />
            : <div className="panel panel-placeholder">
                <span className="placeholder-icon"><Icon name="box" size={31} /></span>
                <h2>상품을 선택해 주세요</h2>
                <p>재고를 확인하고 상품별 대기열에 입장할 수 있어요.</p>
              </div>)}
        </aside>
      </div>
    </main>
  </>
}

createRoot(document.getElementById('root')!).render(<StrictMode><App /></StrictMode>)
