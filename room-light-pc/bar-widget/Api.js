.pragma library

// Talks to the Room Light PC helper on this computer (127.0.0.1 only).
var BASE = "http://127.0.0.1:8766"
var HELPER_DOWN = "The Room Light helper on this PC is not running"

// cb(result) where result is the helper's JSON, or { ok: false, error } when
// the helper could not be reached at all.
function request(method, path, body, cb, timeoutMs) {
  var xhr = new XMLHttpRequest()
  var done = false
  function finish(result) {
    if (done) return
    done = true
    if (cb) cb(result)
  }
  xhr.onreadystatechange = function() {
    if (xhr.readyState !== XMLHttpRequest.DONE) return
    if (xhr.status === 0) return finish({ ok: false, helperDown: true, error: HELPER_DOWN })
    try { finish(JSON.parse(xhr.responseText)) }
    catch (e) { finish({ ok: false, error: HELPER_DOWN }) }
  }
  xhr.open(method, BASE + path)
  if (timeoutMs) xhr.timeout = timeoutMs
  xhr.ontimeout = function() { finish({ ok: false, error: "The Room Light helper did not answer" }) }
  if (body !== undefined && body !== null) {
    xhr.setRequestHeader("Content-Type", "application/json")
    xhr.send(JSON.stringify(body))
  } else {
    xhr.send()
  }
}

function percent(level) {
  return Math.round((level || 0) * 100 / 255)
}

// Bulb glyphs from the bar's icon font.
var BULB_ON = String.fromCodePoint(0xF0335)
var BULB_OFF = String.fromCodePoint(0xF0336)
