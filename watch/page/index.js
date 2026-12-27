// RokidPad — remote control for Rokid Glasses: a ring of arrows with OK, or a touchpad
// that moves a mouse pointer. Around them home, × (back), a keyboard, the settings, and a lamp that
// shows the connection and mutes the glasses.
import { createWidget, widget, align, prop, event } from '@zos/ui'
import { px } from '@zos/utils'
import { readFileSync, writeFileSync } from '@zos/fs'
import { onGesture, offGesture } from '@zos/interaction'
import { setPageBrightTime, resetPageBrightTime, pauseDropWristScreenOff, resetDropWristScreenOff, setWakeUpRelaunch } from '@zos/display'
import { Pad, validSpeed, RING, TABS, LAMP, HOME, BACK, KEYS, GEAR, MINUS, PLUS, DONE, SPEED } from '../utils/pad.js'
import { Link } from '../utils/link.js'
import { openKeyboard } from '../utils/keyboard.js'

const SCREEN_ON_MS = 600000
const SPEED_FILE = 'pointer_speed.txt'
const DARK = 0x262626
const PRESSED = 0x4a4a4a
const LIGHT = 0xe6e6e6
const DIM = 0x8a8a8a
const GREEN = 0x40ff5e
const WAITING = { searching: 'グラスを探しています', connecting: '接続しています' }

// While connected the lamp glows up and fades away, over and over. The steps are far apart
// and pause while a finger is down, so that they never hold up a command.
const GLOW_EVERY_MS = 150
const GLOW_STEPS = 24

const circle = ({ x, y, r }, color) =>
  createWidget(widget.CIRCLE, { center_x: px(x), center_y: px(y), radius: px(r), color })

const recolor = (w, { x, y, r }, color) =>
  w.setProperty(prop.MORE, { center_x: px(x), center_y: px(y), radius: px(r), color })

const label = (x, y, w, h, size, text, color = LIGHT) =>
  createWidget(widget.TEXT, {
    x: px(x), y: px(y), w: px(w), h: px(h), text, color, text_size: px(size),
    align_h: align.CENTER_H, align_v: align.CENTER_V,
  })

// Pictures are not scaled, so only their centre is.
const picture = ({ x, y }, size, src) =>
  createWidget(widget.IMG, { x: px(x) - size / 2, y: px(y) - size / 2, src })

// Between two colours, share 0..1
function blend(from, to, share) {
  const part = (shift) => {
    const a = (from >> shift) & 0xff
    return Math.round(a + (((to >> shift) & 0xff) - a) * share) << shift
  }
  return part(16) | part(8) | part(0)
}

function savedSpeed() {
  try {
    return validSpeed(readFileSync({ path: SPEED_FILE, options: { encoding: 'utf8' } })) || SPEED.standard
  } catch (e) {
    return SPEED.standard // never changed
  }
}

function saveSpeed(speed) {
  try {
    writeFileSync({ path: SPEED_FILE, data: String(speed), options: { encoding: 'utf8' } })
  } catch (e) { /* lasts until the app is closed */ }
}

Page({
  build() {
    setWakeUpRelaunch({ relaunch: true })
    setPageBrightTime({ brightTime: SCREEN_ON_MS })
    pauseDropWristScreenOff({ duration: 0 })
    // Swiping right would leave the app; the crown still does.
    onGesture({ callback: () => true })

    this.link = new Link((state) => this.showState(state))
    this.pad = new Pad({
      send: (name) => this.link.send(name),
      move: (dx, dy) => this.link.move(dx, dy),
      click: () => this.link.click(),
      mode: (mode) => {
        this.showMode(mode)
        if (mode === 'touch') this.link.move(0, 0) // shows the pointer
      },
      press: (control) => this.showPress(control),
      speed: (speed) => this.speed.setProperty(prop.TEXT, speed.toFixed(1)),
      save: saveSpeed,
      keyboard: () => {
        this.keyboard = openKeyboard({
          type: (op, text) => this.link.type(op, text),
          onClose: () => { this.keyboard = null },
        })
        this.keyboard.connection(WAITING[this.link.state] || '')
      },
    }, savedSpeed())
    this.draw()
    this.showMode('remote')
    this.link.start()
  },

  draw() {
    createWidget(widget.FILL_RECT, { x: 0, y: 0, w: px(480), h: px(480), color: 0x000000 })
    this.buttons = {} // control -> { widget, area, color, pressed }
    const button = (name, area, color = DARK, pressed = PRESSED) => {
      this.buttons[name] = { widget: circle(area, color), area, color, pressed }
      return this.buttons[name].widget
    }

    const half = (TABS.w - LAMP.touch * 2) / 2
    this.main = [createWidget(widget.FILL_RECT, {
      x: px(TABS.x), y: px(TABS.y), w: px(TABS.w), h: px(TABS.h), radius: px(12), color: DARK,
    })]
    this.tabRemote = label(TABS.x, TABS.y, half, TABS.h, 22, 'リモコン')
    this.tabTouch = label(TABS.x + TABS.w - half, TABS.y, half, TABS.h, 22, 'タッチ')
    this.lamp = circle(LAMP, DARK)
    this.main.push(this.tabRemote, this.tabTouch, this.lamp)

    const { x, y, r, ok } = RING
    this.ring = [circle(RING, DARK)]
    const far = r * 0.7
    const arrows = { up: [0, -far], down: [0, far], left: [-far, 0], right: [far, 0] }
    Object.keys(arrows).forEach((name) => {
      const [dx, dy] = arrows[name]
      this.ring.push(button(name, { x: x + dx, y: y + dy, r: 7 }, LIGHT, GREEN))
    })
    this.ring.push(button('ok', { x, y, r: ok }, PRESSED, 0x707070))
    this.ring.push(label(x - ok, y - ok, ok * 2, ok * 2, 32, 'OK'))

    this.touch = []
    for (let row = 0; row < 5; row++) {
      for (let column = 0; column < 7; column++) {
        this.touch.push(circle({ x: 90 + column * 50, y: 132 + row * 50, r: 2 }, PRESSED))
      }
    }

    this.main.push(button('home', HOME), picture(HOME, 40, 'home.png'))
    this.main.push(button('back', BACK), picture(BACK, 40, 'close.png'))
    this.main.push(button('keyboard', KEYS, 0x000000), picture(KEYS, 32, 'keyboard.png'))
    this.main.push(button('settings', GEAR, 0x000000), picture(GEAR, 32, 'gear.png'))
    this.status = label(80, 88, 320, 30, 20, '')
    this.main.push(this.status)

    const sign = (area, text) => label(area.x - area.r, area.y - area.r - 2, area.r * 2, area.r * 2, 48, text)
    this.speed = label(160, 185, 160, 90, 64, this.pad.speed.toFixed(1))
    this.settings = [
      label(90, 80, 300, 40, 26, 'マウスの速さ'),
      this.speed,
      button('minus', MINUS), sign(MINUS, '−'),
      button('plus', PLUS), sign(PLUS, '+'),
      label(90, 284, 300, 30, 20, `標準 ${SPEED.standard.toFixed(1)}`, DIM),
      button('done', DONE), label(DONE.x - 46, DONE.y - 46, 92, 92, 26, '完了'),
    ]

    // One surface on top takes every touch, so that a finger may slide off a button.
    const surface = createWidget(widget.FILL_RECT, { x: 0, y: 0, w: px(480), h: px(480), color: 0, alpha: 0 })
    const at = (e) => [e.x * 480 / px(480), e.y * 480 / px(480)]
    surface.addEventListener(event.CLICK_DOWN, (e) => this.pad.down(...at(e)))
    surface.addEventListener(event.MOVE, (e) => this.pad.move(...at(e)))
    surface.addEventListener(event.CLICK_UP, (e) => this.pad.up(...at(e)))
    surface.addEventListener(event.MOVE_OUT, () => this.pad.up())
  },

  showState(state) {
    this.status.setProperty(prop.TEXT, WAITING[state] || '')
    if (this.keyboard) this.keyboard.connection(WAITING[state] || '')
    clearInterval(this.glowing)
    recolor(this.lamp, LAMP, WAITING[state] ? 0xffb03d : DARK)
    if (state !== 'ready') return
    let step = 0
    this.glowing = setInterval(() => {
      if (this.keyboard || this.pad.control || this.pad.mode === 'settings') return
      step = (step + 1) % GLOW_STEPS
      recolor(this.lamp, LAMP, blend(DARK, GREEN, (1 - Math.cos((2 * Math.PI * step) / GLOW_STEPS)) / 2))
    }, GLOW_EVERY_MS)
  },

  showMode(mode) {
    const show = (widgets, visible) => widgets.forEach((w) => w.setProperty(prop.VISIBLE, visible))
    show(this.main, mode !== 'settings')
    show(this.ring, mode === 'remote')
    show(this.touch, mode === 'touch')
    show(this.settings, mode === 'settings')
    this.tabRemote.setProperty(prop.COLOR, mode === 'remote' ? LIGHT : DIM)
    this.tabTouch.setProperty(prop.COLOR, mode === 'touch' ? LIGHT : DIM)
  },

  showPress(control) {
    const paint = (name, down) => {
      const b = this.buttons[name]
      if (b) recolor(b.widget, b.area, down ? b.pressed : b.color)
    }
    paint(this.shown, false)
    this.shown = control
    paint(control, true)
  },

  onDestroy() {
    if (this.keyboard) this.keyboard.close()
    this.keyboard = null
    this.pad.up()
    if (this.pad.mode === 'settings') saveSpeed(this.pad.speed)
    this.link.stop()
    clearInterval(this.glowing)
    offGesture()
    resetPageBrightTime()
    resetDropWristScreenOff()
    setWakeUpRelaunch({ relaunch: false })
  },
})
