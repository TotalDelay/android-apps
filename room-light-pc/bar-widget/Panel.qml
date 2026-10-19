import QtQuick
import QtQuick.Controls
import Quickshell
import Quickshell.Wayland
import qs.Commons
import qs.Ui
import "Api.js" as Api

// Pop-out for the room light bulb: on/off, brightness, the 8 favourite
// colours from the phone app, Warm white and Cool white. The first time (or
// after "Change phone") it shows the setup step instead: pick the phone and
// type the code shown in the Room Light app.
Panel {
  id: root
  moduleName: "admin.roomlight"
  ipcTarget: "admin.roomlight.panel"
  manageIpc: false

  property var anchorItem: null
  property var hostWidget: null
  readonly property var barIdentity: hostWidget || root
  // true: open without taking the keyboard (looking at it on a test screen)
  property bool quiet: false

  readonly property color foreground: bar ? bar.foreground : Color.foreground
  readonly property color dim: Qt.darker(foreground, 1.55)
  readonly property color urgent: bar ? bar.urgent : Color.urgent
  readonly property string fontFamily: bar ? bar.fontFamily : Style.font.family

  readonly property var status: hostWidget ? hostWidget.status : null
  readonly property var lightState: status && status.state ? status.state : ({})
  readonly property bool configured: status ? status.configured === true : false
  readonly property bool reachable: status ? status.ok === true : false
  readonly property bool isOn: lightState.on === true
  readonly property string errorText: status && status.error && configured ? status.error : ""

  property var favorites: null
  property bool changingPhone: false
  readonly property bool setupMode: hostWidget !== null && status !== null && (!configured || changingPhone)

  // command feedback
  property string commandError: ""
  property bool pendingPower: false
  property var pendingOn: null

  // ---- helper calls ---------------------------------------------------------

  function loadFavorites(fresh) {
    if (!configured) return
    Api.request("GET", "/favorites" + (fresh ? "?fresh=1" : ""), null, function(r) {
      if (r.ok && r.favorites) root.favorites = r.favorites
    }, 9000)
  }

  function send(path, body) {
    commandError = ""
    Api.request("POST", path, body, function(r) {
      if (path === "/power") { root.pendingPower = false; root.pendingOn = null }
      if (!r.ok) root.commandError = r.error || "Something went wrong"
      if (root.hostWidget) root.hostWidget.poll()
    }, 12000)
  }

  function setPower(on) {
    pendingPower = true
    pendingOn = on
    send("/power", { on: on })
  }

  // Brightness: send the newest value at most every 150 ms while dragging.
  property int brightnessToSend: 0
  Timer {
    id: brightnessTimer
    interval: 150
    onTriggered: if (root.brightnessToSend > 0) { root.send("/brightness", { level: root.brightnessToSend }); root.brightnessToSend = 0 }
  }
  function queueBrightness(level, now) {
    brightnessToSend = Math.max(1, Math.min(255, Math.round(level)))
    if (now) { brightnessTimer.stop(); brightnessTimer.triggered() }
    else if (!brightnessTimer.running) brightnessTimer.start()
  }

  // ---- setup ------------------------------------------------------------------

  property var phones: []
  property string tailscaleError: ""
  property string chosenAddress: ""
  property string chosenName: ""
  property bool setupBusy: false
  property string setupError: ""

  function loadSetup() {
    Api.request("GET", "/setup", null, function(r) {
      if (!r.ok) { root.setupError = r.error || ""; return }
      root.phones = r.phones || []
      root.tailscaleError = r.tailscaleError || ""
      if (!root.chosenAddress) {
        if (r.address) { root.chosenAddress = r.address; root.chosenName = r.name || "" }
        else if (root.phones.length === 1) { root.chosenAddress = root.phones[0].address; root.chosenName = root.phones[0].name }
      }
    }, 9000)
  }

  function connect() {
    var address = addressField.text.trim() !== "" ? addressField.text.trim() : chosenAddress
    var code = codeField.text.trim()
    if (address === "") { setupError = "Pick your phone or type its Tailscale address"; return }
    if (code === "") { setupError = "Type the code shown in the Room Light app"; return }
    setupBusy = true
    setupError = ""
    Api.request("POST", "/setup", { address: address, code: code, name: addressField.text.trim() !== "" ? "" : chosenName }, function(r) {
      root.setupBusy = false
      if (!r.ok) { root.setupError = r.error || "Could not connect"; return }
      codeField.text = ""
      addressField.text = ""
      root.changingPhone = false
      root.favorites = null
      if (root.hostWidget) root.hostWidget.poll()
      Qt.callLater(function() { root.loadFavorites(true) })
    }, 20000)
  }

  // ---- open / close -------------------------------------------------------------

  function refreshAll() {
    if (hostWidget) hostWidget.poll()
    loadFavorites(true)
    if (setupMode) loadSetup()
  }

  function open() { refreshAll(); root.controller.show() }
  function openFromHotkey() { refreshAll(); root.controller.show() }
  function close() { root.controller.hide(); changingPhone = false; commandError = ""; setupError = "" }
  function toggle() { if (root.opened) root.close(); else root.openFromHotkey() }

  function switchPanel(direction) {
    if (root.bar && typeof root.bar.switchPanelFrom === "function")
      return root.bar.switchPanelFrom(root.barIdentity, direction)
    return false
  }

  onConfiguredChanged: if (configured && !favorites) loadFavorites(true)
  onSetupModeChanged: if (setupMode && opened) loadSetup()
  onOpenedChanged: if (opened && !quiet) Qt.callLater(function() {
    if (root.setupMode) codeField.forceActiveFocus(); else keyCatcher.forceActiveFocus()
  })

  // ---- UI -------------------------------------------------------------------------

  KeyboardPanel {
    id: panel
    anchorItem: root.anchorItem
    owner: root.barIdentity
    bar: root.bar
    open: root.opened
    focusTarget: root.quiet ? null : keyCatcher
    contentWidth: panel.fittedContentWidth(Style.space(330))
    contentHeight: panel.fittedContentHeight(column.implicitHeight, Style.space(640))
    WlrLayershell.keyboardFocus: root.quiet || !panel.open
      ? WlrKeyboardFocus.None
      : (panel.focusPrimed ? WlrKeyboardFocus.OnDemand : WlrKeyboardFocus.Exclusive)

    PanelKeyCatcher {
      id: keyCatcher
      anchors.fill: parent
      blocked: codeField.activeFocus || addressField.activeFocus
      onCloseRequested: root.close()
      onTabRequested: function(direction) { root.switchPanel(direction) }

      Column {
        id: column
        width: parent.width
        spacing: Style.space(10)

        PanelHero {
          id: hero
          width: parent.width
          title: "Room light"
          meta: root.setupMode ? "Set up"
            : !root.reachable ? "Not reachable"
            : root.lightState.on === true ? "On  ·  " + Api.percent(root.lightState.brightness) + "%"
            : root.lightState.on === false ? "Off" : "…"
          foreground: root.foreground
          fontFamily: root.fontFamily
          iconOpacity: root.isOn && root.reachable ? 1 : 0.45
          iconComponent: Component {
            Text {
              text: root.isOn && root.reachable ? Api.BULB_ON : Api.BULB_OFF
              color: root.isOn && root.reachable && root.lightState.mode === "color" && root.lightState.color
                ? root.lightState.color : root.foreground
              font.family: root.fontFamily
              font.pixelSize: Style.font.display
            }
          }
          trailingControl: Component {
            ToggleSwitch {
              visible: !root.setupMode
              checked: root.pendingOn !== null ? root.pendingOn : root.isOn
              busy: root.pendingPower
              foreground: root.foreground
              onToggled: root.setPower(!checked)
            }
          }
        }

        // ---- problems, in plain words ----
        Text {
          width: parent.width
          visible: !root.setupMode && (root.errorText !== "" || root.commandError !== "")
          text: root.commandError !== "" ? root.commandError : root.errorText
          wrapMode: Text.Wrap
          color: root.urgent
          font.family: root.fontFamily
          font.pixelSize: Style.font.bodySmall
        }

        // ================= normal step =================
        Column {
          width: parent.width
          spacing: Style.space(10)
          visible: !root.setupMode
          opacity: root.reachable ? 1 : 0.5

          PanelSeparator { foreground: root.foreground }

          Item {
            width: parent.width
            height: brightnessHeader.implicitHeight
            PanelSectionHeader {
              id: brightnessHeader
              text: "BRIGHTNESS"
              foreground: root.foreground
              fontFamily: root.fontFamily
            }
            Text {
              anchors.right: parent.right
              anchors.verticalCenter: brightnessHeader.verticalCenter
              text: typeof root.lightState.brightness === "number"
                ? Api.percent(slider.liveValue) + "%" : ""
              color: root.dim
              font.family: root.fontFamily
              font.pixelSize: Style.font.caption
            }
          }

          PanelSlider {
            id: slider
            width: parent.width
            bar: root.bar
            minimum: 1
            maximum: 255
            integer: true
            step: 13
            value: typeof root.lightState.brightness === "number" ? root.lightState.brightness : 128
            onMoved: function(v) { root.queueBrightness(v, false) }
            onReleased: function(v) { root.queueBrightness(v, true) }
          }

          PanelSectionHeader {
            text: "COLOURS"
            foreground: root.foreground
            fontFamily: root.fontFamily
          }

          Text {
            visible: !root.favorites
            text: root.reachable ? "Loading colours…" : "Colours show up once the phone answers."
            color: root.dim
            font.family: root.fontFamily
            font.pixelSize: Style.font.bodySmall
          }

          Row {
            id: swatchRow
            visible: !!root.favorites
            width: parent.width
            readonly property int count: 8
            readonly property real gap: Style.space(8)
            readonly property real size: Math.floor((width - gap * (count - 1)) / count)
            spacing: gap

            Repeater {
              model: root.favorites ? root.favorites.colors : []

              Item {
                id: swatch
                required property var modelData
                readonly property bool current: root.lightState.mode === "color"
                  && String(root.lightState.color || "").toUpperCase() === String(modelData.hex).toUpperCase()
                width: swatchRow.size
                height: swatchRow.size

                Rectangle {
                  anchors.fill: parent
                  radius: width / 2
                  color: "transparent"
                  border.width: Math.max(1, Style.space(2))
                  border.color: root.foreground
                  visible: swatch.current || swatchMouse.containsMouse
                  opacity: swatch.current ? 1 : 0.5
                }
                Rectangle {
                  anchors.centerIn: parent
                  width: parent.width - Style.space(8)
                  height: width
                  radius: width / 2
                  color: swatch.modelData.hex
                }
                MouseArea {
                  id: swatchMouse
                  anchors.fill: parent
                  hoverEnabled: true
                  cursorShape: Qt.PointingHandCursor
                  onClicked: root.send("/color", { hex: swatch.modelData.hex })
                }
                ToolTip {
                  visible: swatchMouse.containsMouse
                  delay: 400
                  text: swatch.modelData.name || swatch.modelData.hex
                }
              }
            }
          }

          PanelSectionHeader {
            text: "WHITES"
            foreground: root.foreground
            fontFamily: root.fontFamily
          }

          Row {
            width: parent.width
            spacing: Style.space(8)

            Repeater {
              model: root.favorites && root.favorites.whites && root.favorites.whites.length
                ? root.favorites.whites : [{ id: "warm", name: "Warm white" }, { id: "cool", name: "Cool white" }]

              Button {
                required property var modelData
                width: (parent.width - Style.space(8)) / 2
                text: modelData.name
                bordered: true
                foreground: root.foreground
                fontFamily: root.fontFamily
                onClicked: root.send("/white", { id: modelData.id })
              }
            }
          }

        }

        // ---- footer: which phone, and a way to set it up again ----
        Column {
          width: parent.width
          spacing: Style.space(10)
          visible: !root.setupMode

          PanelSeparator { foreground: root.foreground }

          Item {
            width: parent.width
            height: changeBtn.implicitHeight
            Text {
              anchors.left: parent.left
              anchors.right: changeBtn.left
              anchors.verticalCenter: parent.verticalCenter
              elide: Text.ElideRight
              text: root.status && root.status.phone
                ? "Through " + (root.status.phone.name || root.status.phone.address) : ""
              color: root.dim
              font.family: root.fontFamily
              font.pixelSize: Style.font.caption
            }
            Button {
              id: changeBtn
              anchors.right: parent.right
              text: "Change phone"
              fontSize: Style.font.caption
              foreground: root.dim
              fontFamily: root.fontFamily
              onClicked: { root.changingPhone = true; root.loadSetup() }
            }
          }
        }

        // ================= setup step =================
        Column {
          width: parent.width
          spacing: Style.space(10)
          visible: root.setupMode

          Text {
            width: parent.width
            wrapMode: Text.Wrap
            text: "Open Room Light on your phone, turn on PC control, then pick the phone here and type the code it shows. You only do this once."
            color: root.foreground
            font.family: root.fontFamily
            font.pixelSize: Style.font.bodySmall
          }

          PanelSeparator { foreground: root.foreground }

          PanelSectionHeader {
            text: "PHONE"
            foreground: root.foreground
            fontFamily: root.fontFamily
          }

          Text {
            visible: root.phones.length === 0
            width: parent.width
            wrapMode: Text.Wrap
            text: root.tailscaleError !== "" ? root.tailscaleError
              : "No phone found on Tailscale. Type its Tailscale address below."
            color: root.dim
            font.family: root.fontFamily
            font.pixelSize: Style.font.bodySmall
          }

          Column {
            width: parent.width
            spacing: Style.space(4)
            Repeater {
              model: root.phones
              Button {
                required property var modelData
                width: parent.width
                leftAlign: true
                bordered: true
                selected: addressField.text.trim() === "" && root.chosenAddress === modelData.address
                iconText: String.fromCodePoint(0xF011C)
                text: modelData.name + "   " + modelData.address + (modelData.online ? "" : "  (offline)")
                foreground: root.foreground
                fontFamily: root.fontFamily
                onClicked: { root.chosenAddress = modelData.address; root.chosenName = modelData.name; addressField.text = "" }
              }
            }
          }

          TextField {
            id: addressField
            width: parent.width
            placeholderText: root.phones.length ? "Or type its Tailscale address" : "Tailscale address, e.g. 100.x.y.z"
            font.family: root.fontFamily
            font.pixelSize: Style.font.body
            foreground: root.foreground
            Keys.onEscapePressed: root.close()
            onAccepted: codeField.forceActiveFocus()
          }

          PanelSectionHeader {
            text: "CODE FROM THE PHONE APP"
            foreground: root.foreground
            fontFamily: root.fontFamily
          }

          TextField {
            id: codeField
            width: parent.width
            placeholderText: "8 letters or digits"
            maximumLength: 12
            font.family: root.fontFamily
            font.pixelSize: Style.font.title
            font.letterSpacing: 3
            foreground: root.foreground
            Keys.onEscapePressed: root.close()
            onAccepted: root.connect()
          }

          Text {
            width: parent.width
            visible: root.setupError !== ""
            text: root.setupError
            wrapMode: Text.Wrap
            color: root.urgent
            font.family: root.fontFamily
            font.pixelSize: Style.font.bodySmall
          }

          Row {
            spacing: Style.space(8)
            layoutDirection: Qt.RightToLeft
            width: parent.width

            Button {
              text: root.setupBusy ? "Checking…" : "Connect"
              bordered: true
              selected: true
              foreground: root.foreground
              fontFamily: root.fontFamily
              onClicked: if (!root.setupBusy) root.connect()
            }
            Button {
              visible: root.configured
              text: "Cancel"
              foreground: root.dim
              fontFamily: root.fontFamily
              onClicked: { root.changingPhone = false; root.setupError = "" }
            }
          }
        }
      }
    }
  }
}
