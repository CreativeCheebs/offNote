/*
 * QR Code generator library (JavaScript port)
 *
 * Copyright (c) Project Nayuki. (MIT License)
 * https://www.nayuki.io/page/qr-code-generator-library
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy of
 * this software and associated documentation files (the "Software"), to deal in
 * the Software without restriction, including without limitation the rights to
 * use, copy, modify, merge, publish, distribute, sublicense, and/or sell copies of
 * the Software, and to permit persons to whom the Software is furnished to do so,
 * subject to the following conditions:
 * - The above copyright notice and this permission notice shall be included in
 *   all copies or substantial portions of the Software.
 * - The Software is provided "as is", without warranty of any kind, express or
 *   implied, including but not limited to the warranties of merchantability,
 *   fitness for a particular purpose and noninfringement. In no event shall the
 *   authors or copyright holders be liable for any claim, damages or other
 *   liability, whether in an action of contract, tort or otherwise, arising from,
 *   out of or in connection with the Software or the use or other dealings in the
 *   Software.
 *
 * Offnote note: this is a line-by-line port of the C++ edition vendored in
 * qt-offnote/qr/qrcodegen.cpp (numeric, alphanumeric and byte segments; no
 * Kanji/ECI). Tested in internal/handler/qr_test.go against module matrices
 * produced by that C++ code. Exposes window.OffnoteQR.encodeText(text, ecl)
 * returning {version, size, mask, ecl, modules[y][x]} (true = dark).
 */
(function (root) {
  "use strict";

  var MODE_NUMERIC = { bits: 0x1, cc: [10, 12, 14] };
  var MODE_ALNUM = { bits: 0x2, cc: [9, 11, 13] };
  var MODE_BYTE = { bits: 0x4, cc: [8, 16, 16] };
  var ALNUM_CHARSET = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ $%*+-./:";

  // Ecc ordinals match the C++ enum: LOW, MEDIUM, QUARTILE, HIGH.
  var ECC_FORMAT_BITS = [1, 0, 3, 2];

  var ECC_CODEWORDS_PER_BLOCK = [
    [-1, 7, 10, 15, 20, 26, 18, 20, 24, 30, 18, 20, 24, 26, 30, 22, 24, 28, 30, 28, 28, 28, 28, 30, 30, 26, 28, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30],
    [-1, 10, 16, 26, 18, 24, 16, 18, 22, 22, 26, 30, 22, 22, 24, 24, 28, 28, 26, 26, 26, 26, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28],
    [-1, 13, 22, 18, 26, 18, 24, 18, 22, 20, 24, 28, 26, 24, 20, 30, 24, 28, 28, 26, 30, 28, 30, 30, 30, 30, 28, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30],
    [-1, 17, 28, 22, 16, 22, 28, 26, 26, 24, 28, 24, 28, 22, 24, 24, 30, 28, 28, 26, 28, 30, 24, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30]
  ];
  var NUM_ERROR_CORRECTION_BLOCKS = [
    [-1, 1, 1, 1, 1, 1, 2, 2, 2, 2, 4, 4, 4, 4, 4, 6, 6, 6, 6, 7, 8, 8, 9, 9, 10, 12, 12, 12, 13, 14, 15, 16, 17, 18, 19, 19, 20, 21, 22, 24, 25],
    [-1, 1, 1, 1, 2, 2, 4, 4, 4, 5, 5, 5, 8, 9, 9, 10, 10, 11, 13, 14, 16, 17, 17, 18, 20, 21, 23, 25, 26, 28, 29, 31, 33, 35, 37, 38, 40, 43, 45, 47, 49],
    [-1, 1, 1, 2, 2, 4, 4, 6, 6, 8, 8, 8, 10, 12, 16, 12, 17, 16, 18, 21, 20, 23, 23, 25, 27, 29, 34, 34, 35, 38, 40, 43, 45, 48, 51, 53, 56, 59, 62, 65, 68],
    [-1, 1, 1, 2, 4, 4, 4, 5, 6, 8, 8, 11, 11, 16, 16, 18, 16, 19, 21, 25, 25, 25, 34, 30, 32, 35, 37, 40, 42, 45, 48, 51, 54, 57, 60, 63, 66, 70, 74, 77, 81]
  ];
  var PENALTY_N1 = 3, PENALTY_N2 = 3, PENALTY_N3 = 40, PENALTY_N4 = 10;

  function appendBits(bb, val, len) {
    if (len < 0 || len > 31 || val >>> len !== 0) throw new RangeError("Value out of range");
    for (var i = len - 1; i >= 0; i--) bb.push((val >>> i) & 1);
  }
  function getBit(x, i) { return ((x >>> i) & 1) !== 0; }
  function numCharCountBits(mode, ver) { return mode.cc[Math.floor((ver + 7) / 17)]; }

  function utf8Bytes(text) {
    var s = unescape(encodeURIComponent(text));
    var out = [];
    for (var i = 0; i < s.length; i++) out.push(s.charCodeAt(i));
    return out;
  }

  function makeSegments(text) {
    if (text === "") return [];
    var bb = [], acc = 0, n = 0, i;
    if (/^[0-9]*$/.test(text)) {
      for (i = 0; i < text.length; i++) {
        acc = acc * 10 + (text.charCodeAt(i) - 48);
        n++;
        if (n === 3) { appendBits(bb, acc, 10); acc = 0; n = 0; }
      }
      if (n > 0) appendBits(bb, acc, n * 3 + 1);
      return [{ mode: MODE_NUMERIC, numChars: text.length, data: bb }];
    }
    var alnum = true;
    for (i = 0; i < text.length; i++) if (ALNUM_CHARSET.indexOf(text.charAt(i)) < 0) { alnum = false; break; }
    if (alnum) {
      for (i = 0; i < text.length; i++) {
        acc = acc * 45 + ALNUM_CHARSET.indexOf(text.charAt(i));
        n++;
        if (n === 2) { appendBits(bb, acc, 11); acc = 0; n = 0; }
      }
      if (n > 0) appendBits(bb, acc, 6);
      return [{ mode: MODE_ALNUM, numChars: text.length, data: bb }];
    }
    var bytes = utf8Bytes(text);
    for (i = 0; i < bytes.length; i++) appendBits(bb, bytes[i], 8);
    return [{ mode: MODE_BYTE, numChars: bytes.length, data: bb }];
  }

  function getTotalBits(segs, version) {
    var result = 0;
    for (var i = 0; i < segs.length; i++) {
      var ccbits = numCharCountBits(segs[i].mode, version);
      if (segs[i].numChars >= (1 << ccbits)) return -1;
      result += 4 + ccbits + segs[i].data.length;
    }
    return result;
  }

  function getNumRawDataModules(ver) {
    var result = (16 * ver + 128) * ver + 64;
    if (ver >= 2) {
      var numAlign = Math.floor(ver / 7) + 2;
      result -= (25 * numAlign - 10) * numAlign - 55;
      if (ver >= 7) result -= 36;
    }
    return result;
  }

  function getNumDataCodewords(ver, ecl) {
    return Math.floor(getNumRawDataModules(ver) / 8) -
      ECC_CODEWORDS_PER_BLOCK[ecl][ver] * NUM_ERROR_CORRECTION_BLOCKS[ecl][ver];
  }

  function rsMultiply(x, y) {
    var z = 0;
    for (var i = 7; i >= 0; i--) {
      z = (z << 1) ^ ((z >>> 7) * 0x11D);
      z ^= ((y >>> i) & 1) * x;
    }
    return z;
  }

  function rsComputeDivisor(degree) {
    var result = [];
    for (var i = 0; i < degree - 1; i++) result.push(0);
    result.push(1);
    var root = 1;
    for (i = 0; i < degree; i++) {
      for (var j = 0; j < result.length; j++) {
        result[j] = rsMultiply(result[j], root);
        if (j + 1 < result.length) result[j] ^= result[j + 1];
      }
      root = rsMultiply(root, 0x02);
    }
    return result;
  }

  function rsComputeRemainder(data, divisor) {
    var result = divisor.map(function () { return 0; });
    for (var k = 0; k < data.length; k++) {
      var factor = data[k] ^ result.shift();
      result.push(0);
      for (var i = 0; i < result.length; i++) result[i] ^= rsMultiply(divisor[i], factor);
    }
    return result;
  }

  function QrCode(version, ecl, dataCodewords, msk) {

    this.version = version;
    this.ecl = ecl;
    this.size = version * 4 + 17;
    var size = this.size;
    var modules = [], isFunction = [];
    for (var r = 0; r < size; r++) {
      modules.push(new Array(size).fill(false));
      isFunction.push(new Array(size).fill(false));
    }

    function setFunctionModule(x, y, dark) { modules[y][x] = dark; isFunction[y][x] = true; }

    function drawFormatBits(m) {
      var data = ECC_FORMAT_BITS[ecl] << 3 | m;
      var rem = data;
      for (var i = 0; i < 10; i++) rem = (rem << 1) ^ ((rem >>> 9) * 0x537);
      var bits = (data << 10 | rem) ^ 0x5412;
      for (i = 0; i <= 5; i++) setFunctionModule(8, i, getBit(bits, i));
      setFunctionModule(8, 7, getBit(bits, 6));
      setFunctionModule(8, 8, getBit(bits, 7));
      setFunctionModule(7, 8, getBit(bits, 8));
      for (i = 9; i < 15; i++) setFunctionModule(14 - i, 8, getBit(bits, i));
      for (i = 0; i < 8; i++) setFunctionModule(size - 1 - i, 8, getBit(bits, i));
      for (i = 8; i < 15; i++) setFunctionModule(8, size - 15 + i, getBit(bits, i));
      setFunctionModule(8, size - 8, true);
    }

    function drawVersion() {
      if (version < 7) return;
      var rem = version;
      for (var i = 0; i < 12; i++) rem = (rem << 1) ^ ((rem >>> 11) * 0x1F25);
      var bits = version << 12 | rem;
      for (i = 0; i < 18; i++) {
        var bit = getBit(bits, i);
        var a = size - 11 + i % 3;
        var b = Math.floor(i / 3);
        setFunctionModule(a, b, bit);
        setFunctionModule(b, a, bit);
      }
    }

    function drawFinderPattern(x, y) {
      for (var dy = -4; dy <= 4; dy++) {
        for (var dx = -4; dx <= 4; dx++) {
          var dist = Math.max(Math.abs(dx), Math.abs(dy));
          var xx = x + dx, yy = y + dy;
          if (0 <= xx && xx < size && 0 <= yy && yy < size) setFunctionModule(xx, yy, dist !== 2 && dist !== 4);
        }
      }
    }

    function drawAlignmentPattern(x, y) {
      for (var dy = -2; dy <= 2; dy++)
        for (var dx = -2; dx <= 2; dx++)
          setFunctionModule(x + dx, y + dy, Math.max(Math.abs(dx), Math.abs(dy)) !== 1);
    }

    function alignmentPositions() {
      if (version === 1) return [];
      var numAlign = Math.floor(version / 7) + 2;
      var step = Math.floor((version * 8 + numAlign * 3 + 5) / (numAlign * 4 - 4)) * 2;
      var result = [];
      for (var i = 0, pos = size - 7; i < numAlign - 1; i++, pos -= step) result.unshift(pos);
      result.unshift(6);
      return result;
    }

    function drawFunctionPatterns() {
      for (var i = 0; i < size; i++) {
        setFunctionModule(6, i, i % 2 === 0);
        setFunctionModule(i, 6, i % 2 === 0);
      }
      drawFinderPattern(3, 3);
      drawFinderPattern(size - 4, 3);
      drawFinderPattern(3, size - 4);
      var pos = alignmentPositions();
      var n = pos.length;
      for (i = 0; i < n; i++)
        for (var j = 0; j < n; j++)
          if (!((i === 0 && j === 0) || (i === 0 && j === n - 1) || (i === n - 1 && j === 0)))
            drawAlignmentPattern(pos[i], pos[j]);
      drawFormatBits(0);
      drawVersion();
    }

    function addEccAndInterleave(data) {
      var numBlocks = NUM_ERROR_CORRECTION_BLOCKS[ecl][version];
      var blockEccLen = ECC_CODEWORDS_PER_BLOCK[ecl][version];
      var rawCodewords = Math.floor(getNumRawDataModules(version) / 8);
      var numShortBlocks = numBlocks - rawCodewords % numBlocks;
      var shortBlockLen = Math.floor(rawCodewords / numBlocks);
      var blocks = [];
      var rsDiv = rsComputeDivisor(blockEccLen);
      for (var i = 0, k = 0; i < numBlocks; i++) {
        var dat = data.slice(k, k + shortBlockLen - blockEccLen + (i < numShortBlocks ? 0 : 1));
        k += dat.length;
        var ecc = rsComputeRemainder(dat, rsDiv);
        if (i < numShortBlocks) dat.push(0);
        blocks.push(dat.concat(ecc));
      }
      var result = [];
      for (i = 0; i < blocks[0].length; i++)
        for (var j = 0; j < blocks.length; j++)
          if (i !== shortBlockLen - blockEccLen || j >= numShortBlocks) result.push(blocks[j][i]);
      return result;
    }

    function drawCodewords(data) {
      var i = 0;
      for (var right = size - 1; right >= 1; right -= 2) {
        if (right === 6) right = 5;
        for (var vert = 0; vert < size; vert++) {
          for (var j = 0; j < 2; j++) {
            var x = right - j;
            var upward = ((right + 1) & 2) === 0;
            var y = upward ? size - 1 - vert : vert;
            if (!isFunction[y][x] && i < data.length * 8) {
              modules[y][x] = getBit(data[i >>> 3], 7 - (i & 7));
              i++;
            }
          }
        }
      }
    }

    function applyMask(m) {
      for (var y = 0; y < size; y++) {
        for (var x = 0; x < size; x++) {
          var invert;
          switch (m) {
            case 0: invert = (x + y) % 2 === 0; break;
            case 1: invert = y % 2 === 0; break;
            case 2: invert = x % 3 === 0; break;
            case 3: invert = (x + y) % 3 === 0; break;
            case 4: invert = (Math.floor(x / 3) + Math.floor(y / 2)) % 2 === 0; break;
            case 5: invert = x * y % 2 + x * y % 3 === 0; break;
            case 6: invert = (x * y % 2 + x * y % 3) % 2 === 0; break;
            case 7: invert = ((x + y) % 2 + x * y % 3) % 2 === 0; break;
            default: throw new Error("Unreachable");
          }
          if (!isFunction[y][x] && invert) modules[y][x] = !modules[y][x];
        }
      }
    }

    function countPatterns(h) {
      var n = h[1];
      var core = n > 0 && h[2] === n && h[3] === n * 3 && h[4] === n && h[5] === n;
      return (core && h[0] >= n * 4 && h[6] >= n ? 1 : 0) + (core && h[6] >= n * 4 && h[0] >= n ? 1 : 0);
    }
    function addHistory(len, h) {
      if (h[0] === 0) len += size;
      h.pop();
      h.unshift(len);
    }
    function terminateAndCount(color, len, h) {
      if (color) { addHistory(len, h); len = 0; }
      len += size;
      addHistory(len, h);
      return countPatterns(h);
    }

    function penaltyScore() {
      var result = 0, x, y, runColor, run, h;
      for (y = 0; y < size; y++) {
        runColor = false; run = 0; h = [0, 0, 0, 0, 0, 0, 0];
        for (x = 0; x < size; x++) {
          if (modules[y][x] === runColor) {
            run++;
            if (run === 5) result += PENALTY_N1;
            else if (run > 5) result++;
          } else {
            addHistory(run, h);
            if (!runColor) result += countPatterns(h) * PENALTY_N3;
            runColor = modules[y][x];
            run = 1;
          }
        }
        result += terminateAndCount(runColor, run, h) * PENALTY_N3;
      }
      for (x = 0; x < size; x++) {
        runColor = false; run = 0; h = [0, 0, 0, 0, 0, 0, 0];
        for (y = 0; y < size; y++) {
          if (modules[y][x] === runColor) {
            run++;
            if (run === 5) result += PENALTY_N1;
            else if (run > 5) result++;
          } else {
            addHistory(run, h);
            if (!runColor) result += countPatterns(h) * PENALTY_N3;
            runColor = modules[y][x];
            run = 1;
          }
        }
        result += terminateAndCount(runColor, run, h) * PENALTY_N3;
      }
      for (y = 0; y < size - 1; y++)
        for (x = 0; x < size - 1; x++) {
          var c = modules[y][x];
          if (c === modules[y][x + 1] && c === modules[y + 1][x] && c === modules[y + 1][x + 1]) result += PENALTY_N2;
        }
      var dark = 0;
      for (y = 0; y < size; y++) for (x = 0; x < size; x++) if (modules[y][x]) dark++;
      var total = size * size;
      var k = Math.ceil(Math.abs(dark * 20 - total * 10) / total) - 1;
      result += k * PENALTY_N4;
      return result;
    }

    drawFunctionPatterns();
    drawCodewords(addEccAndInterleave(dataCodewords));
    if (msk === -1) {
      var minPenalty = Infinity;
      for (var i = 0; i < 8; i++) {
        applyMask(i);
        drawFormatBits(i);
        var p = penaltyScore();
        if (p < minPenalty) { msk = i; minPenalty = p; }
        applyMask(i);
      }
    }
    this.mask = msk;
    applyMask(msk);
    drawFormatBits(msk);
    this.modules = modules;

  }

  // encodeText(text, ecl[, mask]): ecl 0..3 = LOW, MEDIUM, QUARTILE, HIGH;
  // mask -1 (default) picks the lowest-penalty mask. Boosts the ECC level
  // when it fits in the same version, like the original.
  function encodeText(text, ecl, mask) {
    if (mask === undefined) mask = -1;
    var segs = makeSegments(String(text));
    var version, used;
    for (version = 1; ; version++) {
      var cap = getNumDataCodewords(version, ecl) * 8;
      used = getTotalBits(segs, version);
      if (used !== -1 && used <= cap) break;
      if (version >= 40) throw new RangeError("Data too long");
    }
    for (var e = 1; e <= 3; e++) {
      // MEDIUM, QUARTILE, HIGH in that order, matching the C++ loop.
      if (used <= getNumDataCodewords(version, e) * 8) ecl = e;
    }
    var bb = [];
    segs.forEach(function (seg) {
      appendBits(bb, seg.mode.bits, 4);
      appendBits(bb, seg.numChars, numCharCountBits(seg.mode, version));
      for (var i = 0; i < seg.data.length; i++) bb.push(seg.data[i]);
    });
    var capBits = getNumDataCodewords(version, ecl) * 8;
    appendBits(bb, 0, Math.min(4, capBits - bb.length));
    appendBits(bb, 0, (8 - bb.length % 8) % 8);
    for (var pad = 0xEC; bb.length < capBits; pad ^= 0xEC ^ 0x11) appendBits(bb, pad, 8);
    var codewords = new Array(bb.length / 8).fill(0);
    for (var i = 0; i < bb.length; i++) codewords[i >>> 3] |= bb[i] << (7 - (i & 7));
    return new QrCode(version, ecl, codewords, mask);
  }

  var api = { encodeText: encodeText, Ecc: { LOW: 0, MEDIUM: 1, QUARTILE: 2, HIGH: 3 } };
  if (typeof module !== "undefined" && module.exports) module.exports = api;
  else root.OffnoteQR = api;
})(typeof window !== "undefined" ? window : this);
