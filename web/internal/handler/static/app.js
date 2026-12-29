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
      var seen = new Set(), tags = [], re = /(^|\s)#([\w\/-]+)/g, m;
      while ((m = re.exec(text)) !== null) {
        var k = m[2];
        if (!seen.has(k)) { seen.add(k); tags.push(k); }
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

  // Tag checkboxes in the sidebar apply as soon as they change.
  document.addEventListener("change", function (e) {
    var t = e.target;
    if (t && t.matches && t.matches("input[data-autosubmit]") && t.form) t.form.requestSubmit();
  });

  // Search box: Esc clears it first, then leaves it.
  document.addEventListener("keydown", function (e) {
    var t = e.target;
    if (e.key !== "Escape" || !t || !t.matches || !t.matches("#filters input[name=q]")) return;
    if (t.value !== "") t.value = "";
    else t.blur();
  });

  // The Search link (/#search) lands in the search box. A plain visit to the
  // timeline on a roomy screen starts in the composer, so capture is one
  // keystroke away.
  function initFocus() {
    var q = $("#filters input[name=q]");
    if (window.location.hash === "#search" && q) { q.focus(); return; }
    var ta = $("#composer textarea");
    var url = new URL(window.location.href);
    var plain = !window.location.hash && !url.search.replace(/[?&](saved|archived)=[^&]*/g, "");
    var roomy = window.matchMedia && window.matchMedia("(min-width: 861px) and (hover: hover)").matches;
    if (ta && plain && roomy && !document.activeElement.matches("input,textarea")) ta.focus({ preventScroll: true });
  }
  window.addEventListener("hashchange", function () {
    var q = $("#filters input[name=q]");
    if (window.location.hash === "#search" && q) q.focus();
  });

  // Readable times: "2026-12-05 14:03:22" becomes "Dec 5, 14:03" in the
  // reader's own format. The text is only re-labelled, never time-zone shifted.
  function initTimes() {
    var re = /^(\d{4})-(\d\d)-(\d\d)[ T](\d\d):(\d\d)/;
    document.querySelectorAll("time[datetime]").forEach(function (el) {
      var m = re.exec(el.textContent.trim());
      if (!m) return;
      var d = new Date(+m[1], +m[2] - 1, +m[3], +m[4], +m[5]);
      el.title = el.textContent.trim();
      el.textContent = d.toLocaleDateString(undefined, { month: "short", day: "numeric", year: d.getFullYear() === new Date().getFullYear() ? undefined : "numeric" }) +
        ", " + d.toLocaleTimeString(undefined, { hour: "numeric", minute: "2-digit" });
    });
  }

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

  // Keep links and keyboard focus clear of navigation when larger text wraps.
  function initNavigationSpacing() {
    if (!window.ResizeObserver) return;
    ["topbar", "bottomnav"].forEach(function (name) {
      var bar = $("." + name);
      if (!bar) return;
      function measure() {
        document.documentElement.style.setProperty("--" + name + "-h", bar.offsetHeight + "px");
      }
      measure();
      new ResizeObserver(measure).observe(bar);
    });
  }

  // Preview edits on the sample only. The server applies the saved palette
  // before the first paint, including on browsers with storage disabled.
  function initAppearance() {
    var form = $(".appearance-form");
    if (!form) return;
    function preview() {
      var theme = form.elements.theme.value;
      form.querySelectorAll(".reading-panel").forEach(function (panel) {
        panel.hidden = panel.dataset.profile !== theme;
        if (panel.hidden) return;
        var sample = $(".reading-sample", panel);
        panel.querySelectorAll("select[data-option]").forEach(function (input) {
          sample.dataset[input.dataset.option] = input.value;
        });
        sample.dataset.contrast = $("input[type=checkbox]", panel).checked ? "strong" : "";
      });
    }
    form.addEventListener("change", function () {
      var saved = $('[role="status"]', form);
      if (saved) saved.hidden = true;
      preview();
    });
    preview();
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
          label.textContent = (device.Label || "Offnote device") + (device.Revoked ? " (signed out)" : "");
          item.appendChild(label);
          if (!device.Revoked) {
            var revoke = document.createElement("button");
            revoke.type = "button";
            revoke.className = "btn ghost";
            revoke.textContent = "Sign out";
            revoke.setAttribute("aria-label", "Sign out " + (device.Label || "Offnote device"));
            revoke.addEventListener("click", async function () {
              if (!window.confirm("Sign this device out? It will stop syncing until it signs in again.")) return;
              revoke.disabled = true;
              try {
                var result = await fetch("/api/devices/" + encodeURIComponent(device.ID), {
                  method: "DELETE", credentials: "same-origin", cache: "no-store"
                });
                if (!result.ok) throw new Error("Could not sign this device out.");
                await loadDevices("Device signed out.");
              } catch (err) {
                revoke.disabled = false;
                listStatus.textContent = err instanceof Error ? err.message : "Could not sign this device out.";
              }
            });
            item.appendChild(revoke);
          }
          list.appendChild(item);
        });
        listStatus.textContent = message || (list.children.length ? "" : "No other devices yet. On your PC, open Settings > Sync and sign in. On a phone, use Sign in a phone above.");
      } catch (err) {
        listStatus.textContent = err instanceof Error ? err.message : "Could not load devices.";
      }
    }
    loadDevices();
  }

  // Sign in a phone: mint a one-time code (same-origin POST, never in a
  // URL), draw it as a QR of offnote://signin?server=<origin>&code=<code>
  // locally, and hide it when the 10 minutes are up.
  function initPairing() {
    var start = document.getElementById("pair-start");
    var panel = document.getElementById("pair-panel");
    var qrBox = document.getElementById("pair-qr");
    var countdown = document.getElementById("pair-countdown");
    var status = document.getElementById("pair-status");
    if (!start || !panel || !qrBox || !countdown || !status) return;
    start.hidden = false;
    var timer = null;

    function clear() {
      if (timer) { clearInterval(timer); timer = null; }
      panel.hidden = true;
      qrBox.replaceChildren();
    }

    function drawQR(text) {
      var qr = window.OffnoteQR.encodeText(text, window.OffnoteQR.Ecc.MEDIUM);
      var border = 4, dim = qr.size + border * 2, ns = "http://www.w3.org/2000/svg";
      var svg = document.createElementNS(ns, "svg");
      svg.setAttribute("viewBox", "0 0 " + dim + " " + dim);
      svg.setAttribute("role", "img");
      svg.setAttribute("aria-label", "Sign-in QR code for a phone");
      svg.setAttribute("shape-rendering", "crispEdges");
      var bg = document.createElementNS(ns, "rect");
      bg.setAttribute("width", dim);
      bg.setAttribute("height", dim);
      bg.setAttribute("fill", "#ffffff");
      svg.appendChild(bg);
      var d = [];
      for (var y = 0; y < qr.size; y++)
        for (var x = 0; x < qr.size; x++)
          if (qr.modules[y][x]) d.push("M" + (x + border) + "," + (y + border) + "h1v1h-1z");
      var path = document.createElementNS(ns, "path");
      path.setAttribute("d", d.join(""));
      path.setAttribute("fill", "#000000");
      svg.appendChild(path);
      qrBox.replaceChildren(svg);
    }

    start.addEventListener("click", async function () {
      clear();
      start.disabled = true;
      status.textContent = "Making a code…";
      try {
        if (!window.OffnoteQR) throw new Error("The QR drawing did not load. Reload the page and try again.");
        var response = await fetch("/api/pair", {
          method: "POST", credentials: "same-origin", cache: "no-store",
          headers: { "Content-Type": "application/json" }, body: "{}"
        });
        if (response.status === 429) throw new Error("Too many codes in a minute. Wait a moment and try again.");
        if (!response.ok) throw new Error("Could not make a code. Try again in a moment.");
        var data = await response.json();
        var server = window.location.origin;
        drawQR("offnote://signin?server=" + encodeURIComponent(server) + "&code=" + encodeURIComponent(data.code));
        // Count down from what is left, never more than 10 minutes, so a
        // wrong clock on this PC cannot keep an expired code on screen.
        var left = Date.parse(data.expires_at) - Date.now();
        if (!(left > 0) || left > 600000) left = 600000;
        var ends = Date.now() + left;
        function tick() {
          var ms = ends - Date.now();
          if (ms <= 0) {
            clear();
            status.textContent = "That code expired. Make a new one when you are ready.";
            start.textContent = "Show sign-in code";
            return;
          }
          var s = Math.ceil(ms / 1000);
          countdown.textContent = "Works for " + Math.floor(s / 60) + ":" + String(s % 60).padStart(2, "0") + " more.";
        }
        panel.hidden = false;
        status.textContent = "Code ready. It works for 10 minutes.";
        start.textContent = "Make a new code";
        tick();
        timer = setInterval(tick, 1000);
      } catch (err) {
        status.textContent = err instanceof Error ? err.message : "Could not make a code.";
      } finally {
        start.disabled = false;
      }
    });
  }

  // Copy buttons: clipboard API with an execCommand fallback.
  document.addEventListener("click", function (e) {
    var btn = e.target.closest("[data-copy]");
    if (!btn) return;
    var article = btn.closest("article");
    var body = article && article.querySelector(".notebody");
    var text = body ? body.innerText : "";
    function done() { showToast("Copied", 1500); }
    function fallback() {
      var ta = document.createElement("textarea");
      ta.value = text;
      document.body.appendChild(ta);
      ta.select();
      var ok = false;
      try { ok = document.execCommand("copy"); } catch (err) { /* show feedback below */ }
      ta.remove();
      btn.focus();
      if (ok) done();
      else showToast("Select the note text to copy it manually.", 3500);
    }
    if (navigator.clipboard && navigator.clipboard.writeText) {
      navigator.clipboard.writeText(text).then(done, fallback);
    } else {
      fallback();
    }
  });

  document.body && document.body.addEventListener("htmx:afterSwap", initTimes);

  function init() {
    document.querySelectorAll("[data-copy]").forEach(function (el) { el.hidden = false; });
    initToasts();
    initComposer();
    initSidepanel();
    initTimes();
    initNavigationSpacing();
    initFocus();
    initAppearance();
    initLinkedDevices();
    initPairing();
  }
  if (document.readyState === "loading") document.addEventListener("DOMContentLoaded", init);
  else init();
})();
