// Flick keyboard for the round 480-wide layout, from the author's LUNA mini app.
//
// The text being typed is shown on the glasses as it grows, still unfinished; 確定 finishes
// it. With nothing unfinished, 消す and 実行 act on the text field itself.
//
// 変換 has the glasses convert it to kanji. They show the candidates; nothing comes back to
// the watch, which only knows that a conversion is going on and which keys to offer for it.
//
// One full-screen black rectangle takes every touch; the keys above it only
// draw (setEnable(false)). So a flick never loses its release by leaving a
// key, and touch coordinates mean the same whether they are relative to the
// widget or to the screen.
import { createWidget, deleteWidget, widget, align, prop, event } from '@zos/ui'
import { px } from '@zos/utils'

// Each key: characters for tap, left, up, right, down.
const LAYOUTS = {
  kana: ['あいうえお', 'かきくけこ', 'さしすせそ', 'たちつてと', 'なにぬねの', 'はひふへほ',
    'まみむめも', 'や「ゆ」よ', 'らりるれろ', 'MOD', 'わをんー〜', '、。？！…'],
  abc: ['@-_/:', 'abc', 'def', 'ghi', 'jkl', 'mno', 'pqrs', 'tuv', 'wxyz', 'MOD', '\'"()', '.,?!'],
  num: ['1', '2', '3', '4', '5', '6', '7', '8', '9', '-+*/=', '0', '.,:%¥'],
}
const NEXT = { kana: 'abc', abc: 'num', num: 'kana' }
const MODE_LABEL = { kana: 'ABC', abc: '123', num: 'かな' }
const FUNCS = ['DEL', 'SPACE', 'MODE', 'SEND']
// The modifier key turns the last character into the next one in its ring.
const RINGS = ['あぁ', 'いぃ', 'うぅゔ', 'えぇ', 'おぉ', 'かが', 'きぎ', 'くぐ', 'けげ', 'こご',
  'さざ', 'しじ', 'すず', 'せぜ', 'そぞ', 'ただ', 'ちぢ', 'つっづ', 'てで', 'とど',
  'はばぱ', 'ひびぴ', 'ふぶぷ', 'へべぺ', 'ほぼぽ', 'やゃ', 'ゆゅ', 'よょ', 'わゎ']

const GRID = { x: 44, y: 108, w: 98, h: 68 }
const CLOSE = { x: 165, y: 386, w: 150, h: 50 }
const FLICK = 26
const MAX_CHARS = 40 // unfinished; a longer text goes on after finishing it by itself
const REPEAT_AFTER = 450
const REPEAT_EVERY = 120
const VISIBLE_CHARS = 10
// While converting, two keys take flicks of their own: [step, guide] for tap, left, up, right, down.
const NEXT_CANDIDATE = [1, '次の候補']
const STEPS = {
  SPACE: { guide: '↑ 前の候補', flicks: [NEXT_CANDIDATE, NEXT_CANDIDATE, [2, '前の候補'], NEXT_CANDIDATE, NEXT_CANDIDATE] },
  MOD: { guide: '←→移動 ↑↓長さ', flicks: [[3, '次の文節'], [4, '前の文節'], [6, '短く'], [3, '次の文節'], [5, '長く']] },
}

export function modify(ch) {
  const ring = RINGS.find((r) => r.indexOf(ch) >= 0)
  if (ring) return ring[(ring.indexOf(ch) + 1) % ring.length]
  const upper = ch.toUpperCase()
  return ch === upper ? ch.toLowerCase() : upper
}

// The key under a point: { col, row }, 'CLOSE' or null.
export function keyAt(x, y) {
  if (x >= CLOSE.x && x < CLOSE.x + CLOSE.w && y >= CLOSE.y) return 'CLOSE'
  const col = Math.floor((x - GRID.x) / GRID.w)
  const row = Math.floor((y - GRID.y) / GRID.h)
  return col >= 0 && col < 4 && row >= 0 && row < 4 ? { col, row } : null
}

// 0 tap, 1 left, 2 up, 3 right, 4 down.
export function direction(dx, dy) {
  if (Math.abs(dx) < FLICK && Math.abs(dy) < FLICK) return 0
  if (Math.abs(dx) >= Math.abs(dy)) return dx < 0 ? 1 : 3
  return dy < 0 ? 2 : 4
}

let lastMode = 'kana'

// type(op, text) sends to the glasses and returns whether that was possible.
export function openKeyboard({ type, onClose }) {
  let text = ''
  const all = []
  const keys = []
  const scale = px(480) / 480
  let mode = lastMode
  let repeating = null
  let notice = ''
  let converting = false
  let press = null
  let closed = false

  const box = (x, y, w, h) => ({ x: px(x), y: px(y), w: px(w), h: px(h) })
  const add = (type, options) => {
    const w = createWidget(type, options)
    if (all.length) w.setEnable(false)
    all.push(w)
    return w
  }
  const label = (area, size, color, value) => add(widget.TEXT, {
    ...area, color, text_size: px(size),
    align_h: align.CENTER_H, align_v: align.CENTER_V, text: value,
  })

  const touch = add(widget.FILL_RECT, { ...box(0, 0, 480, 480), color: 0x000000 })
  const guide = label(box(130, 18, 220, 38), 24, 0x8fb8ff, '')
  const line = label(box(75, 60, 330, 44), 30, 0xffffff, '')
  for (let i = 0; i < 16; i++) {
    const col = i % 4
    const row = Math.floor(i / 4)
    const area = box(GRID.x + col * GRID.w + 3, GRID.y + row * GRID.h + 3, GRID.w - 6, GRID.h - 6)
    const base = col < 3 ? 0x2b2f38 : row === 3 ? 0x2a5fc0 : 0x454b57
    const back = add(widget.FILL_RECT, { ...area, radius: px(14), color: base })
    keys.push({ back, base, area, face: label(area, col < 3 ? 32 : 26, 0xffffff, '') })
  }
  add(widget.FILL_RECT, { ...box(CLOSE.x, CLOSE.y, CLOSE.w, CLOSE.h), radius: px(25), color: 0x333333 })
  label(box(CLOSE.x, CLOSE.y, CLOSE.w, CLOSE.h), 26, 0xdddddd, 'とじる')

  const charsOf = (k) => (k.col < 3 ? LAYOUTS[mode][k.row * 3 + k.col] : FUNCS[k.row])
  const special = (c) => c === 'MOD' || FUNCS.indexOf(c) >= 0

  const drawLine = () => {
    const tail = text.length > VISIBLE_CHARS ? '…' + text.slice(-VISIBLE_CHARS) : text
    line.setProperty(prop.MORE, {
      color: converting ? 0x8fb8ff : text ? 0xffffff : 0x777777,
      text: converting ? tail : text ? tail + '|' : notice || '文字を入力',
    })
    drawKeys()
  }
  // Only the labels that changed.
  const drawKeys = () => keys.forEach((key, i) => {
    const c = charsOf({ col: i % 4, row: Math.floor(i / 4) })
    const names = {
      MOD: converting ? '文節' : mode === 'kana' ? '゛小' : 'a/A',
      DEL: converting ? '戻す' : '消す',
      SPACE: converting ? '次候補' : canConvert() ? '変換' : '空白',
      MODE: MODE_LABEL[mode],
      SEND: text ? '確定' : '実行',
    }
    const name = names[c] || (mode === 'abc' && c.length > 2 ? c.slice(0, 3) : c[0])
    if (name === key.name) return
    key.name = name
    key.face.setProperty(prop.MORE, { text: name })
  })
  const canConvert = () => mode === 'kana' && text !== ''
  const drawGuide = (chars, dir) => {
    const marks = ['', '←', '↑', '→', '↓']
    guide.setProperty(prop.MORE, {
      text: !chars ? '' : dir ? chars[dir] || '' : chars.split('').slice(1).map((c, i) => marks[i + 1] + c).join(' '),
    })
  }
  const light = (k, on) => {
    const key = keys[k.row * 4 + k.col]
    key.back.setProperty(prop.MORE, { ...key.area, radius: px(14), color: on ? 0x5a7fd0 : key.base })
  }

  const close = () => {
    if (closed) return
    closed = true
    clearTimeout(repeating)
    all.reverse().forEach((w) => deleteWidget(w))
  }
  const finish = () => {
    if (!text || !type(converting ? 'finish' : 'commit', text)) return
    text = ''
    converting = false
  }
  const change = (value) => {
    text = value
    converting = false
    type('compose', text)
  }
  const run = (c) => {
    if (c === 'DEL') {
      if (converting) change(text)
      else if (text) change(text.slice(0, -1))
      else type('deleteBack')
    } else if (c === 'SPACE') {
      if (canConvert()) converting = type('convert', text)
      else insert(' ')
    } else if (c === 'MOD') { if (text) change(text.slice(0, -1) + modify(text.slice(-1))) }
    else if (c === 'MODE') mode = lastMode = NEXT[mode]
    else if (c === 'SEND') {
      if (text) finish()
      else type('enter')
    }
    drawLine()
  }
  const insert = (c) => {
    if (converting || text.length >= MAX_CHARS) finish()
    if (text.length < MAX_CHARS) change(text + c)
  }
  const repeat = (c, ms) => {
    repeating = setTimeout(() => {
      run(c)
      repeat(c, REPEAT_EVERY)
    }, ms)
  }

  const at = (info) => ({ x: info.x / scale, y: info.y / scale })
  touch.addEventListener(event.CLICK_DOWN, (info) => {
    const p = at(info)
    const key = keyAt(p.x, p.y)
    if (!key) return
    press = { ...p, last: p, key }
    if (key === 'CLOSE') return
    light(key, true)
    const chars = charsOf(key)
    if (!special(chars)) drawGuide(chars, 0)
    else if (converting && STEPS[chars]) guide.setProperty(prop.MORE, { text: STEPS[chars].guide })
    else if (chars === 'DEL') { // at once, and again while held
      const undo = converting
      run(chars)
      if (!undo) repeat(chars, REPEAT_AFTER)
    }
  })
  touch.addEventListener(event.MOVE, (info) => {
    if (!press) return
    press.last = at(info)
    if (press.key === 'CLOSE') return
    const chars = charsOf(press.key)
    const dir = direction(press.last.x - press.x, press.last.y - press.y)
    if (!special(chars)) drawGuide(chars, dir)
    else if (converting && STEPS[chars]) {
      guide.setProperty(prop.MORE, { text: dir ? STEPS[chars].flicks[dir][1] : STEPS[chars].guide })
    }
  })
  const release = (p) => {
    if (!press) return
    const { key, x, y } = press
    press = null
    clearTimeout(repeating)
    if (key === 'CLOSE') {
      if (keyAt(p.x, p.y) !== 'CLOSE') return
      finish()
      close()
      onClose()
      return
    }
    light(key, false)
    drawGuide('', 0)
    const chars = charsOf(key)
    if (special(chars)) {
      if (converting && STEPS[chars]) type('adjust', STEPS[chars].flicks[direction(p.x - x, p.y - y)][0])
      else if (chars !== 'DEL') run(chars)
      return
    }
    // A direction with no character on it types nothing.
    const c = chars[direction(p.x - x, p.y - y)]
    if (c) insert(c)
    drawLine()
  }
  touch.addEventListener(event.CLICK_UP, (info) => release(at(info)))
  touch.addEventListener(event.MOVE_OUT, () => { if (press) release(press.last) })

  drawLine()
  return {
    close,
    // Shown while nothing is typed. After a reconnection the glasses get the text again.
    connection: (message) => {
      notice = message
      converting = false // the glasses ended it
      if (!message && text) type('compose', text)
      drawLine()
    },
  }
}
