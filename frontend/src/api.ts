export interface Product {
  id: number
  name: string
  price: number
  stockQuantity: number
}

export interface Slice<T> {
  content: T[]
  last: boolean
}

export interface QueueState {
  status: 'NOT_REGISTERED' | 'WAITING' | 'ACTIVE'
  rank: number | null
}

export interface Order {
  orderId: number
  orderStatus: 'ORDER' | 'CANCEL'
  orderDate: string
  orderItems: { productName: string; count: number; orderPrice: number }[]
}

export interface OrderRequest {
  productId: number
  count: number
  key: string
}

interface Credentials {
  email: string
  password: string
}

export class ApiError extends Error {
  constructor(message: string, readonly status: number, readonly code?: string) {
    super(message)
  }
}

async function request<T>(path: string, options: {
  method?: string
  token?: string
  body?: unknown
  key?: string
  signal?: AbortSignal
} = {}): Promise<T> {
  const { method = 'GET', token, body, key, signal } = options
  const headers = new Headers({ Accept: 'application/json' })
  if (token) headers.set('Authorization', 'Bearer ' + token)
  if (body !== undefined) headers.set('Content-Type', 'application/json')
  if (key) headers.set('Idempotency-Key', key)

  let response: Response
  try {
    response = await fetch('/api' + path, {
      method, headers, signal,
      credentials: 'omit',
      body: body === undefined ? undefined : JSON.stringify(body),
    })
  } catch (error) {
    if (signal?.aborted) throw error
    throw new Error('서버에 연결할 수 없습니다. 잠시 후 다시 시도해 주세요.')
  }
  const payload = await response.json().catch(() => null)
  if (!response.ok) {
    const fallback = response.status >= 500
      ? 'API 서버에 연결할 수 없거나 서버에서 오류가 발생했습니다.'
      : '요청을 처리하지 못했습니다.'
    throw new ApiError(payload?.message || fallback, response.status, payload?.code)
  }
  if (!payload || !('data' in payload)) throw new Error('API 응답 형식을 확인해 주세요.')
  return payload.data
}

export const api = {
  products(name: string, cursor?: number, signal?: AbortSignal) {
    const params = new URLSearchParams({ size: '6' })
    if (name) params.set('name', name)
    if (cursor !== undefined) params.set('lastProductId', String(cursor))
    return request<Slice<Product>>('/products/search/no-offset?' + params, { signal })
  },
  product(id: number, signal?: AbortSignal) {
    return request<Product>('/products/' + id, { signal })
  },
  registerProduct(body: Omit<Product, 'id'>, token: string) {
    return request<number>('/products', { method: 'POST', body, token })
  },
  updateProductPrice(id: number, newPrice: number, token: string) {
    return request<Product>('/products/' + id + '/price', {
      method: 'PATCH', body: { newPrice }, token,
    })
  },
  signup(body: Credentials & { username: string }) {
    return request<null>('/users/signup', { method: 'POST', body })
  },
  login(body: Credentials) {
    return request<{ accessToken: string }>('/users/login', { method: 'POST', body })
  },
  logout(token: string) {
    return request<null>('/users/logout', { method: 'POST', token })
  },
  queue(id: number, token: string, signal?: AbortSignal) {
    return request<QueueState>('/products/' + id + '/queue', { token, signal })
  },
  joinQueue(id: number, token: string, signal?: AbortSignal) {
    return request<QueueState>('/products/' + id + '/queue', { method: 'POST', token, signal })
  },
  order({ productId, count, key }: OrderRequest, token: string) {
    return request<{ orderId: number }>('/orders', {
      method: 'POST', token, body: { productId, count }, key,
    })
  },
  orders(page: number, token: string, signal?: AbortSignal) {
    return request<Slice<Order>>('/orders?page=' + page, { token, signal })
  },
  cancel(id: number, token: string) {
    return request<null>('/orders/' + id + '/cancel', { method: 'PATCH', token })
  },
}

export function errorMessage(error: unknown) {
  if (error instanceof ApiError && error.status === 401) {
    return error.message + ' 로그인 상태를 확인해 주세요.'
  }
  return error instanceof Error ? error.message : '요청 중 오류가 발생했습니다.'
}
