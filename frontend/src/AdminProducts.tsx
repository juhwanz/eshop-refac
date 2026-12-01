import { useCallback, useEffect, useRef, useState } from 'react'
import type { FormEvent } from 'react'
import { api, errorMessage } from './api'
import type { Product } from './api'
import { Catalog } from './Catalog'
import { Feedback, Stock, useResource, won } from './ui'

const maxProductAmount = 2_147_483_647

export function AdminProducts({ token, updates, version, onChange }: {
  token: string
  updates: Record<number, Product>
  version: number
  onChange: () => void
}) {
  const [selected, setSelected] = useState<number | null>(null)
  const editor = useRef<HTMLElement>(null)
  const revealEditor = useRef(false)

  useEffect(() => {
    if (revealEditor.current) {
      revealEditor.current = false
      editor.current?.scrollIntoView({ block: 'nearest' })
    }
  }, [selected])

  function selectProduct(id: number) {
    if (id === selected) {
      editor.current?.scrollIntoView({ block: 'nearest' })
      return
    }
    revealEditor.current = true
    setSelected(id)
  }

  return <div className="layout">
    <Catalog selected={selected} onSelect={selectProduct} updates={updates} version={version} />
    <section className="panel admin-editor" ref={editor} aria-labelledby="product-editor-title">
      <div className="section-heading">
        <h2 id="product-editor-title">{selected === null ? '상품 등록' : '가격 수정'}</h2>
        {selected !== null && <button className="button secondary" onClick={() => setSelected(null)}>새 상품 등록</button>}
      </div>
      {selected === null ? <RegisterProduct token={token} onChange={onChange} />
        : <EditProduct key={selected} id={selected} token={token} onChange={onChange} />}
    </section>
  </div>
}

function RegisterProduct({ token, onChange }: { token: string; onChange: () => void }) {
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [notice, setNotice] = useState('')

  async function register(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (busy) return
    const form = event.currentTarget
    const fields = new FormData(form)
    const name = String(fields.get('name')).trim()
    setNotice('')
    if (!name) {
      setError('상품명을 입력해 주세요.')
      return
    }
    setError('')
    setBusy(true)
    try {
      const id = await api.registerProduct({
        name,
        price: Number(fields.get('price')),
        stockQuantity: Number(fields.get('stockQuantity')),
      }, token)
      form.reset()
      onChange()
      setNotice(name + ' 상품을 등록했어요. 상품 번호 #' + id)
    } catch (failure) {
      setError(errorMessage(failure))
    } finally {
      setBusy(false)
    }
  }

  return <form className="stack" onSubmit={register}>
    <fieldset className="stack form-fields" disabled={busy}>
      <label>상품명<input required name="name" maxLength={255} /></label>
      <label>판매 가격 (원)<input required name="price" type="number" min={100} max={maxProductAmount} /></label>
      <label>초기 재고 (개)<input required name="stockQuantity" type="number" min={1} max={maxProductAmount} /></label>
      <button className="button primary">{busy ? '등록 중…' : '상품 등록'}</button>
    </fieldset>
    {error && <Feedback error={error} />}
    {notice && <p className="notice" role="status">{notice}</p>}
  </form>
}

function EditProduct({ id, token, onChange }: { id: number; token: string; onChange: () => void }) {
  const load = useCallback((signal: AbortSignal) => api.product(id, signal), [id])
  const product = useResource(load)

  if (product.loading) return <p className="muted" role="status">상품을 불러오는 중…</p>
  if (product.error) return <Feedback error={product.error} onRetry={product.refresh} />
  if (product.data) return <PriceForm product={product.data} token={token} onChange={onChange} />
}

function PriceForm({ product, token, onChange }: {
  product: Product
  token: string
  onChange: () => void
}) {
  const [saved, setSaved] = useState(product)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [notice, setNotice] = useState('')

  async function save(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (busy) return
    const fields = new FormData(event.currentTarget)
    setError('')
    setNotice('')
    setBusy(true)
    try {
      const updated = await api.updateProductPrice(saved.id, Number(fields.get('price')), token)
      setSaved(updated)
      onChange()
      setNotice('가격을 ' + won(updated.price) + '으로 변경했어요.')
    } catch (failure) {
      setError(errorMessage(failure))
    } finally {
      setBusy(false)
    }
  }

  return <form className="stack" onSubmit={save}>
    <div className="detail-product admin-selection">
      <div>
        <h3>{saved.name}</h3>
        <p className="muted">현재 가격 {won(saved.price)}</p>
      </div>
      <Stock count={saved.stockQuantity} />
    </div>
    <fieldset className="stack form-fields" disabled={busy}>
      <label>새 가격 (원)<input required name="price" type="number" min={100} max={maxProductAmount}
        key={saved.price} defaultValue={saved.price} /></label>
      <button className="button primary">{busy ? '저장 중…' : '가격 저장'}</button>
    </fieldset>
    {error && <Feedback error={error} />}
    {notice && <p className="notice" role="status">{notice}</p>}
  </form>
}
