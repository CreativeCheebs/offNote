// Offnote web behavior. Everything here is an enhancement: notes can be
// saved, archived and filtered with JavaScript off.
(function () {
  "use strict";

  function $(sel, root) { return (root || document).querySelector(sel); }
  function isTyping(el) {
    if (!el) return false;
    var tag = el.tagName;
    return tag === "INPUT" || tag === "TEXTAREA" || tag === "SELECT" || el.isContentEditable;
  }

  // Keep the save-this-filter query in sync with the address bar.
  document.addEventListener("submit", function (e) {
    if (e.target && e.target.id === "savesearch") {
      var hidden = e.target.querySelector("[data-querykeep]");
      if (hidden) hidden.value = window.location.search.replace(/^\?/, "");
    }
  });

  // Toasts: shared bottom-centre region (a polite live region in base.html).
  function showToast(text, ms) {
    var region = document.getElementById("toast-region");
    if (!region) return;
    var t = document.createElement("div");
    t.className = "toast";
    t.textContent = text;
    t.style.animationDelay = "0s, " + ms + "ms";
    region.appendChild(t);
    setTimeout(function () { t.remove(); }, ms + 400);
  }

  // Server-rendered toasts (?saved=1, ?archived=ID): move them into the live
  // region so they are announced, remove them after they fade, and clean the
  // address bar so a reload does not toast again.
  function initToasts() {
    var region = document.getElementById("toast-region");
    var toasts = document.querySelectorAll(".toast[data-ms]");
    toasts.forEach(function (t) {
      var wrap = t.parentNode;
      var ms = parseInt(t.getAttribute("data-ms"), 10) || 2400;
      if (region) region.appendChild(t);
      if (wrap && wrap !== region && wrap.classList.contains("toast-region")) wrap.remove();
      setTimeout(function () { t.remove(); }, ms + 400);
    });
    var url = new URL(window.location.href);
    if (url.searchParams.has("saved") || url.searchParams.has("archived")) {
      url.searchParams.delete("saved");
      url.searchParams.delete("archived");
      history.replaceState(null, "", url.pathname + url.search + url.hash);
    }
  }

  // Composer: Ctrl/Cmd+Enter saves, Esc leaves, Save is off while blank,
  // and #tags in the text preview as chips.
  function initComposer() {
    var form = document.getElementById("composer");
    if (!form) return;
    var ta = form.querySelector("textarea");
    var save = form.querySelector("button[type=submit]");
    var preview = form.querySelector(".tagpreview");
    var chips = form.querySelector(".tagchips");
    function sync() {
      var text = ta.value;
      var blank = text.trim() === "";
      form.classList.toggle("has-text", !blank);
      if (save) save.disabled = blank;
      if (!preview || !chips) return;
      var seen = {}, tags = [], re = /(^|\s)#(\w[\w-]*)/g, m;
      while ((m = re.exec(text)) !== null) {
        var k = m[2].toLowerCase();
        if (!seen[k]) { seen[k] = true; tags.push(m[2]); }
      }
      chips.textContent = "";
      tags.forEach(function (t) {
        var c = document.createElement("span");
        c.className = "chip";
        c.textContent = "#" + t;
        chips.appendChild(c);
      });
      preview.hidden = tags.length === 0;
    }
    ta.addEventListener("input", sync);
    ta.addEventListener("keydown", function (e) {
      if (e.key === "Enter" && (e.ctrlKey || e.metaKey)) {
        e.preventDefault();
        if (ta.value.trim() !== "") form.requestSubmit();
      } else if (e.key === "Escape") {
        ta.blur();
      }
    });
    sync();
  }

  // Shortcuts: c = new note, / = search (ignored while typing in a field).
  document.addEventListener("keydown", function (e) {
    if (e.ctrlKey || e.metaKey || e.altKey || isTyping(e.target)) return;
    var target = null;
    if (e.key === "c") target = $("#composer textarea");
    else if (e.key === "/") target = $("#filters input[name=q]");
    if (target) { e.preventDefault(); target.focus(); }
  });

  // Sidebar: always open on wide screens, a collapsed "Tags & filters"
  // disclosure on narrow ones.
  function initSidepanel() {
    var panel = document.getElementById("sidepanel");
    if (!panel || !window.matchMedia) return;
    var mq = window.matchMedia("(max-width: 860px)");
    function apply() { panel.open = !mq.matches; }
    apply();
    if (mq.addEventListener) mq.addEventListener("change", apply);
  }

  function initLinkedDevices() {
    var list = document.getElementById("device-list");
    var listStatus = document.getElementById("devices-status");
    if (!list || !listStatus) return;

    async function loadDevices(message) {
      list.replaceChildren();
      listStatus.textContent = "Loading devices…";
      try {
        var response = await fetch("/api/devices", { credentials: "same-origin", cache: "no-store" });
        if (!response.ok) throw new Error("Could not load devices.");
        var data = await response.json();
        (data.devices || []).forEach(function (device) {
          var item = document.createElement("li");
          var label = document.createElement("span");
          label.textContent = (device.Label || "Offnote device") + (device.Revoked ? " (revoked)" : "");
          item.appendChild(label);
          if (!device.Revoked) {
            var revoke = document.createElement("button");
            revoke.type = "button";
            revoke.className = "btn ghost";
            revoke.textContent = "Revoke";
            revoke.addEventListener("click", async function () {
              if (!window.confirm("Revoke this device? It will stop syncing.")) return;
              revoke.disabled = true;
              try {
                var result = await fetch("/api/devices/" + encodeURIComponent(device.ID), {
                  method: "DELETE", credentials: "same-origin", cache: "no-store"
                });
                if (!result.ok) throw new Error("Could not revoke this device.");
                await loadDevices("Device revoked.");
              } catch (err) {
                revoke.disabled = false;
                listStatus.textContent = err instanceof Error ? err.message : "Could not revoke this device.";
              }
            });
            item.appendChild(revoke);
          }
          list.appendChild(item);
        });
        listStatus.textContent = message || (list.children.length ? "" : "No linked devices yet.");
      } catch (err) {
        listStatus.textContent = err instanceof Error ? err.message : "Could not load devices.";
      }
    }
    loadDevices();
  }

  // Copy buttons: clipboard API with an execCommand fallback.
  document.addEventListener("click", function (e) {
    var btn = e.target.closest("[data-copy]");
    if (!btn) return;
    var id = btn.getAttribute("data-copy");
    var article = document.getElementById("note-" + id);
    var body = article && article.querySelector(".notebody");
    var text = body ? body.innerText : "";
    function done() { showToast("Copied", 1500); }
    function fallback() {
      var ta = document.createElement("textarea");
      ta.value = text;
      document.body.appendChild(ta);
      ta.select();
      try { document.execCommand("copy"); } catch (err) { /* leave silently */ }
      document.body.removeChild(ta);
      done();
    }
    if (navigator.clipboard && navigator.clipboard.writeText) {
      navigator.clipboard.writeText(text).then(done, fallback);
    } else {
      fallback();
    }
  });

  function init() {
    initToasts();
    initComposer();
    initSidepanel();
    initLinkedDevices();
  }
  if (document.readyState === "loading") document.addEventListener("DOMContentLoaded", init);
  else init();
})();
