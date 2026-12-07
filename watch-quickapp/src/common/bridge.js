import interconnect from '@system.interconnect'
import storage from '@system.storage'

const FAV_STORAGE_KEY = 'velanav_favorites_v1'
const PING_INTERVAL_MS = 5000

const DEFAULT_FAVORITES = [
  { id: 'home', n: '回家', lat: 0, lng: 0, m: 'ride', placeholder: true },
  { id: 'work', n: '去公司', lat: 0, lng: 0, m: 'ride', placeholder: true }
]

class VelaBridge {
  constructor() {
    this.conn = null
    this.status = 'DISCONNECTED' // CONNECTED | CONNECTING | DISCONNECTED
    this.pingTimer = null
    this.reconnectTimer = null
    this.lastPongTs = 0
    this.messageListeners = []
    this.statusListeners = []
    this.favorites = DEFAULT_FAVORITES.slice()
    this.lastNavTick = null
    this.lastRouteWin = null
    this.initialized = false
  }

  init() {
    if (this.initialized) return
    this.initialized = true
    this.loadFavoritesFromStorage()
    this.setupInterconnect()
  }

  destroy() {
    this.stopPingLoop()
    if (this.reconnectTimer) {
      clearTimeout(this.reconnectTimer)
      this.reconnectTimer = null
    }
    this.initialized = false
  }

  setupInterconnect() {
    try {
      this.conn = interconnect.instance()
    } catch (e) {
      console.error('[Bridge] interconnect.instance() failed:', e)
      this.setStatus('DISCONNECTED')
      return
    }

    this.conn.onopen = () => {
      console.info('[Bridge] interconnect onopen')
      this.setStatus('CONNECTED')
      this.sendPing()
      this.startPingLoop()
    }

    this.conn.onclose = (data) => {
      console.warn('[Bridge] interconnect onclose:', JSON.stringify(data))
      this.setStatus('DISCONNECTED')
      this.stopPingLoop()
      this.scheduleReconnect()
    }

    this.conn.onerror = (data) => {
      console.error('[Bridge] interconnect onerror:', JSON.stringify(data))
      this.setStatus('DISCONNECTED')
      this.scheduleReconnect()
    }

    this.conn.onmessage = (data) => {
      this.handleRawMessage(data)
    }

    this.checkApkStatus()
    this.startPingLoop()
  }

  checkApkStatus() {
    if (!this.conn || typeof this.conn.getApkStatus !== 'function') return
    this.setStatus('CONNECTING')
    this.conn.getApkStatus({
      success: (res) => {
        const ready = res && (res.status === 'CONNECTED' || res.status === 1 || res.ready === true)
        this.setStatus(ready ? 'CONNECTED' : 'DISCONNECTED')
        if (ready) {
          this.sendPing()
        }
      },
      fail: (err, code) => {
        console.warn('[Bridge] getApkStatus fail:', code, err)
        this.setStatus('DISCONNECTED')
      }
    })
  }

  scheduleReconnect() {
    if (this.reconnectTimer) return
    this.setStatus('CONNECTING')
    this.reconnectTimer = setTimeout(() => {
      this.reconnectTimer = null
      this.checkApkStatus()
    }, 3000)
  }

  startPingLoop() {
    this.stopPingLoop()
    this.pingTimer = setInterval(() => {
      this.sendPing()
    }, PING_INTERVAL_MS)
  }

  stopPingLoop() {
    if (this.pingTimer) {
      clearInterval(this.pingTimer)
      this.pingTimer = null
    }
  }

  setStatus(nextStatus) {
    if (this.status === nextStatus) return
    this.status = nextStatus
    for (let i = 0; i < this.statusListeners.length; i++) {
      try {
        this.statusListeners[i](nextStatus)
      } catch (e) {
        console.error('[Bridge] status listener error:', e)
      }
    }
  }

  onMessage(fn) {
    if (typeof fn === 'function' && this.messageListeners.indexOf(fn) === -1) {
      this.messageListeners.push(fn)
    }
  }

  offMessage(fn) {
    const idx = this.messageListeners.indexOf(fn)
    if (idx >= 0) this.messageListeners.splice(idx, 1)
  }

  onStatusChange(fn) {
    if (typeof fn === 'function' && this.statusListeners.indexOf(fn) === -1) {
      this.statusListeners.push(fn)
    }
  }

  offStatusChange(fn) {
    const idx = this.statusListeners.indexOf(fn)
    if (idx >= 0) this.statusListeners.splice(idx, 1)
  }

  handleRawMessage(raw) {
    let payloadStr = ''
    if (typeof raw === 'string') {
      payloadStr = raw
    } else if (raw && typeof raw.data === 'string') {
      payloadStr = raw.data
    } else if (raw && raw.data && typeof raw.data === 'object') {
      this.dispatchMessage(raw.data)
      return
    }
    if (!payloadStr) return

    try {
      const msg = JSON.parse(payloadStr)
      this.dispatchMessage(msg)
    } catch (e) {
      console.error('[Bridge] JSON parse failed:', payloadStr)
    }
  }

  dispatchMessage(msg) {
    if (!msg || !msg.t) return
    this.setStatus('CONNECTED')

    if (msg.t === 'PONG') {
      this.lastPongTs = Date.now()
    } else if (msg.t === 'PING') {
      this.send({ t: 'PONG', v: 1 })
    } else if (msg.t === 'FAV_SYNC' && Array.isArray(msg.list)) {
      this.favorites = msg.list.slice(0, 8)
      this.saveFavoritesToStorage(this.favorites)
    } else if (msg.t === 'ROUTE_WIN') {
      this.lastRouteWin = msg
    } else if (msg.t === 'NAV_TICK') {
      this.lastNavTick = msg
    } else if (msg.t === 'NAV_END') {
      this.lastNavTick = null
      this.lastRouteWin = null
    }

    for (let i = 0; i < this.messageListeners.length; i++) {
      try {
        this.messageListeners[i](msg)
      } catch (e) {
        console.error('[Bridge] message listener error:', e)
      }
    }
  }

  send(obj) {
    if (!this.conn) return
    let serialized = ''
    try {
      serialized = JSON.stringify(obj)
    } catch (e) {
      return
    }
    this.conn.send({
      data: serialized,
      success: () => {},
      fail: (err, code) => {
        console.warn('[Bridge] send failed:', code, err)
        if (code === 1001 || code === 1006 || code === 204) {
          this.setStatus('DISCONNECTED')
        }
      }
    })
  }

  sendPing() {
    this.send({ t: 'PING', v: 1 })
  }

  sendStartFav(id, mode) {
    this.send({ t: 'START_FAV', id: String(id), m: mode || 'ride' })
  }

  sendStopNav() {
    this.lastNavTick = null
    this.lastRouteWin = null
    this.send({ t: 'STOP_NAV' })
  }

  loadFavoritesFromStorage(cb) {
    storage.get({
      key: FAV_STORAGE_KEY,
      success: (val) => {
        if (val) {
          try {
            const parsed = JSON.parse(val)
            if (Array.isArray(parsed) && parsed.length > 0) {
              this.favorites = parsed.slice(0, 8)
            }
          } catch (e) {
            console.warn('[Bridge] parse stored favorites failed')
          }
        }
        if (typeof cb === 'function') cb(this.favorites)
      },
      fail: () => {
        if (typeof cb === 'function') cb(this.favorites)
      }
    })
  }

  saveFavoritesToStorage(list) {
    try {
      storage.set({
        key: FAV_STORAGE_KEY,
        value: JSON.stringify(list || [])
      })
    } catch (e) {
      console.warn('[Bridge] save favorites failed:', e)
    }
  }
}

const bridge = new VelaBridge()
export default bridge
