(function () {
  "use strict";

  /* ---------- hero pop-up demo ---------- */
  var editor = document.getElementById("heroEditor");
  var status = document.getElementById("heroStatus");
  var popup = document.getElementById("popup");
  var idle = "Type a thought, then save.";

  function plainText() {
    return editor.innerText.replace(/ /g, " ").replace(/\n$/, "");
  }

  function caretOffset() {
    var sel = window.getSelection();
    if (!sel.rangeCount || !editor.contains(sel.anchorNode)) return -1;
    var r = sel.getRangeAt(0).cloneRange();
    r.selectNodeContents(editor);
    r.setEnd(sel.anchorNode, sel.anchorOffset);
    return r.toString().length;
  }

  function restoreCaret(offset) {
    if (offset < 0) return;
    var walker = document.createTreeWalker(editor, NodeFilter.SHOW_TEXT);
    var left = offset;
    while (walker.nextNode()) {
      var node = walker.currentNode;
      if (left <= node.length) {
        var r = document.createRange();
        r.setStart(node, left);
        r.collapse(true);
        var sel = window.getSelection();
        sel.removeAllRanges();
        sel.addRange(r);
        return;
      }
      left -= node.length;
    }
  }

  function highlight() {
    var offset = caretOffset();
    var text = plainText();
    var escaped = text.replace(/&/g, "&amp;").replace(/</g, "&lt;");
    editor.innerHTML = escaped.replace(/(^|\s)(#[A-Za-z0-9_/-]+)/g, '$1<span class="tag">$2</span>');
    restoreCaret(offset);
  }

  editor.addEventListener("input", function () {
    highlight();
    popup.classList.remove("saved");
    status.className = "popup-status";
    status.textContent = idle;
  });

  function save() {
    var text = plainText().trim();
    if (!text) {
      status.textContent = "Write a note first.";
      editor.focus();
      return;
    }
    status.textContent = "✓ Saved";
    status.className = "popup-status saved";
    popup.classList.add("saved");
    editor.innerHTML = "";
    editor.focus();
  }

  document.getElementById("heroSave").addEventListener("click", save);
  editor.addEventListener("keydown", function (e) {
    if ((e.ctrlKey || e.metaKey) && e.key === "Enter") { e.preventDefault(); save(); }
  });

  /* ---------- reveal on scroll ---------- */
  var items = document.querySelectorAll(".reveal");
  if (!("IntersectionObserver" in window)) {
    items.forEach(function (el) { el.classList.add("in"); });
    return;
  }
  var io = new IntersectionObserver(function (entries) {
    entries.forEach(function (entry) {
      if (entry.isIntersecting) {
        entry.target.classList.add("in");
        io.unobserve(entry.target);
      }
    });
  }, { threshold: 0.12 });
  items.forEach(function (el) { io.observe(el); });
})();
