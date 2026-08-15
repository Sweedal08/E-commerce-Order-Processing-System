import React, { useEffect, useState } from 'react'

const EMPTY_STATS = {
  products: 0, orders: 0, paid: 0, shipped: 0, delivered: 0, cancelled: 0,
  payments: 0, charges: 0, revenueCents: 0, emailsSent: 0,
  outboxTotal: 0, outboxPending: 0,
}

export default function App() {
  const [stats, setStats] = useState(EMPTY_STATS)
  const [products, setProducts] = useState([])
  const [orders, setOrders] = useState([])
  const [payments, setPayments] = useState([])
  const [events, setEvents] = useState([])
  const [outbox, setOutbox] = useState({ total: 0, pending: 0, rows: [] })
  const [failPublish, setFailPublish] = useState(false)
  const [failCharges, setFailCharges] = useState(false)
  const [form, setForm] = useState({ customerId: 'web', productId: 1, qty: 1 })
  const [payKey, setPayKey] = useState('web-key-')
  const [lastResult, setLastResult] = useState('')

  const load = () => {
    fetch('/api/stats').then((r) => r.json()).then(setStats).catch(() => {})
    fetch('/api/products').then((r) => r.json()).then(setProducts).catch(() => {})
    fetch('/api/orders').then((r) => r.json()).then(setOrders).catch(() => {})
    fetch('/api/payments').then((r) => r.json()).then(setPayments).catch(() => {})
    fetch('/api/events').then((r) => r.json()).then(setEvents).catch(() => {})
    fetch('/api/outbox').then((r) => r.json()).then(setOutbox).catch(() => {})
  }

  useEffect(() => {
    load()
    const t = setInterval(load, 2000)
    return () => clearInterval(t)
  }, [])

  const post = async (url, body) => {
    const res = await fetch(url, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(body || {}),
    })
    const data = await res.json()
    if (!res.ok) setLastResult(`ERROR ${res.status}: ${data.error || ''}`)
    else setLastResult(JSON.stringify(data).slice(0, 160))
    load()
  }

  const place = () =>
    post('/api/orders', { customerId: form.customerId, items: [{ productId: form.productId, qty: form.qty }] })

  const pay = (orderId) => post('/api/payments', { key: `${payKey}${orderId}`, orderId })

  const transition = (orderId, target) => post(`/api/orders/${orderId}/transition`, { target })

  const cancel = (orderId) => post(`/api/orders/${orderId}/cancel`, { reason: 'cancelled from dashboard' })

  const publishOutbox = () => post('/api/outbox/publish')

  const toggleFailPublish = async () => {
    const next = !failPublish
    setFailPublish(next)
    await post('/api/failpoints', { failPublish: next })
  }

  const toggleFailCharges = async () => {
    const next = !failCharges
    setFailCharges(next)
    await post('/api/failpoints', { failCharges: next })
  }

  const reset = () => { post('/api/reset'); setLastResult('state reset') }

  const money = (c) => `$${(c / 100).toFixed(2)}`

  const statusColumns = ['PLACED', 'PAYMENT_PENDING', 'PAID', 'SHIPPED', 'DELIVERED', 'CANCELLED']

  const cards = [
    ['Orders', stats.orders, null],
    ['Paid', stats.paid, null],
    ['Delivered', stats.delivered, null],
    ['Cancelled', stats.cancelled, null],
    ['Charges', stats.charges, stats.payments !== stats.charges ? 'payments: ' + stats.payments : 'idempotent ✓'],
    ['Revenue', money(stats.revenueCents), null],
    ['Emails', stats.emailsSent, null],
    ['Outbox pending', stats.outboxPending, `total ${stats.outboxTotal}`],
  ]

  return (
    <>
      <header>
        <h1><span className="dot">●</span> E-commerce Order Processing</h1>
        <span style={{ color: '#8b949e', fontSize: 13 }}>
          optimistic locking · state machine · idempotent payments · outbox
        </span>
      </header>

      <main>
        <div className="cards">
          {cards.map(([label, value, sub]) => (
            <div className="card" key={label}>
              <div className="label">{label}</div>
              <div className="value">{value}</div>
              {sub != null && <div className="sub">{sub}</div>}
            </div>
          ))}
        </div>

        <div className="toolbar">
          <input value={form.customerId} onChange={(e) => setForm({ ...form, customerId: e.target.value })} placeholder="customer" />
          <select value={form.productId} onChange={(e) => setForm({ ...form, productId: +e.target.value })}>
            {products.map((p) => (
              <option key={p.id} value={p.id}>{p.name} ({money(p.priceCents)})</option>
            ))}
          </select>
          <input type="number" min="1" max="99" value={form.qty}
            onChange={(e) => setForm({ ...form, qty: +e.target.value })} style={{ width: 56 }} />
          <button onClick={place}>Place order</button>
          <input value={payKey} onChange={(e) => setPayKey(e.target.value)} placeholder="idempotency key prefix" />
          <button onClick={() => orders.length && pay(orders[0].id)}>Pay order #{orders.length ? orders[0].id : '?'}</button>
          <button onClick={publishOutbox}>Publish outbox</button>
          <button onClick={toggleFailPublish} className={failPublish ? 'warn' : ''}>
            {failPublish ? 'Broker: DOWN' : 'Broker: up'}
          </button>
          <button onClick={toggleFailCharges} className={failCharges ? 'warn' : ''}>
            {failCharges ? 'Charges: FAIL' : 'Charges: ok'}
          </button>
          <button onClick={reset}>Reset</button>
        </div>
        {lastResult && <div className="result">last action → {lastResult}</div>}

        <div className="panel">
          <h2>Inventory (optimistic lock column: version)</h2>
          <table>
            <thead>
              <tr><th>ID</th><th>Name</th><th>Price</th><th>Stock</th><th>Version</th></tr>
            </thead>
            <tbody>
              {products.map((p) => (
                <tr key={p.id}>
                  <td>{p.id}</td>
                  <td>{p.name}</td>
                  <td>{money(p.priceCents)}</td>
                  <td className={p.stock === 0 ? 'out' : ''}>{p.stock}</td>
                  <td>{p.version}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>

        <div className="panel">
          <h2>Orders — state machine pipeline</h2>
          <div className="board">
            {statusColumns.map((col) => (
              <div className="column" key={col}>
                <div className="col-head">{col}</div>
                {orders.filter((o) => o.status === col).map((o) => (
                  <div className="order-card" key={o.id}>
                    <b>#{o.id}</b> {o.customerId}
                    <div className="sub">{money(o.totalCents)}</div>
                    {o.status === 'PAID' && (
                      <div className="actions">
                        <button onClick={() => transition(o.id, 'SHIPPED')}>ship</button>
                      </div>
                    )}
                    {o.status === 'SHIPPED' && (
                      <div className="actions">
                        <button onClick={() => transition(o.id, 'DELIVERED')}>deliver</button>
                      </div>
                    )}
                    {['PLACED', 'PAYMENT_PENDING', 'PAID'].includes(o.status) && (
                      <div className="actions">
                        <button onClick={() => pay(o.id)}>pay</button>
                        <button onClick={() => cancel(o.id)}>cancel</button>
                      </div>
                    )}
                  </div>
                ))}
                {orders.filter((o) => o.status === col).length === 0 && (
                  <div className="empty">—</div>
                )}
              </div>
            ))}
          </div>
        </div>

        <div className="split">
          <div className="panel">
            <h2>Payments (idempotency)</h2>
            <table>
              <thead>
                <tr><th>Key</th><th>Order</th><th>Amount</th><th>Status</th><th>Attempts</th></tr>
              </thead>
              <tbody>
                {payments.map((p) => (
                  <tr key={p.id}>
                    <td>{p.idempotencyKey}</td>
                    <td>#{p.orderId}</td>
                    <td>{money(p.amountCents)}</td>
                    <td className={p.status === 'FAILED' ? 'out' : ''}>{p.status}</td>
                    <td>{p.attempts}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>

          <div className="panel">
            <h2>Event feed (simulated Kafka topic: orders)</h2>
            <div className="feed">
              {[...events].reverse().slice(0, 40).map((e, i) => (
                <div className="event" key={i}>
                  <span className={`tag t-${e.type.toLowerCase()}`}>{e.type}</span>
                  <span className="sub">order {e.orderId} · {e.payload}</span>
                </div>
              ))}
              {events.length === 0 && <div className="empty">No events yet — publish the outbox.</div>}
            </div>
          </div>
        </div>
      </main>
    </>
  )
}