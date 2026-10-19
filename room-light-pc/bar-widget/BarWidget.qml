import QtQuick
import Quickshell
import Quickshell.Io
import qs.Commons
import qs.Ui
import "Api.js" as Api

// Light bulb in the bar for the Bluetooth room light. Bright when the light is
// on, dim when it is off or the phone cannot be reached; the tooltip says why.
// Click opens Panel.qml (on/off, brightness, favourite colours, whites, or the
// first-time setup). Everything goes through the local helper (Api.js).
BarWidget {
  id: root
  moduleName: "admin.roomlight"

  // Last answer from the helper's /bar: { ok, configured, error, state, lit, tooltip, phone }
  property var status: null
  readonly property bool lit: status ? status.lit === true : false
  readonly property bool configured: status ? status.configured === true : false
  readonly property string tooltip: status ? (status.tooltip || "") : "Room light: starting…"
  property bool busy: false

  readonly property string screenName: {
    var w = button.QsWindow.window
    return w && w.screen ? w.screen.name : ""
  }

  function poll() {
    if (busy) return
    busy = true
    var watch = panelLoader.item && panelLoader.item.opened
    Api.request("GET", "/bar" + (watch ? "?watch=1" : ""), null, function(r) {
      root.busy = false
      if (r.helperDown || r.lit === undefined) {
        root.status = { ok: false, configured: root.configured, error: r.error, state: root.status ? root.status.state : null,
                        lit: false, tooltip: "Room light: " + r.error }
      } else {
        root.status = r
      }
    }, 9000)
  }

  Timer {
    id: pollTimer
    interval: root.opened ? 2000 : 5000
    repeat: true
    running: true
    triggeredOnStart: true
    onTriggered: root.poll()
  }

  // ---- panel plumbing (same pattern as the built-in panels) ----
  function injectPanel() {
    var target = panelLoader.item
    if (!target) return
    if ("bar" in target) target.bar = root.bar
    if ("settings" in target) target.settings = root.settings
    if ("anchorItem" in target) target.anchorItem = button
    if ("hostWidget" in target) target.hostWidget = root
  }

  function togglePanel() {
    if (panelLoader.item && panelLoader.item.toggle) panelLoader.item.toggle()
  }

  readonly property bool opened: panelLoader.item ? panelLoader.item.opened === true : false

  function open() {
    if (panelLoader.item && panelLoader.item.openFromHotkey) panelLoader.item.openFromHotkey()
  }

  function close() {
    if (panelLoader.item && panelLoader.item.close) panelLoader.item.close()
  }

  readonly property bool popoutSwitchClosing: panelLoader.item ? panelLoader.item.popoutSwitchClosing === true : false

  function closeForPopoutSwitch() {
    if (panelLoader.item) panelLoader.item.closeForPopoutSwitch()
  }

  // Opens the panel on one monitor only. `quiet` leaves keyboard focus alone
  // (used to look at the panel on a test screen without taking the keyboard).
  function openOnScreen(name, quiet) {
    if (root.screenName !== name || !panelLoader.item) return
    panelLoader.item.quiet = quiet === true
    panelLoader.item.openFromHotkey()
  }

  function closeQuietly() {
    if (panelLoader.item) { panelLoader.item.close(); panelLoader.item.quiet = false }
  }

  function peers() {
    return root.bar && typeof root.bar.moduleWidgets === "function" ? root.bar.moduleWidgets(root.moduleName) : [root]
  }

  IpcHandler {
    target: "admin.roomlight"
    function refresh(): void { root.broadcast("poll") }
    function openOn(screen: string): void {
      var items = root.peers()
      for (var i = 0; i < items.length; i++) if (items[i].openOnScreen) items[i].openOnScreen(screen, false)
    }
    function peekOn(screen: string): void {
      var items = root.peers()
      for (var i = 0; i < items.length; i++) if (items[i].openOnScreen) items[i].openOnScreen(screen, true)
    }
    function closeAll(): void { root.broadcast("closeQuietly") }
  }

  implicitWidth: button.implicitWidth
  implicitHeight: button.implicitHeight

  onBarChanged: injectPanel()
  onSettingsChanged: injectPanel()

  Loader {
    id: panelLoader
    active: true
    source: Qt.resolvedUrl("Panel.qml")
    visible: false
    onLoaded: {
      root.injectPanel()
      Qt.callLater(root.injectPanel)
    }
  }

  WidgetButton {
    id: button
    anchors.fill: parent
    bar: root.bar
    text: root.lit ? Api.BULB_ON : Api.BULB_OFF
    dimmed: !root.lit
    active: root.opened
    useActiveColor: false
    horizontalMargin: 8.75
    verticalPadding: 8.75
    tooltipText: root.tooltip

    onPressed: function(b) { root.togglePanel() }
  }
}
