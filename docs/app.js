(function () {
  "use strict";
  var reduceMotion = window.matchMedia("(prefers-reduced-motion: reduce)").matches;

  function highlightTags(el) {
    var text = el.innerText.replace(/\u00a0/g, " ");
    var sel = window.getSelection();
    var offset = 0;
    if (sel.rangeCount && el.contains(sel.anchorNode)) {
      var range = sel.getRangeAt(0).cloneRange();
      range.selectNodeContents(el);
      range.setEnd(sel.anchorNode, sel.anchorOffset);
      offset = range.toString().length;
    }
    var escaped = text.replace(/&/g, "&amp;").replace(/</g, "&lt;");
    el.innerHTML = escaped.replace(/(^|\s)(#[A-Za-z0-9_/-]+)/g, '$1<span class="tag">$2</span>');
    if (offset >= 0) {
      var walker = document.createTreeWalker(el, NodeFilter.SHOW_TEXT);
      var node = null, left = offset;
      while (walker.nextNode()) {
        node = walker.currentNode;
        if (left <= node.length) break;
        left -= node.length;
        node = null;
      }
      if (node) {
        var r = document.createRange();
        r.setStart(node, Math.min(left, node.length));
        r.collapse(true);
        sel.removeAllRanges();
        sel.addRange(r);
      }
    }
  }

  function plainText(el) {
    return el.innerText.replace(/\u00a0/g, " ").replace(/\n$/, "");
  }

  /* ---------- hero capture demo ---------- */
  var heroEditor = document.getElementById("heroEditor");
  var heroStatus = document.getElementById("heroStatus");
  var heroRoute = document.getElementById("heroRoute");
  var heroBox = heroEditor.closest(".capture");
  heroEditor.addEventListener("input", function () {
    highlightTags(heroEditor);
    var tags = plainText(heroEditor).match(/#[A-Za-z0-9_/-]+/g) || [];
    heroRoute.textContent = tags.length ? "\u2192 " + tags.join(" ") : "";
    heroStatus.textContent = "Type something, then save it.";
    heroStatus.className = "capture-status";
  });
  function heroSave() {
    var text = plainText(heroEditor).trim();
    if (!text) {
      heroStatus.textContent = "Write a note first.";
      return;
    }
    heroStatus.textContent = "Saved to local outbox";
    heroStatus.className = "capture-status saved";
    if (!reduceMotion) {
      heroBox.classList.add("flash");
      setTimeout(function () { heroBox.classList.remove("flash"); }, 600);
    }
  }
  document.getElementById("heroSave").addEventListener("click", heroSave);
  document.getElementById("heroClear").addEventListener("click", function () {
    heroEditor.innerHTML = "";
    heroRoute.textContent = "";
    heroStatus.textContent = "Type something, then save it.";
    heroStatus.className = "capture-status";
    heroEditor.focus();
  });
  heroEditor.addEventListener("keydown", function (e) {
    if ((e.ctrlKey || e.metaKey) && e.key === "Enter") { e.preventDefault(); heroSave(); }
  });

  /* ---------- routing playground ---------- */
  var routeEditor = document.getElementById("routeEditor");
  var chips = Array.prototype.slice.call(document.querySelectorAll("#routeChips .dest"));
  routeEditor.addEventListener("input", function () {
    highlightTags(routeEditor);
    var text = plainText(routeEditor).toLowerCase();
    var anyTag = /#[a-z0-9_/-]+/.test(text);
    var matched = false;
    chips.forEach(function (chip) {
      var tags = (chip.getAttribute("data-tags") || "").split(" ");
      var hit = tags.some(function (t) { return t && text.indexOf("#" + t) !== -1; });
      if (!chip.getAttribute("data-default")) {
        chip.classList.toggle("lit", hit);
        chip.classList.toggle("dim", anyTag && !hit);
        if (hit) matched = true;
      }
    });
    chips.forEach(function (chip) {
      if (chip.getAttribute("data-default")) {
        var on = !matched;
        chip.classList.toggle("lit", on);
        chip.classList.toggle("dim", !on);
      }
    });
  });

  /* ---------- outbox demo ---------- */
  var notes = [
    { time: "14:32", status: "delivered", text: "Call the dentist #errand" },
    { time: "14:21", status: "retrying", text: "Rooftop tomatoes #garden" },
    { time: "13:58", status: "queued", text: "Q3 planning draft #work" },
    { time: "11:04", status: "delivered", text: "Book train for Friday #travel" },
    { time: "09:47", status: "delivered", text: "Sourdough starter fed #home" }
  ];
  var shown = 3;
  var body = document.getElementById("outboxBody");
  var count = document.getElementById("outboxCount");
  function renderOutbox(animateLast) {
    body.innerHTML = "";
    notes.slice(0, shown).forEach(function (n, i) {
      var tr = document.createElement("tr");
      if (animateLast && i === 0) tr.className = "row-new";
      var label = n.status === "delivered" ? "Delivered" : n.status === "queued" ? "Queued" : "Retrying";
      tr.innerHTML = "<td>" + n.time + "</td>" +
        '<td><span class="status ' + n.status + '">' + label + "</span></td>" +
        "<td></td>";
      tr.lastChild.textContent = n.text;
      body.appendChild(tr);
    });
    count.textContent = "Showing " + Math.min(shown, notes.length) + " of " + notes.length;
    document.getElementById("outboxMoreBtn").style.display = shown >= notes.length ? "none" : "";
  }
  document.getElementById("outboxRetry").addEventListener("click", function () {
    var changed = false;
    notes.forEach(function (n) {
      if (n.status === "retrying" || n.status === "queued") { n.status = "delivered"; changed = true; }
    });
    if (changed) renderOutbox(!reduceMotion);
  });
  document.getElementById("outboxMoreBtn").addEventListener("click", function () {
    shown = notes.length;
    renderOutbox(false);
  });
  renderOutbox(false);

  /* ---------- phone demo ---------- */
  document.getElementById("phoneSave").addEventListener("click", function () {
    document.getElementById("phoneSaved").textContent = "Saved — no unlock needed";
  });

  /* ---------- flow strip animation ---------- */
  var flowNodes = Array.prototype.slice.call(document.querySelectorAll("#flowStrip .flow-node"));
  var flowIO = new IntersectionObserver(function (entries) {
    entries.forEach(function (entry) {
      if (!entry.isIntersecting) return;
      flowIO.disconnect();
      if (reduceMotion) {
        flowNodes.forEach(function (n) { n.classList.add("on"); });
        return;
      }
      flowNodes.forEach(function (n, i) {
        setTimeout(function () { n.classList.add("on"); }, 350 * i + 200);
      });
    });
  }, { threshold: 0.4 });
  flowIO.observe(document.getElementById("flowStrip"));

  /* ---------- reveal on scroll ---------- */
  var revealIO = new IntersectionObserver(function (entries) {
    entries.forEach(function (entry) {
      if (entry.isIntersecting) {
        entry.target.classList.add("in");
        revealIO.unobserve(entry.target);
      }
    });
  }, { threshold: 0.12 });
  document.querySelectorAll(".reveal").forEach(function (el) { revealIO.observe(el); });
})();
