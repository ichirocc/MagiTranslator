// Runs in the notebook page and in its output frames. It does nothing until the notebook's own cell has put
// window.magiCallJson(path, bodyJson) into a frame (the user pressed play); then it carries the app's messages to that
// function and the answers back. It never clicks, types or reads the page beyond the bridge's own mark;
// the one thing it tells the app besides is that the user pressed the cell's play button (when to stop waiting).
(function () {
  "use strict";
  var port = null;
  var tries = 0;

  function pageCall() {
    try {
      var f = window.wrappedJSObject && window.wrappedJSObject.magiCallJson;
      return typeof f === "function" ? f : null;
    } catch (e) {
      return null;
    }
  }

  function mark() {
    var d = document.getElementById("magi-bridge");
    return d ? {state: d.getAttribute("data-state"), phase: d.getAttribute("data-phase"), ms: d.getAttribute("data-ms")} : null;
  }

  function fail(n, why) {
    if (port) port.postMessage({n: n, reply: JSON.stringify({v: 1, error: "internal", bridge: String(why).slice(0, 80)})});
  }

  function onMessage(m) {
    if (!m || typeof m.n !== "number") return;
    var f = pageCall();
    if (!f) { fail(m.n, "no bridge in the page"); return; }
    try {
      var p = f.call(window.wrappedJSObject, String(m.path), String(m.body));
      p.then(exportFunction(function (text) {
        if (port) port.postMessage({n: m.n, reply: String(text)});
      }, window), exportFunction(function (e) {
        fail(m.n, e);
      }, window));
    } catch (e) {
      fail(m.n, e);
    }
  }

  function look() {
    if (port) return;
    if (!pageCall()) {
      tries++;
      // the cell may be run minutes after the page opened: keep looking, slower after the first minute
      setTimeout(look, tries < 60 ? 1000 : 5000);
      return;
    }
    try {
      port = browser.runtime.connectNative("magi");
      port.onMessage.addListener(onMessage);
      port.onDisconnect.addListener(function () { port = null; tries = 0; setTimeout(look, 1000); });
      port.postMessage({type: "ready", mark: mark()});
    } catch (e) {
      port = null;
      setTimeout(look, 5000);
    }
  }

  if (window === window.top) {
    window.addEventListener("click", function (e) {
      if (!e.isTrusted) return;
      var path = e.composedPath();
      for (var i = 0; i < path.length; i++) {
        if (path[i].localName === "colab-run-button") {
          browser.runtime.sendNativeMessage("magi", {type: "play"}).catch(function () {});
          return;
        }
      }
    }, true);
  }

  look();
})();
