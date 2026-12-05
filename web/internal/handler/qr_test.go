package handler

import (
	"os/exec"
	"path/filepath"
	"strings"
	"testing"
)

// TestQRCodeGenMatchesNayukiCpp runs static/qrcodegen.js under Node and
// compares every module against matrices produced by the C++ original
// (qt-offnote/qr/qrcodegen.cpp): auto and fixed masks 0-7, all four error
// correction levels, numeric, alphanumeric and UTF-8 byte input, and
// versions 1 to 25 (version 7+ exercises the version-information bits).
func TestQRCodeGenMatchesNayukiCpp(t *testing.T) {
	node, err := exec.LookPath("node")
	if err != nil {
		t.Skip("node is not installed; the QR port is checked where Node is available")
	}
	lib, _ := filepath.Abs(filepath.Join("static", "qrcodegen.js"))
	vectors, _ := filepath.Abs(filepath.Join("testdata", "qr_vectors.json"))
	script := `
const qr = require(process.argv[1]);
const vectors = require(process.argv[2]);
let bad = 0;
for (const v of vectors) {
  const q = qr.encodeText(v.text, v.ecl, v.mask);
  const rows = q.modules.map(r => r.map(b => b ? "1" : "0").join(""));
  const same = q.version === v.version && q.mask === v.got_mask && q.ecl === v.got_ecl &&
    rows.length === v.rows.length && rows.every((r, i) => r === v.rows[i]);
  if (!same) { bad++; console.log("MISMATCH", JSON.stringify(v.text), v.ecl, v.mask, "got v" + q.version, "mask" + q.mask, "ecl" + q.ecl); }
}
console.log("checked " + vectors.length + " bad " + bad);
process.exit(bad ? 1 : 0);
`
	out, err := exec.Command(node, "-e", script, lib, vectors).CombinedOutput()
	if err != nil {
		t.Fatalf("QR port disagrees with the C++ reference: %v\n%s", err, out)
	}
	if !strings.Contains(string(out), "bad 0") {
		t.Fatalf("unexpected node output: %s", out)
	}
	t.Log(strings.TrimSpace(string(out)))
}
