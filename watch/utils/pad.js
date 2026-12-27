// What a touch means, apart from any drawing. Coordinates use the 480 design width.

// Packets of Wrist Remote for Windows: [type][command][value][flags]
export const COMMANDS = {
  hello: [0x04, 0x00, 0, 0], // unknown to the protocol: only says that the watch is there
  left: [0x04, 0x05, 0, 0],
  right: [0x04, 0x06, 0, 0],
  up: [0x04, 0x07, 0, 0],
  down: [0x04, 0x08, 0, 0],
  ok: [0x04, 0x0b, 0, 0],
  home: [0x04, 0x01, 0, 0],
  back: [0x05, 0x03, 0, 0],
  mute: [0x02, 0x06, 0, 0],
}

// HOME and BACK touch the edge of the screen, on the diagonals through OK.
export const RING = { x: 240, y: 240, r: 150, ok: 54 }
export const TABS = { x: 112, y: 36, w: 256, h: 46 }
export const LAMP = { x: 240, y: 59, r: 7, touch: 26 }
export const HOME = { x: 99, y: 381, r: 38 }
export const BACK = { x: 381, y: 381, r: 38 }
export const KEYS = { x: 207, y: 434, r: 22 }
export const GEAR = { x: 273, y: 434, r: 22 }
export const MINUS = { x: 110, y: 230, r: 46 }
export const PLUS = { x: 370, y: 230, r: 46 }
export const DONE = { x: 240, y: 380, r: 46 }

// Pointer units per unit of finger movement, in steps of 0.1.
export const SPEED = { standard: 1.8, min: 0.3, max: 6 }

const SLOP = 10 // extra reach around the round buttons
const TAP = 12 // a finger that moves less than this taps
const REPEAT_AFTER = 450
const REPEAT_EVERY = 160
const REPEATING = ['up', 'down', 'left', 'right', 'minus', 'plus']

const near = (c, r, x, y) => (x - c.x) ** 2 + (y - c.y) ** 2 <= r * r

function direction(dx, dy) {
  if (Math.abs(dx) > Math.abs(dy)) return dx > 0 ? 'right' : 'left'
  return dy > 0 ? 'down' : 'up'
}

// Which control is at a point: a command name, 'tab:remote', 'tab:touch', 'settings', 'keyboard',
// 'minus', 'plus', 'done', 'pad' or null.
export function hit(mode, x, y) {
  const on = (c) => near(c, c.r + SLOP, x, y)
  if (mode === 'settings') {
    if (on(MINUS)) return 'minus'
    if (on(PLUS)) return 'plus'
    return on(DONE) ? 'done' : null
  }
  if (on(HOME)) return 'home'
  if (on(BACK)) return 'back'
  if (y < TABS.y + TABS.h + 4) {
    if (Math.abs(x - LAMP.x) <= LAMP.touch) return 'mute'
    return x < LAMP.x ? 'tab:remote' : 'tab:touch'
  }
  if (y > RING.y + RING.r + 4 && (on(KEYS) || on(GEAR))) return x < RING.x ? 'keyboard' : 'settings'
  if (mode === 'touch') return 'pad'
  if (near(RING, RING.ok + 4, x, y)) return 'ok'
  if (near(RING, RING.r + SLOP, x, y)) return direction(x - RING.x, y - RING.y)
  return null
}

export function validSpeed(value) {
  const speed = Math.round(Number(value) * 10) / 10
  return speed >= SPEED.min && speed <= SPEED.max ? speed : null
}

// Turns touches into commands. on.send(name), on.move(dx, dy) and on.click() for the pointer,
// on.mode(mode), on.press(control or null), on.speed(value) and on.save(value) for the setting,
// on.keyboard() to open the keyboard.
export class Pad {
  constructor(on, speed = SPEED.standard, timers) {
    this.on = on
    this.speed = speed
    this.timers = timers || { set: (f, ms) => setTimeout(f, ms), clear: (t) => clearTimeout(t) }
    this.mode = 'remote'
    this.control = null
    this.timer = null
  }

  down(x, y) {
    this.up()
    this.control = hit(this.mode, x, y)
    if (!this.control) return
    this.last = { x, y }
    this.moving = false
    this.on.press(this.control)
    if (this.control.startsWith('tab:')) this.show(this.control.slice(4))
    else if (this.control === 'settings') {
      this.before = this.mode
      this.show('settings')
    } else if (this.control === 'done') {
      this.on.save(this.speed)
      this.show(this.before)
    } else if (this.control !== 'pad' && this.control !== 'keyboard') {
      this.act()
      if (REPEATING.includes(this.control)) this.repeat(REPEAT_AFTER)
    }
  }

  show(mode) {
    this.mode = mode
    this.on.mode(mode)
  }

  act() {
    if (this.control !== 'minus' && this.control !== 'plus') return this.on.send(this.control)
    const speed = validSpeed(this.speed + (this.control === 'plus' ? 0.1 : -0.1))
    if (speed === null) return
    this.speed = speed
    this.on.speed(speed)
  }

  // On the pad the pointer follows the finger.
  move(x, y) {
    if (this.control !== 'pad') return
    const dx = x - this.last.x
    const dy = y - this.last.y
    if (!this.moving && Math.max(Math.abs(dx), Math.abs(dy)) < TAP) return
    this.moving = true
    const sx = Math.round(dx * this.speed)
    const sy = Math.round(dy * this.speed)
    if (!sx && !sy) return
    // What rounding left out stays for the next time.
    this.last = { x: this.last.x + sx / this.speed, y: this.last.y + sy / this.speed }
    this.on.move(sx, sy)
  }

  // Called with a position when the finger is lifted, without one to cancel.
  up(x, y) {
    if (!this.control) return
    if (this.timer !== null) this.timers.clear(this.timer)
    this.timer = null
    if (this.control === 'pad' && x !== undefined) {
      this.move(x, y) // a quick swipe may have no move event
      if (!this.moving) this.on.click()
    }
    // Only now: the keyboard covers the screen and must not get the rest of this touch.
    const keyboard = this.control === 'keyboard' && x !== undefined
    this.control = null
    this.on.press(null)
    if (keyboard) this.on.keyboard()
  }

  repeat(ms) {
    this.timer = this.timers.set(() => {
      this.act()
      this.repeat(REPEAT_EVERY)
    }, ms)
  }
}
