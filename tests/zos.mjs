// Stand-ins for the @zos modules, so that the watch app runs in Node.
import { registerHooks } from 'node:module'

export const world = { calls: [], widgets: [], handlers: {}, scan: null, connect: null, prepare: null, complete: null, build: true }
globalThis.__world = world

const sources = {
  ble: `const w = globalThis.__world
    const log = (n, r) => (...a) => { w.calls.push([n, ...a]); return r }
    export const mstStartScan = (f) => { w.calls.push(['scan']); w.scan = f; return true }
    export const mstStopScan = log('stopScan', true)
    export const mstConnect = (a, f) => { w.calls.push(['connect', a]); w.connect = f; return true }
    export const mstDisconnect = log('disconnect', true)
    export const mstOnPrepare = (f) => { w.prepare = f; return true }
    export const mstOnCharaWriteComplete = (f) => { w.complete = f; return true }
    export const mstBuildProfile = (p) => { w.calls.push(['build', p]); return w.build }
    export const mstWriteCharacteristic = (p, u, d, n) => { w.calls.push(['write', p, u, [...new Uint8Array(d)], n]) }
    export const mstOffAllCb = log('offAll')
    export const mstDestroyProfileInstance = log('destroy')`,
  ui: `const w = globalThis.__world
    const names = new Proxy({}, { get: (_, k) => k })
    export const widget = names, align = names, prop = names, event = names
    export const createWidget = (type, options) => {
      const x = { type, options, props: {}, on: {}, setProperty(k, v) { this.props[k] = k === 'MORE' ? { ...this.props[k], ...v } : v }, setEnable() {}, addEventListener(k, f) { this.on[k] = f } }
      w.widgets.push(x); return x }
    export const deleteWidget = (x) => { w.widgets.splice(w.widgets.indexOf(x), 1) }`,
  fs: `const f = globalThis.__world.files = {}
    export const readFileSync = ({ path }) => { if (!(path in f)) throw new Error('no file'); return f[path] }
    export const writeFileSync = ({ path, data }) => { f[path] = data }`,
  utils: `export const px = (n) => Math.round(n * 466 / 480)`,
  interaction: `export const onGesture = (o) => { globalThis.__world.gesture = o.callback }; export const offGesture = () => {}`,
  display: `const f = () => {}
    export { f as setPageBrightTime, f as resetPageBrightTime, f as pauseDropWristScreenOff, f as resetDropWristScreenOff, f as setWakeUpRelaunch }`,
}

registerHooks({
  resolve: (name, context, next) =>
    name.startsWith('@zos/') ? { url: 'zos:' + name.slice(5), shortCircuit: true } : next(name, context),
  load: (url, context, next) =>
    url.startsWith('zos:') ? { format: 'module', source: sources[url.slice(4)], shortCircuit: true } : next(url, context),
})
