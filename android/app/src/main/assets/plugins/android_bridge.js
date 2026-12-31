// Libra 1.5 (Android): the __native functions that Asabunko's host.js, lnreader.js and paperback.js expect
// (on iOS they come from JSRuntime.swift), built on the Kotlin functions in __android (PluginJs.kt).
// Copyright (C) 2026 John Saad. GPL-3.0-or-later. Every request goes through Libra's plugin guard in Kotlin.
(function () {
  'use strict';
  const A = globalThis.__android;
  // QuickJS hands an ArrayBuffer to Kotlin as a byte array, so typed arrays are copied into one first.
  const utf8 = (s) => { const t = unescape(encodeURIComponent(String(s))); const b = new Uint8Array(t.length); for (let i = 0; i < t.length; i++) b[i] = t.charCodeAt(i); return b.buffer; };
  const ab = (v) => {
    if (v === undefined || v === null) return null;
    if (v instanceof ArrayBuffer) return v;
    if (ArrayBuffer.isView(v)) return v.buffer.slice(v.byteOffset, v.byteOffset + v.byteLength);
    return utf8(v);
  };
  globalThis.__native = {
    fetch: (id, url, method, headers, body) => A.fetch(id, String(url), String(method || 'GET'), JSON.stringify(headers || {}), ab(body)),
    decode: (bytes, label) => A.decode(ab(bytes) || new ArrayBuffer(0), String(label || 'utf-8')),
    encode: (text, label) => A.encode(String(text), String(label || 'utf-8')),
    timer: (id, ms) => A.timer(id, Math.max(0, Number(ms) || 0)),
    log: (m) => A.log(String(m)),
  };
  globalThis.__androidFetchDone = (id, error, status, url, headers, body) =>
    globalThis.__fetchDone(id, error, status, url, JSON.parse(headers || '{}'), body || new ArrayBuffer(0), []);
  // Runs a function by its source text with JSON arguments; the answer goes back to Kotlin as JSON text.
  globalThis.__androidInvoke = (id, fn, args) => {
    let target;
    // The answer goes to Kotlin as UTF-8 bytes, so text outside the basic plane (emoji) arrives whole.
    const fail = (e) => A.done(id, false, utf8(String((e && e.message) || e)));
    try { target = (0, eval)('(' + fn + ')'); } catch (e) { fail(e); return; }
    let promise;
    try { promise = globalThis.__invoke(target, ...JSON.parse(args)); } catch (e) { fail(e); return; }
    promise.then((v) => A.done(id, true, utf8(String(v))), fail);
  };
  // The extra natives of Paperback 0.9 extensions.
  globalThis.__androidPaperback = () => Object.assign(globalThis.__native, {
    userAgent: () => A.pbUserAgent(),
    stateGet: (key, secure) => { const v = A.pbStateGet(String(key), !!secure); return v === '\u0000' ? null : v; },
    stateSet: (key, value, secure) => A.pbStateSet(String(key), value === null || value === undefined ? '\u0000' : String(value), !!secure),
    stateReset: () => A.pbStateReset(),
    base64Encode: (v) => A.pbBase64Encode(ab(v) || new ArrayBuffer(0)),
    base64Decode: (text) => { const r = A.pbBase64Decode(String(text)); return r === '\u0000' ? null : r; },
    digest: (name, v, hex) => (hex ? A.pbDigestHex(String(name), ab(v) || new ArrayBuffer(0)) : A.pbDigest(String(name), ab(v) || new ArrayBuffer(0))),
    aes: (name, encrypt, key, iv, data, extra) => { const r = A.pbAes(String(name), !!encrypt, ab(key), ab(iv), ab(data), ab(extra)); return r && r.byteLength !== undefined && r.byteLength >= 0 ? r : null; },
    decodeEntities: (text) => A.pbEntities(String(text)),
    random: (n) => A.pbRandom(Number(n) || 0),
    uuid: () => A.pbUuid(),
    // A web view would load pages outside the plugin guard, so it is refused, as on iOS.
    webView: () => Promise.reject(new Error('Web views are off for plugins in Libra (licensed sources only).')),
  });
})();
