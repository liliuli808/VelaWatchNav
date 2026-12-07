import vibrator from '@system.vibrator'

/**
 * 分级脉冲震动控制器（含同一路口去重）
 * 步行模式 (walk): 预告 <= 35m (short x1), 转向 <= 12m (long x2 @ 250ms)
 * 骑行/电动车 (ride/ebike): 预告 <= 85m (short x1), 转向 <= 22m (long x2 @ 250ms)
 * 偏航重算: short x3 @ 150ms
 * 抵达终点: long x1
 */
class NavVibrator {
  constructor() {
    this.muted = false
    this.lastJunctionKey = ''
    this.approachFired = false
    this.turnFired = false
    this.lastYawTs = 0
    this.timers = []
  }

  setMuted(muted) {
    this.muted = !!muted
    if (this.muted) this.clearTimers()
  }

  reset() {
    this.lastJunctionKey = ''
    this.approachFired = false
    this.turnFired = false
    this.clearTimers()
  }

  clearTimers() {
    for (let i = 0; i < this.timers.length; i++) {
      clearTimeout(this.timers[i])
    }
    this.timers = []
  }

  getThresholds(mode) {
    if (mode === 'walk') {
      return { approach: 35, turn: 12 }
    }
    return { approach: 85, turn: 22 }
  }

  /**
   * 根据 NAV_TICK 判断是否触发路口预警或转向执行震动
   * @returns {boolean} 是否进入预警区（用于唤醒暗屏）
   */
  evaluateTick(tick) {
    if (!tick) return false
    const mode = tick.m || 'ride'
    const icon = Number(tick.ic || 0)
    const dist = Number(tick.sd || 9999)
    const road = String(tick.nr || '')
    const th = this.getThresholds(mode)

    // 偏航事件单独处理
    if (tick.yaw === 1) {
      this.triggerYaw()
      return true
    }

    // 路口标识：转向图标 + 下一道路名；若距离大幅回升（> 40m），说明已过旧路口进入新路段
    const key = icon + '|' + road
    if (key !== this.lastJunctionKey) {
      this.lastJunctionKey = key
      this.approachFired = false
      this.turnFired = false
    } else if (dist > th.approach + 40 && (this.approachFired || this.turnFired)) {
      this.approachFired = false
      this.turnFired = false
    }

    // 直行 (ic=9) 且无特殊路口时仅在接近终点或非直行图标触发强提醒
    const isStraight = icon === 9 || icon === 0
    if (isStraight) {
      return dist <= th.approach
    }

    if (dist <= th.turn) {
      if (!this.turnFired) {
        this.turnFired = true
        this.approachFired = true
        this.triggerTurnExecute()
      }
      return true
    }

    if (dist <= th.approach) {
      if (!this.approachFired) {
        this.approachFired = true
        this.triggerApproachWarning()
      }
      return true
    }

    return false
  }

  triggerApproachWarning() {
    this.playPattern([{ mode: 'short', delay: 0 }])
  }

  triggerTurnExecute() {
    this.playPattern([
      { mode: 'long', delay: 0 },
      { mode: 'long', delay: 250 }
    ])
  }

  triggerYaw() {
    const now = Date.now()
    if (now - this.lastYawTs < 3000) return
    this.lastYawTs = now
    this.playPattern([
      { mode: 'short', delay: 0 },
      { mode: 'short', delay: 150 },
      { mode: 'short', delay: 300 }
    ])
  }

  triggerArrival() {
    this.playPattern([{ mode: 'long', delay: 0 }])
  }

  playPattern(steps) {
    if (this.muted) return
    this.clearTimers()
    for (let i = 0; i < steps.length; i++) {
      const step = steps[i]
      if (step.delay === 0) {
        this.vibrateOnce(step.mode)
      } else {
        const tid = setTimeout(() => {
          this.vibrateOnce(step.mode)
        }, step.delay)
        this.timers.push(tid)
      }
    }
  }

  vibrateOnce(mode) {
    if (this.muted) return
    try {
      vibrator.vibrate({ mode: mode === 'long' ? 'long' : 'short' })
    } catch (e) {
      console.warn('[Vibrator] vibrate failed:', e)
    }
  }
}

const navVibrator = new NavVibrator()
export default navVibrator
