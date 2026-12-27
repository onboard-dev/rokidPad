import test, { mock } from 'node:test'
import assert from 'node:assert/strict'
import { world } from './zos.mjs'
const { Pad, hit, validSpeed, RING, HOME, BACK, TABS, LAMP, KEYS, GEAR, MINUS, PLUS, DONE } = await import('../watch/utils/pad.js')
const { Link } = await import('../watch/utils/link.js')
const { openKeyboard } = await import('../watch/utils/keyboard.js')

const SERVICE = '3786DAFE-0F28-4143-AD53-DD109F43F00C'
const address = new Uint8Array([1, 2, 3, 4, 5, 6]).buffer
const writes = () => world.calls.filter((c) => c[0] === 'write').map((c) => c[3])
const count = (name) => world.calls.filter((c) => c[0] === name).length

function pad() {
  const sent = []
  const p = new Pad({
    send: (n) => sent.push(n), move: (x, y) => sent.push([x, y]), click: () => sent.push('click'),
    mode: () => {}, press: () => {}, speed: () => {}, save: (v) => sent.push(`save ${v}`),
    keyboard: () => sent.push('keyboard'),
  })
  return { p, sent }
}

function link(t) {
  t.mock.timers.enable({ apis: ['setTimeout'] })
  world.calls.length = 0
  world.build = true
  const l = new Link(() => {})
  l.start()
  return l
}

function connect(t, l) {
  world.scan({ dev_name: '', dev_addr: address, service_uuid_array: [SERVICE] })
  world.connect({ connected: 0, connect_id: 7, dev_addr: address })
  t.mock.timers.tick(50)
  world.prepare({ profile: 99, status: 0 })
  assert.equal(l.state, 'ready')
}

test('every control is where it is drawn, inside the round screen', () => {
  assert.equal(hit('remote', RING.x, RING.y), 'ok')
  for (const [name, dx, dy] of [['up', 0, -105], ['down', 0, 105], ['left', -105, 0], ['right', 105, 0]]) {
    assert.equal(hit('remote', RING.x + dx, RING.y + dy), name)
  }
  assert.equal(hit('touch', RING.x, RING.y), 'pad')
  for (const mode of ['remote', 'touch']) {
    assert.equal(hit(mode, HOME.x, HOME.y), 'home')
    assert.equal(hit(mode, BACK.x, BACK.y), 'back')
    assert.equal(hit(mode, GEAR.x, GEAR.y), 'settings')
    assert.equal(hit(mode, KEYS.x, KEYS.y), 'keyboard')
    assert.equal(hit(mode, LAMP.x, LAMP.y), 'mute')
    assert.equal(hit(mode, 165, 59), 'tab:remote')
    assert.equal(hit(mode, 315, 59), 'tab:touch')
  }
  const round = [HOME, BACK, RING, KEYS, GEAR, MINUS, PLUS, DONE]
  for (const b of round) assert.ok(Math.hypot(b.x - 240, b.y - 240) + b.r < 240)
  assert.ok(Math.hypot(TABS.x + 12 - 240, TABS.y + 12 - 240) + 12 < 240) // rounded corners
  for (const list of [[HOME, BACK, RING, KEYS, GEAR], [MINUS, PLUS, DONE]]) {
    for (const a of list) for (const b of list) if (a !== b) assert.ok(Math.hypot(a.x - b.x, a.y - b.y) > a.r + b.r)
  }
  // On the diagonals below OK, at the edge
  assert.equal(HOME.y - RING.y, RING.x - HOME.x)
  assert.equal(BACK.y - RING.y, BACK.x - RING.x)
})

test('the pointer speed: steps, limits, repeat, and its effect', (t) => {
  t.mock.timers.enable({ apis: ['setTimeout'] })
  const { p, sent } = pad()
  const tap = (c) => { p.down(c.x, c.y); p.up(c.x, c.y) }
  const swipe = () => { p.down(200, 200); p.move(300, 200); p.up(300, 200) }
  tap({ x: 315, y: 59 })
  swipe()
  tap(GEAR); tap(PLUS); tap(PLUS); tap(MINUS)
  assert.equal(p.speed, 1.9)
  swipe() // not a touchpad now
  tap(DONE)
  assert.equal(p.mode, 'touch')
  swipe()
  assert.deepEqual(sent, [[180, 0], 'save 1.9', [190, 0]])
  tap(GEAR)
  p.down(MINUS.x, MINUS.y)
  t.mock.timers.tick(450)
  for (let i = 0; i < 100; i++) t.mock.timers.tick(160)
  p.up()
  assert.equal(p.speed, 0.3)
  assert.deepEqual(['1.8', '6', '0.3', '0.2', '6.1', '', 'x', undefined].map(validSpeed), [1.8, 6, 0.3, null, null, null, null, null])
})

test('a held arrow repeats until released, OK does not', (t) => {
  t.mock.timers.enable({ apis: ['setTimeout'] })
  const { p, sent } = pad()
  p.down(RING.x, RING.y + 105)
  t.mock.timers.tick(449)
  assert.deepEqual(sent, ['down'])
  t.mock.timers.tick(1)
  t.mock.timers.tick(160)
  assert.deepEqual(sent, ['down', 'down', 'down'])
  p.up()
  t.mock.timers.tick(2000)
  assert.equal(sent.length, 3)
  p.down(RING.x, RING.y)
  t.mock.timers.tick(2000)
  p.up(RING.x, RING.y)
  assert.deepEqual(sent.slice(3), ['ok'])
})

test('the touchpad moves the pointer, and clicks for a tap', () => {
  const { p, sent } = pad()
  p.down(315, 59); p.up(315, 59)
  p.down(200, 200); p.up(205, 203)
  p.down(200, 200); p.up() // finger left the screen
  p.down(200, 200); p.up(150, 200) // no move event at all
  assert.deepEqual(sent, ['click', [-90, 0]])
  sent.length = 0
  p.down(100, 200)
  for (let x = 100; x <= 200; x += 0.7) p.move(x, 200)
  p.up(200, 200)
  assert.ok(!sent.includes('click'))
  assert.equal(sent.reduce((sum, [x]) => sum + x, 0), 180) // no rounding loss
})

test('waiting movement becomes one packet, in order with clicks', (t) => {
  const l = link(t)
  connect(t, l)
  l.move(10, -5); l.move(300, -5); l.click(); l.move(1, 1)
  for (let i = 0; i < 5; i++) world.complete()
  assert.deepEqual(writes().slice(1), [
    [1, 0, 1, 0x36, 0x01, 0xf6, 0xff],
    [1, 1, 1, 0, 0, 0, 0],
    [1, 0, 1, 0, 0, 0, 0],
    [1, 0, 1, 1, 0, 1, 0],
  ])
})

test('when the glasses are slow old presses are dropped, never half a click', (t) => {
  const l = link(t)
  connect(t, l)
  l.click()
  for (let i = 0; i < 9; i++) l.send('up')
  l.send('back')
  for (let i = 0; i < 20; i++) world.complete()
  const sent = writes().slice(1)
  assert.deepEqual(sent.slice(0, 2).map((p) => p[1]), [1, 0])
  assert.deepEqual(sent.at(-1), [5, 3, 0, 0])
  assert.equal(sent.length, 4)
})

test('connects and says hello, then sends one packet at a time', (t) => {
  const l = link(t)
  l.send('ok'); l.move(1, 1); l.click()
  assert.equal(writes().length, 0)
  world.scan({ dev_name: 'Other', dev_addr: address, service_uuid_array: ['180d'] })
  assert.equal(count('connect'), 0)
  connect(t, l)
  assert.deepEqual(writes(), [[4, 0, 0, 0]])
  l.send('up'); l.send('back')
  assert.equal(writes().length, 1)
  world.complete()
  t.mock.timers.tick(400) // no completion this time
  assert.deepEqual(writes(), [[4, 0, 0, 0], [4, 7, 0, 0], [5, 3, 0, 0]])
})

test('looks again after a lost connection, and drops what was queued', (t) => {
  const l = link(t)
  connect(t, l)
  l.send('up'); l.send('up')
  world.connect({ connected: 2, connect_id: 7, dev_addr: address })
  assert.equal(l.state, 'searching')
  assert.equal(count('destroy'), 1)
  t.mock.timers.tick(1500)
  assert.equal(count('scan'), 2)
  connect(t, l)
  assert.deepEqual(writes(), [[4, 0, 0, 0], [4, 0, 0, 0]])
})

test('gives up on a step without a result and starts over', (t) => {
  const l = link(t)
  world.scan({ dev_name: 'Glasses_1372', dev_addr: address })
  t.mock.timers.tick(12000)
  t.mock.timers.tick(1500)
  assert.equal(count('scan'), 2)
  assert.equal(l.state, 'searching')
})

test('tries pairing only after preparing without it has failed', (t) => {
  const l = link(t)
  const attempt = (status) => {
    world.scan({ dev_addr: address, service_uuid_array: [SERVICE] })
    world.connect({ connected: 0, connect_id: 7 })
    t.mock.timers.tick(50)
    world.prepare(99, status) // the documented form
  }
  attempt(-1)
  assert.equal(count('disconnect'), 1)
  t.mock.timers.tick(1500)
  attempt(0)
  assert.deepEqual(world.calls.filter((c) => c[0] === 'build').map((c) => c[1].pair), [false, true])
  assert.equal(l.state, 'ready')
})

test('stop releases everything and stays stopped', (t) => {
  const l = link(t)
  connect(t, l)
  l.stop()
  t.mock.timers.tick(60000)
  assert.equal(l.state, 'stopped')
  assert.equal(count('scan'), 1)
  assert.equal(count('disconnect'), 1)
})

test('the page: touches reach the glasses, modes switch, leaving disconnects', async (t) => {
  t.mock.timers.enable({ apis: ['setTimeout', 'setInterval'] })
  world.calls.length = 0
  let page
  globalThis.Page = (options) => { page = options }
  await import('../watch/page/index.js')
  page.build()
  connect(t, page.link)
  const surface = world.widgets.at(-1)
  const touch = (name, x, y) => surface.on[name]({ x: x * 466 / 480, y: y * 466 / 480 })
  touch('CLICK_DOWN', BACK.x, BACK.y)
  touch('CLICK_UP', BACK.x, BACK.y)
  world.complete()
  world.complete()
  assert.deepEqual(writes().at(-1), [5, 3, 0, 0])
  assert.equal(world.gesture(), true)
  touch('CLICK_DOWN', 315, 59)
  touch('CLICK_UP', 315, 59)
  world.complete()
  assert.deepEqual(writes().at(-1), [1, 0, 1, 0, 0, 0, 0]) // shows the pointer
  assert.equal(page.buttons.ok.widget.props.VISIBLE, false)
  assert.equal(page.touch[0].props.VISIBLE, true)
  // The lamp glows to green and back to nothing, but not under a finger
  const colors = []
  for (let i = 0; i < 24; i++) { t.mock.timers.tick(150); colors.push(page.lamp.props.MORE.color) }
  assert.equal(colors[11], 0x40ff5e)
  assert.equal(colors[23], 0x262626)
  touch('CLICK_DOWN', LAMP.x, LAMP.y)
  assert.deepEqual(writes().at(-1), [2, 6, 0, 0])
  t.mock.timers.tick(1500)
  assert.equal(page.lamp.props.MORE.color, 0x262626)
  touch('CLICK_UP', LAMP.x, LAMP.y)
  for (const c of [GEAR, PLUS]) { touch('CLICK_DOWN', c.x, c.y); touch('CLICK_UP', c.x, c.y) }
  assert.equal(page.speed.props.TEXT, '1.9')
  assert.equal(page.settings[0].props.VISIBLE, true)
  assert.equal(page.lamp.props.VISIBLE, false)
  touch('CLICK_DOWN', DONE.x, DONE.y); touch('CLICK_UP', DONE.x, DONE.y)
  const before = world.widgets.length
  touch('CLICK_DOWN', KEYS.x, KEYS.y)
  assert.equal(world.widgets.length, before)
  touch('CLICK_UP', KEYS.x, KEYS.y)
  assert.ok(page.keyboard && world.widgets.length > before)
  page.keyboard.close()
  page.keyboard = null
  for (const c of [GEAR, PLUS]) { touch('CLICK_DOWN', c.x, c.y); touch('CLICK_UP', c.x, c.y) }
  page.onDestroy() // leaving from the settings keeps the choice too
  assert.equal(world.files['pointer_speed.txt'], '2')
  assert.equal(page.link.state, 'stopped')
})

const decode = (packets) => {
  let text = ''
  const out = []
  for (const p of packets) {
    assert.ok(p.length <= 20)
    if (p[0] !== 0x10) continue
    if (p[1] === 7) { out.push('step' + p[3]); continue }
    if (p[1] === 3 || p[1] === 4) { out.push(p[1] === 3 ? 'DEL' : 'ENTER'); continue }
    if (p[3] >> 4 === 0) text = ''
    for (let i = 4; i < p.length; i += 2) text += String.fromCharCode(p[i] | (p[i + 1] << 8))
    if ((p[3] >> 4) + 1 === (p[3] & 15)) out.push(({ 1: '~', 2: '=', 5: '?', 6: '!' })[p[1]] + text)
  }
  return out
}

function keyboard(type) {
  world.widgets.length = 0
  let closed = false
  const k = openKeyboard({ type, onClose: () => { closed = true } })
  const surface = world.widgets[0]
  const at = (x, y) => ({ x: x * 466 / 480, y: y * 466 / 480 })
  // col, row of a key and the flick away from it
  const key = (col, row, dx = 0, dy = 0) => {
    const [x, y] = [44 + 98 * (col + 0.5), 108 + 68 * (row + 0.5)]
    surface.on.CLICK_DOWN(at(x, y))
    surface.on.MOVE(at(x + dx, y + dy))
    surface.on.CLICK_UP(at(x + dx, y + dy))
  }
  const face = (i) => world.widgets[3 + i * 2 + 1].props.MORE.text
  const close = () => { surface.on.CLICK_DOWN(at(240, 410)); surface.on.CLICK_UP(at(240, 410)) }
  return { k, key, face, close, surface, at, isClosed: () => closed }
}

test('the keyboard: kana by flick, voiced marks, English, finish, enter, delete', (t) => {
  t.mock.timers.enable({ apis: ['setTimeout'] })
  const sent = []
  const b = keyboard((op, text) => { sent.push(text === undefined ? op : `${op}:${text}`); return true })
  b.key(1, 0) // か
  b.key(0, 3) // ゛
  b.key(0, 0, 0, -40) // う
  assert.equal(b.face(15), '確定')
  b.key(3, 0) // delete
  b.key(3, 3) // finish
  assert.equal(b.face(15), '実行')
  b.key(3, 3) // enter
  b.key(3, 0) // delete in the field
  b.key(3, 2) // ABC
  b.key(1, 0, -40, 0) // b
  b.key(0, 3) // B
  b.key(3, 1) // space
  b.close()
  assert.deepEqual(sent, ['compose:か', 'compose:が', 'compose:がう', 'compose:が', 'commit:が', 'enter', 'deleteBack',
    'compose:b', 'compose:B', 'compose:B ', 'commit:B '])
  assert.ok(b.isClosed())
  assert.equal(world.widgets.length, 0)
  const again = keyboard(() => true)
  assert.equal(again.face(1), 'abc') // where it was left
  again.key(3, 2); again.key(3, 2)
  again.k.close()
})

test('the keyboard: held delete repeats, long text finishes itself, nothing is lost offline', (t) => {
  t.mock.timers.enable({ apis: ['setTimeout'] })
  const sent = []
  let online = true
  const b = keyboard((op, text) => { if (online) sent.push([op, text]); return online })
  for (let i = 0; i < 41; i++) b.key(0, 0)
  assert.deepEqual(sent.slice(-2), [['commit', 'あ'.repeat(40)], ['compose', 'あ']])
  b.key(0, 1)
  online = false
  b.k.connection('グラスを探しています')
  b.key(3, 3) // cannot finish now
  b.key(1, 0)
  online = true
  b.k.connection('')
  assert.deepEqual(sent.at(-1), ['compose', 'あたか'])
  sent.length = 0
  b.surface.on.CLICK_DOWN(b.at(387, 142))
  t.mock.timers.tick(450)
  for (let i = 0; i < 3; i++) t.mock.timers.tick(120)
  b.surface.on.CLICK_UP(b.at(387, 142))
  t.mock.timers.tick(5000)
  assert.deepEqual(sent.map(([op, text]) => text ?? op), ['あた', 'あ', '', 'deleteBack', 'deleteBack'])
  b.k.close()
})

test('text goes out whole, in order, and skips versions that are out of date', (t) => {
  const l = link(t)
  assert.equal(l.type('compose', 'あ'), false)
  connect(t, l)
  const long = 'あいうえおかきくけこabcdefg'
  l.type('compose', 'あ')
  l.type('compose', 'あい')
  l.type('compose', long)
  world.complete() // hello
  l.type('compose', long + 'h') // while the parts are under way
  l.type('commit', long + 'h')
  l.type('enter')
  l.type('deleteBack')
  for (let i = 0; i < 30; i++) world.complete()
  assert.deepEqual(decode(writes()), ['~' + long, '=' + long + 'h', 'ENTER', 'DEL'])
})

test('the keyboard: conversion', (t) => {
  t.mock.timers.enable({ apis: ['setTimeout'] })
  const sent = []
  const b = keyboard((op, text) => { sent.push(text === undefined ? op : `${op}:${text}`); return true })
  while (b.face(7) !== '空白' || b.face(12) !== '゛小') b.key(3, 2) // to kana
  b.key(3, 1) // nothing to convert: a space
  assert.deepEqual(sent.splice(0), ['compose: '])
  b.key(3, 3)
  b.key(1, 0)
  assert.equal(b.face(7), '変換')
  sent.length = 0
  b.key(3, 1)
  assert.deepEqual([3, 7, 12, 15].map(b.face), ['戻す', '次候補', '文節', '確定'])
  b.key(3, 1); b.key(3, 1, 0, -40) // next, previous
  b.key(0, 3); b.key(0, 3, -40); b.key(0, 3, 0, -40); b.key(0, 3, 40); b.key(0, 3, 0, 40)
  assert.deepEqual(sent.splice(0), ['convert:か', 'adjust:1', 'adjust:2',
    'adjust:3', 'adjust:4', 'adjust:6', 'adjust:3', 'adjust:5'])
  // Back to kana, once, however long the key is held.
  b.surface.on.CLICK_DOWN(b.at(387, 142))
  t.mock.timers.tick(3000)
  b.surface.on.CLICK_UP(b.at(387, 142))
  assert.deepEqual(sent.splice(0), ['compose:か'])
  assert.equal(b.face(3), '消す')
  b.key(3, 1)
  b.key(0, 0) // typing on accepts it
  b.key(3, 1)
  b.key(3, 3)
  assert.equal(b.face(15), '実行')
  b.key(2, 0)
  b.key(3, 1)
  b.k.connection('グラスを探しています') // the glasses forget the conversion
  b.k.connection('')
  b.key(3, 1)
  b.close()
  assert.deepEqual(sent, ['convert:か', 'finish:か', 'compose:あ', 'convert:あ', 'finish:あ',
    'compose:さ', 'convert:さ', 'compose:さ', 'convert:さ', 'finish:さ'])
})

test('conversion packets', (t) => {
  const l = link(t)
  connect(t, l)
  l.type('compose', 'かな') // out of date by the time it could go
  l.type('convert', 'かな')
  l.type('adjust', 1)
  l.type('finish', 'かな')
  for (let i = 0; i < 9; i++) world.complete()
  assert.deepEqual(decode(writes()), ['?かな', 'step1', '!かな'])
})
