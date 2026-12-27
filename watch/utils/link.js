// The Bluetooth LE connection to the glasses. The watch is the central: it looks for the
// service, connects, and writes one packet per command.
import * as ble from '@zos/ble'
import { COMMANDS } from './pad.js'

const SERVICE = '3786dafe-0f28-4143-ad53-dd109f43f00c'
const CHARACTERISTIC = 'f1c90f8a-af67-4a8e-b982-522b6a575722'
const STEP_TIMEOUT = 12000 // scanning, connecting or preparing without a result
const WRITE_TIMEOUT = 100 // go on without the confirmation, so that the pointer stays smooth
// Text waits longer for the confirmation: a lost letter matters more than a late one.
const TEXT_TIMEOUT = 250
const RETRY_AFTER = 1500
const MAX_QUEUE = 4 // when the glasses are slow, old presses are worth less than new ones

// [type][held buttons][1 = move][int16 LE dx][int16 LE dy]
const mouse = (held, dx, dy) => [0x01, held, 0x01, dx & 0xff, (dx >> 8) & 0xff, dy & 0xff, (dy >> 8) & 0xff]
const TEXT = 0x10
const OPS = { compose: 1, commit: 2, deleteBack: 3, enter: 4, convert: 5, finish: 6, adjust: 7 }
const UNITS = 8 // UTF-16 units per packet: 20 bytes are the most that always fit

// [0x10][op][message id][part << 4 | parts][UTF-16 LE], for adjust: [0x10][op][message id][step]
export function textPackets(op, id, text) {
  if (op === 'adjust') return [[TEXT, OPS[op], id, text]]
  const parts = Math.max(1, Math.ceil(text.length / UNITS))
  const packets = []
  for (let part = 0; part < parts; part++) {
    const packet = [TEXT, OPS[op], id, (part << 4) | parts]
    for (const unit of text.slice(part * UNITS, (part + 1) * UNITS).split('')) {
      const code = unit.charCodeAt(0)
      packet.push(code & 0xff, code >> 8)
    }
    packets.push(packet)
  }
  return packets
}

const plain = (uuid) => String(uuid).toLowerCase().replace(/[^0-9a-f]/g, '')

export class Link {
  // onState: 'searching' | 'connecting' | 'ready' | 'stopped'
  constructor(onState) {
    this.onState = onState
    this.state = 'stopped'
    this.pair = false
    this.message = 0
    this.clear()
  }

  clear() {
    this.connectId = null
    this.profile = null
    this.queue = []
    this.writing = false
    this.address = null
  }

  setState(state) {
    this.state = state
    this.onState(state)
  }

  start() {
    this.running = true
    this.scan()
  }

  stop() {
    this.running = false
    this.release()
    this.setState('stopped')
  }

  // Restarts everything unless the current step has finished in time.
  watchdog(ms) {
    clearTimeout(this.timer)
    this.timer = setTimeout(() => this.retry(), ms)
  }

  retry() {
    if (!this.running) return
    this.release()
    this.setState('searching')
    this.timer = setTimeout(() => this.scan(), RETRY_AFTER)
  }

  release() {
    clearTimeout(this.timer)
    clearTimeout(this.writeTimer)
    if (this.scanning) ble.mstStopScan()
    this.scanning = false
    ble.mstOffAllCb()
    if (this.profile !== null) ble.mstDestroyProfileInstance(this.profile)
    const id = this.connectId
    this.clear()
    if (id !== null) ble.mstDisconnect(id)
  }

  scan() {
    if (!this.running) return
    this.setState('searching')
    this.watchdog(STEP_TIMEOUT)
    this.scanning = true
    const ok = ble.mstStartScan((found) => {
      if (!this.scanning) return
      const services = (found.service_uuid_array || []).map(plain)
      // The name is for watches that report the long UUID in some other form.
      if (!services.includes(plain(SERVICE)) && !/^Glasses_/.test(found.dev_name || '')) return
      this.scanning = false
      ble.mstStopScan()
      this.connect(found.dev_addr)
    })
    if (!ok) this.watchdog(RETRY_AFTER)
  }

  connect(address) {
    this.address = address
    this.setState('connecting')
    this.watchdog(STEP_TIMEOUT)
    const ok = ble.mstConnect(address, (result) => {
      if (this.address !== address) return // from an attempt given up before
      if (result.connected !== 0) {
        this.connectId = null
        return this.retry()
      }
      this.connectId = result.connect_id
      this.prepare()
    })
    if (!ok) this.watchdog(RETRY_AFTER)
  }

  prepare() {
    // Documented as (profile, status); real watches pass one object.
    ble.mstOnPrepare((first, second) => {
      const { profile, status } = typeof first === 'object' ? first : { profile: first, status: second }
      if (status !== 0) {
        this.pair = !this.pair // the other way next time
        return this.retry()
      }
      clearTimeout(this.timer)
      this.profile = profile
      this.setState('ready')
      this.send('hello')
    })
    ble.mstOnCharaWriteComplete(() => this.written())
    const characteristics = [{ uuid: CHARACTERISTIC, permission: 32, desc: 0, len: 0, list: [] }]
    const services = [{ uuid: SERVICE, permission: 0, len1: 1, len2: 1, list: characteristics }]
    const id = this.connectId
    // The library this follows (easy-ble) waits a moment here too.
    setTimeout(() => {
      if (this.connectId !== id) return
      const ok = ble.mstBuildProfile({
        pair: this.pair,
        id,
        profile: 'RokidPad',
        dev: this.address,
        len: 1,
        list: [{ uuid: true, size: 1, len: 1, list: services }],
      })
      if (!ok) this.retry()
    }, 50)
  }

  send(name) {
    if (this.state !== 'ready') return
    if (this.queue.length >= MAX_QUEUE) {
      const oldest = this.queue.findIndex((entry) => entry.name)
      if (oldest >= 0) this.queue.splice(oldest, 1)
    }
    this.push({ name, packet: COMMANDS[name] })
  }

  // Movement that is still waiting is sent as one packet. (0, 0) shows the pointer.
  move(dx, dy) {
    if (this.state !== 'ready') return
    const last = this.queue[this.queue.length - 1]
    if (last && last.move) {
      last.move[0] += dx
      last.move[1] += dy
    } else {
      this.push({ move: [dx, dy] })
    }
  }

  click() {
    if (this.state !== 'ready') return
    this.push({ packet: mouse(1, 0, 0) })
    this.push({ packet: mouse(0, 0, 0) })
  }

  // Text from the keyboard. op: 'compose', 'commit', 'convert' and 'finish' carry the whole
  // unfinished text, 'deleteBack' and 'enter' none, 'adjust' the number of a step. Returns whether it is on its way.
  type(op, text = '') {
    if (this.state !== 'ready') return false
    const last = this.queue[this.queue.length - 1]
    // What is still waiting is out of date as soon as there is a newer text.
    if (last && last.op === 'compose' && ['compose', 'commit', 'convert', 'finish'].includes(op)) this.queue.pop()
    this.push({ op, text })
    return true
  }

  push(entry) {
    this.queue.push(entry)
    this.write()
  }

  // One write at a time.
  write() {
    if (this.writing || !this.queue.length) return
    this.writing = true
    let { packet, move, op, text } = this.queue.shift()
    if (move) packet = mouse(0, move[0], move[1])
    if (op) {
      this.message = (this.message + 1) & 0xff
      const packets = textPackets(op, this.message, text).map((part) => ({ packet: part }))
      packet = packets.shift().packet
      this.queue.unshift(...packets)
    }
    const data = new Uint8Array(packet).buffer
    this.writeTimer = setTimeout(() => this.written(), packet[0] === TEXT ? TEXT_TIMEOUT : WRITE_TIMEOUT)
    ble.mstWriteCharacteristic(this.profile, CHARACTERISTIC, data, data.byteLength)
  }

  written() {
    clearTimeout(this.writeTimer)
    this.writing = false
    this.write()
  }
}
