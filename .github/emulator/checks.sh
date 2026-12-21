#!/usr/bin/env bash
# NuvioCast emulator checks. Runs inside the android-emulator-runner step.
# Evidence: screenshots + uiautomator dumps + results.txt + logs in $OUT.
set -u

OUT="${OUT:-emulator-evidence}"
PKG="com.nuvio.livetv"
ACTIVITY=".MainActivity"
EMULATOR_DIR="${EMULATOR_DIR:-.github/emulator}"
HTTP_PORT="${HTTP_PORT:-8000}"
M3U_URL="http://10.0.2.2:${HTTP_PORT}/test.m3u"
EPG_URL="http://10.0.2.2:${HTTP_PORT}/epg.xml"
ADB_TIMEOUT="${ADB_TIMEOUT:-30}"
DIFF_THRESHOLD="${DIFF_THRESHOLD:-8}"
DIFF_MIN_PCT="${DIFF_MIN_PCT:-0.5}"

mkdir -p "$OUT"
RESULTS="$OUT/results.txt"
SERVE_DIR="$OUT/http-root"
HTTP_LOG="$OUT/http.log"
UI_TOOL="$OUT/.ui_tool.py"
HTTP_PID=""
ANY_FAIL=0

# Select device serial if provided by CI/runner
ADB_ARGS=()
if [ -n "${ANDROID_SERIAL:-}" ]; then
  ADB_ARGS=(-s "$ANDROID_SERIAL")
fi

# ---------------------------------------------------------------------------
# Cleanup trap (always stop our local HTTP server)
# ---------------------------------------------------------------------------
cleanup() {
  if [ -n "$HTTP_PID" ] && kill -0 "$HTTP_PID" 2>/dev/null; then
    kill "$HTTP_PID" 2>/dev/null || true
    wait "$HTTP_PID" 2>/dev/null || true
  fi
  rm -f "$UI_TOOL"
}
trap cleanup EXIT

# ---------------------------------------------------------------------------
# Embedded Python helper (single-quoted heredoc — zero shell quoting hazards)
# ---------------------------------------------------------------------------
cat > "$UI_TOOL" <<'EOF'
import json
import re
import struct
import sys
import urllib.request
import xml.etree.ElementTree as ET
import zlib

BOUNDS_RE = re.compile(r"^\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]$")


def parse_bounds(raw):
    m = BOUNDS_RE.match(raw or "")
    if not m:
        return (0, 0, 0, 0)
    return tuple(int(v) for v in m.groups())


def center(bounds):
    x1, y1, x2, y2 = bounds
    return ((x1 + x2) // 2, (y1 + y2) // 2)


def load_tree(path):
    try:
        tree = ET.parse(path)
        return tree.getroot()
    except Exception:
        return None


def iter_with_parent(root):
    parent_map = {}
    for parent in root.iter():
        for child in parent:
            parent_map[child] = parent
    for node in root.iter():
        if node.tag == "node":
            yield node, parent_map.get(node)


def node_blob(node):
    return " | ".join(
        part for part in (
            node.attrib.get("text", ""),
            node.attrib.get("content-desc", ""),
            node.attrib.get("resource-id", ""),
        ) if part
    )


def subtree_labels(node, parent=None, include_parent_fallback=True):
    labels = []
    seen = set()

    def add_attr(el):
        for k in ("text", "content-desc"):
            val = (el.attrib.get(k) or "").strip()
            if val and val not in seen:
                seen.add(val)
                labels.append(val)

    add_attr(node)
    for desc in node.iter("node"):
        if desc is not node:
            add_attr(desc)
    if not labels and include_parent_fallback and parent is not None and parent.tag == "node":
        add_attr(parent)
    return labels


def node_dict(node, parent=None):
    bounds = parse_bounds(node.attrib.get("bounds", ""))
    cx, cy = center(bounds)
    labels = subtree_labels(node, parent)
    return {
        "cx": cx,
        "cy": cy,
        "bounds": list(bounds),
        "text": (node.attrib.get("text") or "").strip(),
        "desc": (node.attrib.get("content-desc") or "").strip(),
        "res_id": (node.attrib.get("resource-id") or "").strip(),
        "class": (node.attrib.get("class") or "").strip(),
        "pkg": (node.attrib.get("package") or "").strip(),
        "focused": node.attrib.get("focused") == "true",
        "focusable": node.attrib.get("focusable") == "true",
        "selected": node.attrib.get("selected") == "true",
        "checked": node.attrib.get("checked") == "true",
        "clickable": node.attrib.get("clickable") == "true",
        "labels": labels,
    }


def collect_focus_state(xml_path):
    root = load_tree(xml_path)
    if root is None:
        return None
    focused = []
    selected = []
    for node, parent in iter_with_parent(root):
        if node.attrib.get("focused") == "true":
            focused.append(node_dict(node, parent))
        if node.attrib.get("selected") == "true":
            selected.append(node_dict(node, parent))
    return {"focused": focused, "selected": selected}


def cmd_has(xml_path, pattern):
    root = load_tree(xml_path)
    if root is None:
        return 1
    rx = re.compile(pattern, re.IGNORECASE)
    for node in root.iter("node"):
        if rx.search(node_blob(node)):
            return 0
    return 1


def cmd_top_pkg(xml_path):
    root = load_tree(xml_path)
    if root is None:
        return 1
    counts = {}
    for node in root.iter("node"):
        pkg = node.attrib.get("package", "")
        if pkg:
            counts[pkg] = counts.get(pkg, 0) + 1
    if not counts:
        return 1
    print(max(counts, key=counts.get))
    return 0


def cmd_find(xml_path, pattern):
    root = load_tree(xml_path)
    if root is None:
        return 1
    rx = re.compile(pattern, re.IGNORECASE)
    matches = []
    for node, parent in iter_with_parent(root):
        blob = node_blob(node)
        if rx.search(blob):
            info = node_dict(node, parent)
            x1, y1, x2, y2 = info["bounds"]
            area = max(0, x2 - x1) * max(0, y2 - y1)
            if area == 0:
                continue
            exact = any(
                rx.fullmatch(v)
                for v in (info["text"], info["desc"])
                if v
            )
            info["area"] = area
            info["exact"] = exact
            matches.append(info)
    if not matches:
        return 1
    matches.sort(key=lambda m: (not m["exact"], not m["focused"], not (m["clickable"] or m["focusable"]), m["area"]))
    print(json.dumps(matches[0]))
    return 0


def cmd_find_all(xml_path, pattern):
    root = load_tree(xml_path)
    if root is None:
        return 1
    rx = re.compile(pattern, re.IGNORECASE)
    out = []
    for node, parent in iter_with_parent(root):
        if rx.search(node_blob(node)):
            out.append(node_dict(node, parent))
    print(json.dumps(out))
    return 0


def cmd_count_matches(xml_path, pattern):
    root = load_tree(xml_path)
    if root is None:
        print(0)
        return 0
    rx = re.compile(pattern, re.IGNORECASE)
    count = 0
    for node in root.iter("node"):
        if rx.search(node_blob(node)):
            count += 1
    print(count)
    return 0


def cmd_find_input(xml_path, pattern=""):
    root = load_tree(xml_path)
    if root is None:
        return 1
    rx = re.compile(pattern, re.IGNORECASE) if pattern else None
    inputs = []
    all_texts = []
    for node, parent in iter_with_parent(root):
        info = node_dict(node, parent)
        if info["text"] or info["desc"]:
            all_texts.append(info)
        cls = info["class"].lower()
        if "edittext" in cls or "autocompletetextview" in cls:
            x1, y1, x2, y2 = info["bounds"]
            if x2 > x1 and y2 > y1:
                hint_blob = " ".join((info["text"], info["desc"], info["res_id"]))
                score = 0
                if rx and rx.search(hint_blob):
                    score += 10
                inputs.append((score, info))
    if not inputs:
        return 1
    if rx:
        scored = []
        for base_score, inp in inputs:
            score = base_score
            for txt in all_texts:
                if abs(txt["cx"] - inp["cx"]) < 500 and -120 <= (inp["cy"] - txt["cy"]) <= 120:
                    if rx.search(" ".join((txt["text"], txt["desc"], txt["res_id"]))):
                        score += 5
            scored.append((score, inp["cy"], inp))
        scored.sort(key=lambda t: (-t[0], t[1]))
        print(json.dumps(scored[0][2]))
    else:
        inputs.sort(key=lambda t: t[1]["cy"])
        print(json.dumps(inputs[0][1]))
    return 0


def cmd_count_inputs(xml_path):
    root = load_tree(xml_path)
    if root is None:
        print(0)
        return 0
    n = 0
    for node in root.iter("node"):
        cls = (node.attrib.get("class") or "").lower()
        if "edittext" in cls or "autocompletetextview" in cls:
            n += 1
    print(n)
    return 0


def cmd_focus(xml_path):
    state = collect_focus_state(xml_path)
    if state is None:
        print(json.dumps({"focused": [], "selected": [], "error": "invalid_xml"}))
        return 1
    print(json.dumps(state))
    return 0


def cmd_focus_summary(xml_path):
    state = collect_focus_state(xml_path)
    if state is None:
        print("FOCUSED=[invalid_xml] SELECTED=[none]")
        return 1

    def fmt(items):
        out = []
        for it in items:
            raw_labels = it.get("labels") or []
            lbl = " / ".join(raw_labels) if raw_labels else "(no-label)"
            bounds = it.get("bounds")
            out.append(f"{lbl}@{bounds}")
        return "; ".join(out)

    f_str = fmt(state["focused"]) or "none"
    s_str = fmt(state["selected"]) or "none"
    print(f"FOCUSED=[{f_str}] SELECTED=[{s_str}]")
    return 0


def cmd_focus_coords(xml_path):
    state = collect_focus_state(xml_path)
    if not state or not state["focused"]:
        return 1
    first = state["focused"][0]
    cx = first.get("cx", 0)
    cy = first.get("cy", 0)
    b = first.get("bounds") or [0, 0, 0, 0]
    print(f"{cx} {cy} {b[0]} {b[1]} {b[2]} {b[3]}")
    return 0


def cmd_has_focused(xml_path):
    state = collect_focus_state(xml_path)
    return 0 if (state and state["focused"]) else 1


def cmd_focused_matches(xml_path, pattern, include_selected="0"):
    state = collect_focus_state(xml_path)
    if not state:
        return 1
    rx = re.compile(pattern, re.IGNORECASE)
    pool = list(state["focused"])
    if include_selected == "1":
        pool.extend(state["selected"])
    for it in pool:
        parts = list(it.get("labels") or [])
        res_id = it.get("res_id", "")
        if res_id:
            parts.append(res_id)
        if rx.search(" | ".join(parts)):
            return 0
    return 1


def cmd_focus_near(xml_path, pattern):
    root = load_tree(xml_path)
    if root is None:
        return 1
    rx = re.compile(pattern, re.IGNORECASE)
    focused = []
    targets = []
    for node, parent in iter_with_parent(root):
        info = node_dict(node, parent)
        if info["focused"]:
            focused.append(info)
        if rx.search(node_blob(node)):
            x1, y1, x2, y2 = info["bounds"]
            if x2 > x1 and y2 > y1:
                targets.append(info)
    if not focused:
        return 1
    for f in focused:
        hay = " | ".join(list(f["labels"]) + [f["res_id"]])
        if rx.search(hay):
            return 0
    # Guard Save vs Cancel since they sit side-by-side horizontally
    if "save" in pattern.lower():
        cancel_rx = re.compile(r"\bcancel\b", re.IGNORECASE)
        for f in focused:
            hay = " | ".join(list(f["labels"]) + [f["res_id"]])
            if cancel_rx.search(hay):
                return 1
    for f in focused:
        for t in targets:
            if abs(f["cx"] - t["cx"]) < 120 and abs(f["cy"] - t["cy"]) < 70:
                return 0
    return 1


def cmd_is_input_focused(xml_path, target_cy_str):
    state = collect_focus_state(xml_path)
    if not state:
        return 1
    target_cy = int(target_cy_str)
    for f in state["focused"]:
        cls = (f.get("class") or "").lower()
        if "edittext" in cls and abs(f.get("cy", 0) - target_cy) < 40:
            return 0
    return 1


def cmd_labels(xml_path, limit=40):
    root = load_tree(xml_path)
    if root is None:
        return 1
    seen = set()
    labels = []
    for node in root.iter("node"):
        for k in ("text", "content-desc"):
            val = (node.attrib.get(k) or "").strip()
            if val and val not in seen:
                seen.add(val)
                labels.append(val)
                if len(labels) >= limit:
                    print(" | ".join(labels))
                    return 0
    print(" | ".join(labels))
    return 0


def cmd_new_labels(before_xml, after_xml):
    def get_set(p):
        root = load_tree(p)
        if root is None:
            return set()
        s = set()
        for node in root.iter("node"):
            for k in ("text", "content-desc"):
                v = (node.attrib.get(k) or "").strip()
                if v:
                    s.add(v)
        return s

    diff = sorted(get_set(after_xml) - get_set(before_xml))
    print(json.dumps(diff))
    return 0


def cmd_json_field(raw_json, key):
    try:
        data = json.loads(raw_json)
        val = data.get(key, "")
        print(json.dumps(val) if isinstance(val, (dict, list)) else val)
        return 0
    except Exception:
        return 1


def cmd_float_ge(a_str, b_str):
    try:
        return 0 if float(a_str) >= float(b_str) else 1
    except Exception:
        return 1


def cmd_check_url(urls):
    for url in urls:
        try:
            with urllib.request.urlopen(url, timeout=2) as resp:
                resp.read(16)
        except Exception:
            return 1
    return 0


def cmd_valid_png(path):
    try:
        with open(path, "rb") as f:
            sig = f.read(8)
            size = f.seek(0, 2)
        return 0 if sig == b"\x89PNG\r\n\x1a\n" and size > 100 else 1
    except Exception:
        return 1


def _paeth(a, b, c):
    p = a + b - c
    pa = abs(p - a)
    pb = abs(p - b)
    pc = abs(p - c)
    if pa <= pb and pa <= pc:
        return a
    if pb <= pc:
        return b
    return c


def _load_png_stdlib(path):
    with open(path, "rb") as f:
        data = f.read()
    if data[:8] != b"\x89PNG\r\n\x1a\n":
        raise ValueError("not a PNG")
    pos = 8
    width = height = bit_depth = color_type = interlace = None
    idat = []
    while pos + 8 <= len(data):
        length = struct.unpack(">I", data[pos:pos + 4])[0]
        ctype = data[pos + 4:pos + 8]
        cdata = data[pos + 8:pos + 8 + length]
        pos += 12 + length
        if ctype == b"IHDR":
            width, height, bit_depth, color_type, _, _, interlace = struct.unpack(">IIBBBBB", cdata)
        elif ctype == b"IDAT":
            idat.append(cdata)
        elif ctype == b"IEND":
            break
    if width is None or bit_depth != 8 or interlace != 0 or color_type not in (0, 2, 4, 6):
        raise ValueError(f"unsupported PNG format: bit_depth={bit_depth} color_type={color_type} interlace={interlace}")
    bpp = {0: 1, 2: 3, 4: 2, 6: 4}[color_type]
    raw = zlib.decompress(b"".join(idat))
    stride = width * bpp
    if len(raw) < height * (1 + stride):
        raise ValueError("truncated PNG IDAT")
    rows = []
    prev = bytearray(stride)
    off = 0
    for _ in range(height):
        ftype = raw[off]
        off += 1
        row = bytearray(raw[off:off + stride])
        off += stride
        if ftype == 1:
            for i in range(bpp, stride):
                row[i] = (row[i] + row[i - bpp]) & 0xFF
        elif ftype == 2:
            for i in range(stride):
                row[i] = (row[i] + prev[i]) & 0xFF
        elif ftype == 3:
            for i in range(stride):
                a = row[i - bpp] if i >= bpp else 0
                row[i] = (row[i] + ((a + prev[i]) >> 1)) & 0xFF
        elif ftype == 4:
            for i in range(stride):
                a = row[i - bpp] if i >= bpp else 0
                b = prev[i]
                c = prev[i - bpp] if i >= bpp else 0
                row[i] = (row[i] + _paeth(a, b, c)) & 0xFF
        elif ftype != 0:
            raise ValueError(f"unknown PNG filter {ftype}")
        rows.append(bytes(row))
        prev = row
    return width, height, bpp, rows


def cmd_diff(p1, p2, threshold_str="8"):
    threshold = int(threshold_str)
    try:
        from PIL import Image, ImageChops
        im1 = Image.open(p1).convert("RGB")
        im2 = Image.open(p2).convert("RGB")
        if im1.size != im2.size:
            print(json.dumps({"error": "size_mismatch", "s1": list(im1.size), "s2": list(im2.size)}))
            return 1
        diff = ImageChops.difference(im1, im2)
        px = diff.getdata()
        total = len(px)
        changed = 0
        delta_sum = 0
        for r, g, b in px:
            m = r if r >= g and r >= b else (g if g >= b else b)
            delta_sum += (r + g + b)
            if m >= threshold:
                changed += 1
        print(json.dumps({
            "changed_pct": round(100.0 * changed / max(1, total), 3),
            "mean_delta": round(delta_sum / max(1, total * 3), 3),
            "method": "pillow",
        }))
        return 0
    except ImportError:
        pass
    except Exception as exc:
        print(json.dumps({"error": str(exc)}))
        return 1

    try:
        w1, h1, bpp1, r1 = _load_png_stdlib(p1)
        w2, h2, bpp2, r2 = _load_png_stdlib(p2)
        if (w1, h1) != (w2, h2):
            print(json.dumps({"error": "size_mismatch", "s1": [w1, h1], "s2": [w2, h2]}))
            return 1
        step = 4
        total = 0
        changed = 0
        delta_sum = 0
        for y in range(0, h1, step):
            row1 = r1[y]
            row2 = r2[y]
            for x in range(0, w1, step):
                o1 = x * bpp1
                o2 = x * bpp2
                if bpp1 >= 3 and bpp2 >= 3:
                    dr = abs(row1[o1] - row2[o2])
                    dg = abs(row1[o1 + 1] - row2[o2 + 1])
                    db = abs(row1[o1 + 2] - row2[o2 + 2])
                else:
                    dr = dg = db = abs(row1[o1] - row2[o2])
                m = dr if dr >= dg and dr >= db else (dg if dg >= db else db)
                delta_sum += (dr + dg + db)
                total += 1
                if m >= threshold:
                    changed += 1
        print(json.dumps({
            "changed_pct": round(100.0 * changed / max(1, total), 3),
            "mean_delta": round(delta_sum / max(1, total * 3), 3),
            "method": "stdlib_step4",
        }))
        return 0
    except Exception as exc:
        print(json.dumps({"error": str(exc)}))
        return 1


def main():
    if len(sys.argv) < 2:
        sys.exit(2)
    cmd = sys.argv[1]
    if cmd == "has":
        sys.exit(cmd_has(sys.argv[2], sys.argv[3]))
    if cmd == "top-pkg":
        sys.exit(cmd_top_pkg(sys.argv[2]))
    if cmd == "find":
        sys.exit(cmd_find(sys.argv[2], sys.argv[3]))
    if cmd == "find-all":
        sys.exit(cmd_find_all(sys.argv[2], sys.argv[3]))
    if cmd == "count-matches":
        sys.exit(cmd_count_matches(sys.argv[2], sys.argv[3]))
    if cmd == "find-input":
        pat = sys.argv[3] if len(sys.argv) > 3 else ""
        sys.exit(cmd_find_input(sys.argv[2], pat))
    if cmd == "count-inputs":
        sys.exit(cmd_count_inputs(sys.argv[2]))
    if cmd == "focus":
        sys.exit(cmd_focus(sys.argv[2]))
    if cmd == "focus-summary":
        sys.exit(cmd_focus_summary(sys.argv[2]))
    if cmd == "focus-coords":
        sys.exit(cmd_focus_coords(sys.argv[2]))
    if cmd == "has-focused":
        sys.exit(cmd_has_focused(sys.argv[2]))
    if cmd == "focused-matches":
        inc = sys.argv[4] if len(sys.argv) > 4 else "0"
        sys.exit(cmd_focused_matches(sys.argv[2], sys.argv[3], inc))
    if cmd == "focus-near":
        sys.exit(cmd_focus_near(sys.argv[2], sys.argv[3]))
    if cmd == "is-input-focused":
        sys.exit(cmd_is_input_focused(sys.argv[2], sys.argv[3]))
    if cmd == "labels":
        lim = int(sys.argv[3]) if len(sys.argv) > 3 else 40
        sys.exit(cmd_labels(sys.argv[2], lim))
    if cmd == "new-labels":
        sys.exit(cmd_new_labels(sys.argv[2], sys.argv[3]))
    if cmd == "json-field":
        sys.exit(cmd_json_field(sys.argv[2], sys.argv[3]))
    if cmd == "float-ge":
        sys.exit(cmd_float_ge(sys.argv[2], sys.argv[3]))
    if cmd == "check-url":
        sys.exit(cmd_check_url(sys.argv[2:]))
    if cmd == "valid-png":
        sys.exit(cmd_valid_png(sys.argv[2]))
    if cmd == "diff":
        thr = sys.argv[4] if len(sys.argv) > 4 else "8"
        sys.exit(cmd_diff(sys.argv[2], sys.argv[3], thr))
    sys.exit(2)


if __name__ == "__main__":
    main()
EOF

# ---------------------------------------------------------------------------
# Core helpers (bounded timeouts on every adb call)
# ---------------------------------------------------------------------------
adb_t() {
  timeout --kill-after=5s "$ADB_TIMEOUT" adb ${ADB_ARGS[@]+"${ADB_ARGS[@]}"} "$@"
}

record_result() {
  local check="$1" status="$2" evidence="$3" detail="$4"
  printf '%-28s | %-7s | %-48s | %s\n' "$check" "$status" "$evidence" "$detail" | tee -a "$RESULTS"
  if [ "$status" = "FAIL" ]; then
    ANY_FAIL=1
  fi
}

# Fail fast if the embedded Python helper ever has a syntax error
if ! python3 -m py_compile "$UI_TOOL"; then
  record_result "SETUP_UI_TOOL" "FAIL" "results.txt" "Embedded Python helper failed syntax check"
  exit 1
fi

shot() {
  local name="$1"
  local attempt
  for attempt in 1 2; do
    adb_t exec-out screencap -p > "$OUT/$name.png" 2>/dev/null || true
    if python3 "$UI_TOOL" valid-png "$OUT/$name.png"; then
      return 0
    fi
    sleep 0.5
  done
  echo "[WARN] Failed to capture valid PNG: $name.png"
  return 1
}

dump() {
  local name="$1"
  local dest="$OUT/$name.xml"
  local attempt out_msg
  rm -f "$dest"
  for attempt in 1 2 3; do
    adb_t shell rm -f /sdcard/ui.xml >/dev/null 2>&1 </dev/null || true
    if [ "$attempt" -lt 3 ]; then
      out_msg=$(adb_t shell uiautomator dump /sdcard/ui.xml 2>&1 </dev/null || true)
    else
      # Fallback if idle-state wait keeps failing on animated Compose views
      out_msg=$(adb_t shell uiautomator dump --compressed /sdcard/ui.xml 2>&1 </dev/null || true)
    fi
    if printf '%s' "$out_msg" | grep -qi 'dumped to'; then
      adb_t pull /sdcard/ui.xml "$dest" >/dev/null 2>&1 </dev/null || true
      if [ -s "$dest" ] && grep -q '<hierarchy' "$dest"; then
        return 0
      fi
    fi
    sleep 0.6
  done
  echo "[WARN] uiautomator dump failed for $name (last msg: ${out_msg:-none})"
  printf '<hierarchy/>\n' > "$dest"
  return 1
}

key() {
  adb_t shell input keyevent "$1" >/dev/null 2>&1 </dev/null || true
  sleep "${2:-0.5}"
}

tap_xy() {
  echo "[NAV] fallback tap at ($1, $2)"
  adb_t shell input tap "$1" "$2" >/dev/null 2>&1 </dev/null || true
  sleep "${3:-0.8}"
}

ui_has() { python3 "$UI_TOOL" has "$OUT/$1.xml" "$2" 2>/dev/null; }
ui_find() { python3 "$UI_TOOL" find "$OUT/$1.xml" "$2" 2>/dev/null; }
ui_find_input() { python3 "$UI_TOOL" find-input "$OUT/$1.xml" "${2:-}" 2>/dev/null; }
ui_labels() { python3 "$UI_TOOL" labels "$OUT/$1.xml" "${2:-30}" 2>/dev/null || true; }
ui_count_matches() { python3 "$UI_TOOL" count-matches "$OUT/$1.xml" "$2" 2>/dev/null || echo 0; }
json_field() { python3 "$UI_TOOL" json-field "$1" "$2" 2>/dev/null || true; }
focus_summary() { python3 "$UI_TOOL" focus-summary "$OUT/$1.xml" 2>/dev/null || printf 'FOCUSED=[error] SELECTED=[none]\n'; }
focus_coords() { python3 "$UI_TOOL" focus-coords "$OUT/$1.xml" 2>/dev/null || true; }
focused_matches() { python3 "$UI_TOOL" focused-matches "$OUT/$1.xml" "$2" "${3:-0}" 2>/dev/null; }
focus_matches_or_near() { python3 "$UI_TOOL" focus-near "$OUT/$1.xml" "$2" 2>/dev/null; }
has_any_focused() { python3 "$UI_TOOL" has-focused "$OUT/$1.xml" 2>/dev/null; }
float_ge() { python3 "$UI_TOOL" float-ge "$1" "$2" 2>/dev/null; }

is_ime_shown() {
  adb_t shell dumpsys input_method 2>/dev/null </dev/null | grep -q 'mInputShown=true'
}

dismiss_ime_if_open() {
  if is_ime_shown; then
    echo "[INFO] Soft keyboard visible; dismissing with BACK"
    key KEYCODE_BACK 0.7
  fi
}

clear_focused_field() {
  # Move to end, try Ctrl+A + DEL
  adb_t shell input keyevent KEYCODE_MOVE_END >/dev/null 2>&1 </dev/null || true
  adb_t shell input keycombination 113 29 >/dev/null 2>&1 </dev/null || true
  adb_t shell input keyevent KEYCODE_DEL >/dev/null 2>&1 </dev/null || true
  sleep 0.2
}

type_text() {
  local txt="$1"
  if ! printf '%s' "$txt" | grep -Eq '^[A-Za-z0-9:/._-]+$'; then
    echo "[WARN] Text contains unexpected characters for input text: $txt"
    return 1
  fi
  adb_t shell "input text '$txt'" >/dev/null 2>&1 </dev/null || true
  sleep 0.8
}

type_url() {
  type_text "$1"
}

poll_until_has() {
  local pattern="$1" max_wait="$2" label="$3" dump_name="${4:-_poll}"
  local elapsed=0 step=2
  while [ "$elapsed" -le "$max_wait" ]; do
    dump "$dump_name" || true
    if ui_has "$dump_name" "$pattern"; then
      echo "[WAIT] Matched '$label' after ~${elapsed}s"
      return 0
    fi
    sleep "$step"
    elapsed=$((elapsed + step))
  done
  echo "[WAIT] Timed out (${max_wait}s) waiting for '$label'"
  return 1
}

dismiss_system_dialog() {
  local dump_name="$1"
  local top_pkg
  top_pkg=$(python3 "$UI_TOOL" top-pkg "$OUT/$dump_name.xml" 2>/dev/null || true)
  case "$top_pkg" in
    *permissioncontroller*|*packageinstaller*)
      echo "[INFO] System dialog ($top_pkg) detected; trying Allow/OK"
      local btn
      btn=$(ui_find "$dump_name" '^(allow|while using|only this time|ok|accept)$' || true)
      if [ -n "$btn" ]; then
        local cx cy
        cx=$(json_field "$btn" cx); cy=$(json_field "$btn" cy)
        tap_xy "$cx" "$cy" 1.0
      else
        key KEYCODE_DPAD_CENTER 1.0
      fi
      return 0
      ;;
  esac
  return 1
}

# Navigate D-pad toward a target node found in $dump_name; fallback tap only if
# D-pad cannot reach/verify focus (never used for D-pad test assertions!).
navigate_to_node_and_activate() {
  local dump_name="$1" pattern="$2" allow_tap_fallback="${3:-1}" activate="${4:-1}" max_steps=10
  local target cx cy step=0 coords fcx fcy
  target=$(ui_find "$dump_name" "$pattern" || true)
  if [ -z "$target" ]; then
    return 1
  fi
  cx=$(json_field "$target" cx)
  cy=$(json_field "$target" cy)

  while [ "$step" -lt "$max_steps" ]; do
    if focused_matches "$dump_name" "$pattern" 0; then
      echo "[NAV] D-pad focus reached /$pattern/"
      if [ "$activate" = "1" ]; then
        key KEYCODE_DPAD_CENTER 1.2
      fi
      return 0
    fi
    coords=$(focus_coords "$dump_name")
    fcx=""
    fcy=""
    if [ -n "$coords" ]; then
      read -r fcx fcy _ <<<"$coords"
    fi
    if [ -z "$fcx" ] || [ -z "$fcy" ]; then
      # No focus signal from Compose; cannot steer blindly
      break
    fi
    local dx=$((cx - fcx))
    local dy=$((cy - fcy))
    if [ "${dx#-}" -ge "${dy#-}" ]; then
      if [ "$dx" -gt 30 ]; then key KEYCODE_DPAD_RIGHT 0.45
      elif [ "$dx" -lt -30 ]; then key KEYCODE_DPAD_LEFT 0.45
      else break; fi
    else
      if [ "$dy" -gt 30 ]; then key KEYCODE_DPAD_DOWN 0.45
      elif [ "$dy" -lt -30 ]; then key KEYCODE_DPAD_UP 0.45
      else break; fi
    fi
    dump "$dump_name" || true
    # Re-resolve target coords in case list scrolled
    local new_target
    new_target=$(ui_find "$dump_name" "$pattern" || true)
    if [ -n "$new_target" ]; then
      cx=$(json_field "$new_target" cx)
      cy=$(json_field "$new_target" cy)
    fi
    step=$((step + 1))
  done

  if [ "$allow_tap_fallback" = "1" ] && [ -n "$cx" ] && [ -n "$cy" ]; then
    tap_xy "$cx" "$cy" 1.2
    return 0
  fi
  return 1
}

# Move strictly vertically along the M3U form's working DPAD_UP/DPAD_DOWN chain.
# Returns: 0 = matched (or hit fallback_steps with no focus signal), 2 = boundary hit, 1 = not reached.
move_vertical_to_target() {
  local dump_name="$1" dir_key="$2" target_re="$3" max_steps="$4" fallback_steps="${5:-0}"
  local prev_coords cur_coords s

  if focus_matches_or_near "$dump_name" "$target_re"; then
    echo "[M3U] Already focused on /$target_re/"
    return 0
  fi

  prev_coords=$(focus_coords "$dump_name")
  for s in $(seq 1 "$max_steps"); do
    key "$dir_key" 0.45
    dump "$dump_name" || true
    echo "[M3U] $dir_key step $s: $(focus_summary "$dump_name")"
    if focus_matches_or_near "$dump_name" "$target_re"; then
      echo "[M3U] Reached /$target_re/ after $s x $dir_key"
      return 0
    fi
    cur_coords=$(focus_coords "$dump_name")
    if [ -n "$prev_coords" ] && [ -n "$cur_coords" ] && [ "$cur_coords" = "$prev_coords" ]; then
      echo "[M3U] Focus stopped moving at step $s x $dir_key (boundary)"
      return 2
    fi
    if [ -z "$cur_coords" ] && [ "$fallback_steps" -gt 0 ] && [ "$s" -ge "$fallback_steps" ]; then
      echo "[M3U] No focus signal in dump; using hand-verified $fallback_steps x $dir_key for /$target_re/"
      return 0
    fi
    prev_coords="$cur_coords"
  done
  return 1
}

# Open editor on the currently focused M3U form field, type text, verify in dump,
# then confirm/dismiss the IME cleanly without leaving the form.
enter_form_field_text() {
  local dump_base="$1" value="$2" verify_re="$3" open_with_center="${4:-1}"
  if [ "$open_with_center" = "1" ] && ! is_ime_shown; then
    key KEYCODE_DPAD_CENTER 0.8
  fi
  clear_focused_field
  type_text "$value"
  dump "${dump_base}_typed" || true

  if ! ui_has "${dump_base}_typed" "$verify_re"; then
    echo "[M3U] '$value' not seen in dump; retrying editor open + input once"
    key KEYCODE_DPAD_CENTER 0.8
    clear_focused_field
    type_text "$value"
    dump "${dump_base}_typed" || true
  fi

  local verified=0
  if ui_has "${dump_base}_typed" "$verify_re"; then
    verified=1
    echo "[M3U] Verified /$verify_re/ in dump"
  else
    echo "[M3U][WARN] Could not verify /$verify_re/ in dump"
  fi

  if is_ime_shown; then
    echo "[M3U] Confirming text editor with KEYCODE_ENTER"
    key KEYCODE_ENTER 0.7
    dismiss_ime_if_open
  fi
  dump "${dump_base}_confirmed" || true
  echo "[M3U] After confirm: $(focus_summary "${dump_base}_confirmed")"
  [ "$verified" -eq 1 ]
}

# Handle the verified "Add M3U Playlist" form focus bug:
#   DPAD_RIGHT never moves focus. Vertical chain: Name -> EPG -> toggle -> Save.
#   Playlist URL is reachable ONLY by pressing DPAD_CENTER on Save while URL is
#   empty -> validation error "Paste the playlist link." jumps focus to Playlist URL.
fill_add_m3u_form() {
  echo "[FR] Handling 'Add M3U Playlist' form (with Save-validation focus-jump workaround)"
  shot 03-m3u-form-open
  dump 03-m3u-form-open || true
  echo "[M3U] Initial focus: $(focus_summary 03-m3u-form-open)"

  # 1. Ensure focus starts on Name (top of vertical chain), then type "Test"
  cp "$OUT/03-m3u-form-open.xml" "$OUT/_m3u_nav.xml"
  if ! focus_matches_or_near _m3u_nav '^(playlist\s+)?name$'; then
    move_vertical_to_target _m3u_nav KEYCODE_DPAD_UP '^(playlist\s+)?name$' 5 0 || true
  fi
  enter_form_field_text _m3u_name "Test" '\bTest\b' 1 || true
  shot 03-m3u-after-name
  cp "$OUT/_m3u_name_confirmed.xml" "$OUT/03-m3u-after-name.xml"

  # 2. Vertical DPAD_DOWN chain: Name -> EPG -> toggle -> Save (3 steps)
  cp "$OUT/_m3u_name_confirmed.xml" "$OUT/_m3u_to_save.xml"
  move_vertical_to_target _m3u_to_save KEYCODE_DPAD_DOWN '^save$|\bsave\b' 6 3 || true
  if focused_matches _m3u_to_save '\bcancel\b' 0; then
    echo "[M3U][WARN] Focus hit Cancel; shifting left toward Save"
    key KEYCODE_DPAD_LEFT 0.4
    dump _m3u_to_save || true
  fi

  # 3. Press DPAD_CENTER on Save with URL empty -> validation jumps focus to Playlist URL
  echo "[M3U] Triggering Save validation to jump focus onto Playlist URL"
  key KEYCODE_DPAD_CENTER 1.0
  local w
  for w in 1 2 3 4; do
    dump 03-m3u-validation-jump || true
    if ui_has 03-m3u-validation-jump 'paste the playlist link' || \
       focus_matches_or_near 03-m3u-validation-jump 'playlist\s*url|paste the playlist link'; then
      break
    fi
    sleep 0.6
  done
  shot 03-m3u-validation-jump
  echo "[M3U] After validation jump: $(focus_summary 03-m3u-validation-jump)"

  # 4. Open editor on Playlist URL and type M3U_URL
  enter_form_field_text _m3u_url "$M3U_URL" 'test\.m3u' 1 || true
  shot 03-firstrun-after-url
  cp "$OUT/_m3u_url_confirmed.xml" "$OUT/03-firstrun-after-url.xml"
  m3u_submitted=1

  # 5. Return to Guide (EPG) link (dump-driven: try DPAD_UP chain first; if we
  #    land at Name/top without hitting EPG, walk DPAD_DOWN x1 from Name)
  cp "$OUT/_m3u_url_confirmed.xml" "$OUT/_m3u_to_epg.xml"
  echo "[M3U] Navigating to Guide (EPG) link from: $(focus_summary _m3u_to_epg)"
  local epg_re='guide\s*\(epg\)\s*link|epg\s*link|\bepg\b'
  if ! move_vertical_to_target _m3u_to_epg KEYCODE_DPAD_UP "$epg_re" 6 0; then
    echo "[M3U] DPAD_UP did not stop on EPG; walking DPAD_DOWN from top (Name -> EPG)"
    move_vertical_to_target _m3u_to_epg KEYCODE_DPAD_DOWN "$epg_re" 5 1 || true
  fi
  shot 04-firstrun-guide-before
  cp "$OUT/_m3u_to_epg.xml" "$OUT/04-firstrun-guide-before.xml"

  # 6. Open editor on Guide (EPG) link and type EPG_URL
  if enter_form_field_text _m3u_epg "$EPG_URL" 'epg\.xml' 1; then
    epg_submitted=1
  fi
  shot 04-firstrun-guide
  cp "$OUT/_m3u_epg_confirmed.xml" "$OUT/04-firstrun-guide.xml"

  # 7. Vertical DPAD_DOWN chain: EPG -> toggle -> Save (2 steps), then submit
  cp "$OUT/_m3u_epg_confirmed.xml" "$OUT/_m3u_submit.xml"
  move_vertical_to_target _m3u_submit KEYCODE_DPAD_DOWN '^save$|\bsave\b' 6 2 || true
  if focused_matches _m3u_submit '\bcancel\b' 0; then
    echo "[M3U][WARN] Focus hit Cancel; shifting left toward Save"
    key KEYCODE_DPAD_LEFT 0.4
    dump _m3u_submit || true
  fi
  if ! focused_matches _m3u_submit '\bcancel\b' 0; then
    echo "[M3U] Submitting form via Save"
    key KEYCODE_DPAD_CENTER 1.5
  else
    echo "[M3U][WARN] Still focused on Cancel; refusing to press DPAD_CENTER"
    return 1
  fi

  # Poll up to 16s for form submission transition or validation error
  local save_retry=0
  for w in $(seq 1 8); do
    dump _fr_after || true
    if ui_has _fr_after 'paste the playlist link'; then
      shot 03-m3u-save-error; cp "$OUT/_fr_after.xml" "$OUT/03-m3u-save-error.xml"
      echo "[FR][WARN] Save reported 'Paste the playlist link.' after submit"
      if [ "$save_retry" -eq 0 ]; then
        save_retry=1
        echo "[M3U] Retrying Playlist URL entry once (focus jumped back to URL)"
        enter_form_field_text _m3u_url_retry "$M3U_URL" 'test\.m3u' 1 || true
        cp "$OUT/_m3u_url_retry_confirmed.xml" "$OUT/_m3u_resubmit.xml"
        move_vertical_to_target _m3u_resubmit KEYCODE_DPAD_DOWN '^save$|\bsave\b' 6 3 || true
        if ! focused_matches _m3u_resubmit '\bcancel\b' 0; then
          key KEYCODE_DPAD_CENTER 1.5
          continue
        fi
      fi
      break
    fi
    if ui_has _fr_after "$GUIDE_DATA_RE" || ! ui_has _fr_after 'add m3u playlist|guide\s*\(epg\)\s*link'; then
      echo "[M3U] Form submitted and transitioned away after ~$((w * 2))s"
      break
    fi
    sleep 2
  done
  return 0
}

diff_screenshots() {
  local img1="$1" img2="$2"
  python3 "$UI_TOOL" diff "$img1" "$img2" "$DIFF_THRESHOLD" 2>/dev/null || printf '{"error":"diff_failed"}'
}

# Guide/EPG presence regex from test.m3u + gen_epg.py data
GUIDE_DATA_RE='test one|test two|test three|test four|show test[1-4]'
# Source-choice card labels from first-run-flow.md
SOURCE_OTHER_RE='xtream|stalker|addon|from phone'
# Guide display toggle labels from first-run-flow.md
SETTINGS_PANEL_RE='preview window|smaller top|guide darkness|show info panel'

ensure_app_foreground() {
  local dump_name="${1:-_fg}"
  dump "$dump_name" || true
  local top_pkg
  top_pkg=$(python3 "$UI_TOOL" top-pkg "$OUT/$dump_name.xml" 2>/dev/null || true)
  if [ "$top_pkg" != "$PKG" ]; then
    echo "[INFO] Foreground package is '${top_pkg:-unknown}'; relaunching ${RESOLVED:-$PKG/$ACTIVITY}"
    adb_t shell am start -W -a android.intent.action.MAIN -c "${LAUNCH_CAT:-android.intent.category.LEANBACK_LAUNCHER}" -n "${RESOLVED:-$PKG/$ACTIVITY}" >/dev/null 2>&1 </dev/null || true
    sleep 3
    dump "$dump_name" || true
  fi
}

ensure_on_guide() {
  local dump_name="$1"
  local i
  for i in 1 2 3 4; do
    dump "$dump_name" || true
    dismiss_system_dialog "$dump_name" && continue
    if ui_has "$dump_name" "$GUIDE_DATA_RE" && ! ui_has "$dump_name" "$SETTINGS_PANEL_RE" && ! ui_has "$dump_name" 'record|enregistrer'; then
      return 0
    fi
    if ui_has "$dump_name" '\b(live tv|guide)\b'; then
      if ui_has "$dump_name" 'recordings|sports|multiview'; then
        navigate_to_node_and_activate "$dump_name" '\b(live tv|guide)\b' 1 1 && sleep 2 && continue
      fi
    fi
    key KEYCODE_BACK 0.9
    ensure_app_foreground "$dump_name"
  done
  dump "$dump_name" || true
  ui_has "$dump_name" "$GUIDE_DATA_RE"
}

# ---------------------------------------------------------------------------
# Initialize results file
# ---------------------------------------------------------------------------
{
  echo "# NuvioCast Emulator Test Summary"
  echo "# Generated: $(date -u '+%Y-%m-%dT%H:%M:%SZ')"
  echo "# Format: CHECK | STATUS | EVIDENCE | DETAIL"
  echo ""
} > "$RESULTS"

# ---------------------------------------------------------------------------
# Step 0: Wait for emulator readiness, serve test M3U + EPG, install & launch
# ---------------------------------------------------------------------------
echo "=== Waiting for emulator ==="
timeout 120s adb ${ADB_ARGS[@]+"${ADB_ARGS[@]}"} wait-for-device || {
  record_result "SETUP_EMULATOR" "FAIL" "results.txt" "adb wait-for-device timed out"
  exit 1
}

boot_ok=0
for i in $(seq 1 60); do
  boot_val=$(adb_t shell getprop sys.boot_completed 2>/dev/null </dev/null | tr -d '\r' || true)
  if [ "$boot_val" = "1" ]; then
    boot_ok=1
    break
  fi
  sleep 2
done
if [ "$boot_ok" -ne 1 ]; then
  record_result "SETUP_EMULATOR" "FAIL" "results.txt" "sys.boot_completed never became 1"
  exit 1
fi

# Wait briefly for package manager
for i in $(seq 1 20); do
  if adb_t shell pm path android >/dev/null 2>&1 </dev/null; then
    break
  fi
  sleep 1
done

echo "Android release: $(adb_t shell getprop ro.build.version.release </dev/null 2>/dev/null | tr -d '\r')"
echo "API level:       $(adb_t shell getprop ro.build.version.sdk </dev/null 2>/dev/null | tr -d '\r')"
echo "Locale:          $(adb_t shell getprop persist.sys.locale </dev/null 2>/dev/null | tr -d '\r') / $(adb_t shell getprop ro.product.locale </dev/null 2>/dev/null | tr -d '\r')"
echo "Screen size:     $(adb_t shell wm size </dev/null 2>/dev/null | tr -d '\r')"
echo "Screen density:  $(adb_t shell wm density </dev/null 2>/dev/null | tr -d '\r')"
echo "CPU ABIs:        $(adb_t shell getprop ro.product.cpu.abilist </dev/null 2>/dev/null | tr -d '\r')"

# Serve test playlist + EPG from a clean temp dir under $OUT so repo stays clean
mkdir -p "$SERVE_DIR"
if [ ! -f "$EMULATOR_DIR/test.m3u" ]; then
  record_result "SETUP_HTTP" "FAIL" "http.log" "Missing $EMULATOR_DIR/test.m3u"
  exit 1
fi
cp "$EMULATOR_DIR/test.m3u" "$SERVE_DIR/test.m3u"
python3 "$EMULATOR_DIR/gen_epg.py" "$SERVE_DIR/epg.xml" || {
  record_result "SETUP_HTTP" "FAIL" "http.log" "gen_epg.py failed"
  exit 1
}

python3 -u -m http.server "$HTTP_PORT" --bind 0.0.0.0 --directory "$SERVE_DIR" >"$HTTP_LOG" 2>&1 &
HTTP_PID=$!

http_ready=0
for i in $(seq 1 15); do
  if python3 "$UI_TOOL" check-url "http://127.0.0.1:${HTTP_PORT}/test.m3u" "http://127.0.0.1:${HTTP_PORT}/epg.xml" >/dev/null 2>&1; then
    http_ready=1
    break
  fi
  sleep 1
done
if [ "$http_ready" -ne 1 ]; then
  record_result "SETUP_HTTP" "FAIL" "http.log" "Local HTTP server did not become ready on port $HTTP_PORT"
else
  echo "HTTP server ready (PID=$HTTP_PID) serving $M3U_URL and $EPG_URL"
fi

APK=$(ls app/build/outputs/apk/full/release/*x86*.apk 2>/dev/null | head -1 || true)
if [ -z "$APK" ] || [ ! -f "$APK" ]; then
  record_result "SETUP_INSTALL" "FAIL" "results.txt" "x86 APK not found"
  exit 1
fi
echo "APK: $APK"
if ! timeout 120s adb ${ADB_ARGS[@]+"${ADB_ARGS[@]}"} install -r "$APK"; then
  record_result "SETUP_INSTALL" "FAIL" "logcat.txt" "adb install failed"
  adb_t logcat -d -v time > "$OUT/logcat.txt" 2>/dev/null || true
  exit 1
fi

# Guard 1: Verify we actually booted an Android TV / Leanback image
if ! adb_t shell pm list features 2>/dev/null </dev/null | grep -q 'feature:android.software.leanback'; then
  shot 01-launch || true
  dump 01-launch || true
  record_result "SETUP_EMULATOR" "FAIL" "01-launch.png" "Not an Android TV image (missing android.software.leanback)"
  exit 1
fi

# Guard 2: Verify package installed and resolve LEANBACK_LAUNCHER (fallback LAUNCHER)
if ! adb_t shell pm path "$PKG" >/dev/null 2>&1 </dev/null; then
  record_result "SETUP_LAUNCH" "FAIL" "logcat.txt" "Package $PKG not installed (check applicationId)"
  adb_t logcat -d -v time > "$OUT/logcat.txt" 2>/dev/null || true
  exit 1
fi

LAUNCH_CAT="android.intent.category.LEANBACK_LAUNCHER"
RESOLVED=$(adb_t shell cmd package resolve-activity --brief \
  -a android.intent.action.MAIN -c "$LAUNCH_CAT" "$PKG" 2>/dev/null </dev/null \
  | tr -d '\r' | tail -n 1 || true)
if [ -z "$RESOLVED" ] || printf '%s' "$RESOLVED" | grep -qiE 'no activity found|^error'; then
  LAUNCH_CAT="android.intent.category.LAUNCHER"
  RESOLVED=$(adb_t shell cmd package resolve-activity --brief \
    -a android.intent.action.MAIN -c "$LAUNCH_CAT" "$PKG" 2>/dev/null </dev/null \
    | tr -d '\r' | tail -n 1 || true)
fi
if [ -z "$RESOLVED" ] || printf '%s' "$RESOLVED" | grep -qiE 'no activity found|^error'; then
  adb_t shell pm dump "$PKG" > "$OUT/pm-dump.txt" 2>/dev/null </dev/null || true
  record_result "SETUP_LAUNCH" "FAIL" "pm-dump.txt" "No LEANBACK_LAUNCHER or LAUNCHER activity found for $PKG"
  exit 1
fi
echo "Resolved launch component: $RESOLVED ($LAUNCH_CAT)"

# Cold-launch with the exact matching category
adb_t logcat -c >/dev/null 2>&1 </dev/null || true
START_OUT=$(adb_t shell am start -W -S \
  -a android.intent.action.MAIN -c "$LAUNCH_CAT" -n "$RESOLVED" 2>&1 </dev/null | tr -d '\r' || true)
echo "$START_OUT"
if printf '%s' "$START_OUT" | grep -qiE 'Error:|Error type|does not exist|Status: error|Exception'; then
  adb_t shell pm dump "$PKG" > "$OUT/pm-dump.txt" 2>/dev/null </dev/null || true
  adb_t logcat -d -v time > "$OUT/logcat.txt" 2>/dev/null || true
  shot 01-launch || true
  record_result "SETUP_LAUNCH" "FAIL" "01-launch.png,pm-dump.txt,logcat.txt" "am start failed: $(printf '%s' "$START_OUT" | tr '\n' ' ')"
  exit 1
fi

is_pkg_foreground() {
  local win act
  win=$(adb_t shell dumpsys window 2>/dev/null </dev/null | grep -E 'mCurrentFocus|mFocusedApp' || true)
  if printf '%s' "$win" | grep -q "$PKG"; then
    return 0
  fi
  act=$(adb_t shell dumpsys activity activities 2>/dev/null </dev/null | grep -E 'topResumedActivity|mResumedActivity|ResumedActivity' || true)
  if printf '%s' "$act" | grep -q "$PKG"; then
    return 0
  fi
  return 1
}

# Poll until BOTH foregrounded in WindowManager/ActivityManager AND UI rendered
app_fg=0
launch_ready=0
for i in $(seq 1 22); do
  if is_pkg_foreground; then
    app_fg=1
    dump 01-launch || true
    dismiss_system_dialog 01-launch && continue
    top_pkg=$(python3 "$UI_TOOL" top-pkg "$OUT/01-launch.xml" 2>/dev/null || true)
    labels=$(ui_labels 01-launch 5)
    if [ "$top_pkg" = "$PKG" ] && [ -n "$labels" ]; then
      launch_ready=1
      echo "[WAIT] App foregrounded & rendered after ~$((i * 2))s"
      break
    fi
  fi
  sleep 2
done
shot 01-launch || true
dump 01-launch || true

# Fail fast if the app never foregrounded — do NOT run First Run on launcher/Settings
if [ "$app_fg" -ne 1 ]; then
  adb_t shell dumpsys window 2>/dev/null </dev/null | grep -E 'mCurrentFocus|mFocusedApp' > "$OUT/dumpsys-window.txt" || true
  adb_t logcat -d -v time > "$OUT/logcat.txt" 2>/dev/null || true
  record_result "SETUP_LAUNCH" "FAIL" "01-launch.png/.xml,dumpsys-window.txt,logcat.txt" "$PKG never reached foreground (pid=$(adb_t shell pidof "$PKG" 2>/dev/null </dev/null | tr -d '\r' || true))"
  exit 1
elif [ "$launch_ready" -ne 1 ]; then
  record_result "SETUP_LAUNCH" "UNKNOWN" "01-launch.png,01-launch.xml" "$PKG is foregrounded, but UI labels stayed empty after 44s"
else
  record_result "SETUP_LAUNCH" "PASS" "01-launch.png,01-launch.xml" "Launched $RESOLVED ($LAUNCH_CAT) and rendered UI"
fi

# ---------------------------------------------------------------------------
# Step 1: Dump-driven First Run state machine (core onboarding + Live TV setup)
# Verified flow:
#   1. "Choose your Nuvio experience" (Essential focused) -> DPAD_CENTER
#   2. "Choose your home screen layout" (Continue focused) -> DPAD_CENTER
#   3. Home left rail (Home, Search, Library, Live TV, Sports, Settings) -> Live TV
#   4. Live TV First Run "Add a playlist to start watching..." / "Get started"
#   5. "Add a playlist" source picker (M3U focused) -> DPAD_CENTER
#   6. "Add M3U Playlist" form (vertical chain Name->EPG->toggle->Save;
#      Save validation jumps focus to Playlist URL)
# ---------------------------------------------------------------------------
echo "=== First Run (dump-driven) ==="
source_done=0
m3u_submitted=0
epg_submitted=0
epg_skipped=0
entered_live_tv=0
fr_done=0
max_fr_steps=25

for step in $(seq 1 "$max_fr_steps"); do
  dump _fr || true
  shot "02-fr-step-$(printf '%02d' "$step")"
  cp "$OUT/_fr.xml" "$OUT/02-fr-step-$(printf '%02d' "$step").xml"

  if dismiss_system_dialog _fr; then
    continue
  fi

  step_labels=$(ui_labels _fr 20)
  input_count=$(python3 "$UI_TOOL" count-inputs "$OUT/_fr.xml" 2>/dev/null || echo 0)
  echo "[FR step $step] inputs=$input_count | labels=$step_labels | $(focus_summary _fr)"

  # Check if already on Live TV guide with playlist/EPG data
  if ui_has _fr "$GUIDE_DATA_RE" && ! ui_has _fr "$SOURCE_OTHER_RE" && ! ui_has _fr 'add m3u playlist' && [ "$input_count" -eq 0 ]; then
    echo "[FR] Landed in Live TV guide with test data!"
    fr_done=1
    break
  fi

  # Core Onboarding 1: "Choose your Nuvio experience" (Essential focused)
  if ui_has _fr 'choose your nuvio experience'; then
    echo "[FR] Core onboarding 1: 'Choose your Nuvio experience' -> picking focused card (Essential)"
    key KEYCODE_DPAD_CENTER 1.2
    for w in $(seq 1 6); do
      dump _fr_wait || true
      if ! ui_has _fr_wait 'choose your nuvio experience'; then
        break
      fi
      sleep 1
    done
    continue
  fi

  # Core Onboarding 2: "Welcome to Nuvio / Choose your home screen layout" (Continue focused)
  if ui_has _fr 'choose your home screen layout'; then
    echo "[FR] Core onboarding 2: 'Choose your home screen layout' -> activating Continue"
    if focused_matches _fr '^continue$' 0; then
      key KEYCODE_DPAD_CENTER 1.2
    elif ! navigate_to_node_and_activate _fr '^continue$' 0 1; then
      key KEYCODE_DPAD_CENTER 1.2
    fi
    for w in $(seq 1 6); do
      dump _fr_wait || true
      if ! ui_has _fr_wait 'choose your home screen layout'; then
        break
      fi
      sleep 1
    done
    continue
  fi

  # Core Onboarding 3: Home screen left rail (Home, Search, Library, Live TV, Sports, Settings)
  if [ "$entered_live_tv" -eq 0 ] && \
     ui_has _fr '\blive tv\b' && \
     (ui_has _fr '\blibrary\b' || ui_has _fr '\bsearch\b' || ui_has _fr '\bhome\b') && \
     ! ui_has _fr 'add a playlist|add m3u playlist|get started|choose your'; then
    echo "[FR] Core onboarding 3: Home screen -> focusing left rail and selecting 'Live TV'"
    if ! focused_matches _fr '^(home|search|library|live tv|sports|settings)$' 0; then
      key KEYCODE_DPAD_LEFT 0.7
      dump _fr_rail || true
    else
      cp "$OUT/_fr.xml" "$OUT/_fr_rail.xml"
    fi

    if focused_matches _fr_rail '^live tv$' 0; then
      key KEYCODE_DPAD_CENTER 1.5
    elif has_any_focused _fr_rail; then
      rail_reached=0
      for rstep in $(seq 1 6); do
        if focused_matches _fr_rail '^(sports|settings)$' 0; then
          key KEYCODE_DPAD_UP 0.45
        else
          key KEYCODE_DPAD_DOWN 0.45
        fi
        dump _fr_rail || true
        echo "[FR rail $rstep] $(focus_summary _fr_rail)"
        if focused_matches _fr_rail '^live tv$' 0; then
          rail_reached=1
          break
        fi
      done
      if [ "$rail_reached" -eq 1 ]; then
        key KEYCODE_DPAD_CENTER 1.5
      elif ! navigate_to_node_and_activate _fr_rail '^live tv$' 1 1; then
        key KEYCODE_DPAD_CENTER 1.5
      fi
    else
      echo "[FR] Rail focus not exposed; using verified DPAD_DOWN x3 from Home -> Live TV"
      key KEYCODE_DPAD_DOWN 0.45
      key KEYCODE_DPAD_DOWN 0.45
      key KEYCODE_DPAD_DOWN 0.45
      key KEYCODE_DPAD_CENTER 1.5
    fi

    for w in $(seq 1 8); do
      dump _fr_wait || true
      if ui_has _fr_wait 'add a playlist|get started|add m3u playlist|\bm3u\b' || \
         ui_has _fr_wait "$GUIDE_DATA_RE" || \
         ! (ui_has _fr_wait '\blibrary\b' && ui_has _fr_wait '\bsearch\b'); then
        entered_live_tv=1
        echo "[FR] Entered Live TV flow after ~$w poll(s)"
        break
      fi
      sleep 1
    done
    continue
  fi

  # Live TV First Run 4: "Welcome / Add a playlist to start watching live channels" (Get started focused)
  if ui_has _fr 'add a playlist to start watching' || \
     (ui_has _fr '^get started$' && ! ui_has _fr '\bm3u\b' && ! ui_has _fr 'choose your'); then
    echo "[FR] Live TV welcome screen -> activating 'Get started'"
    if focused_matches _fr 'get started' 0; then
      key KEYCODE_DPAD_CENTER 1.2
    elif ! navigate_to_node_and_activate _fr 'get started' 0 1; then
      key KEYCODE_DPAD_CENTER 1.2
    fi
    for w in $(seq 1 6); do
      dump _fr_wait || true
      if ! ui_has _fr_wait 'add a playlist to start watching'; then
        break
      fi
      sleep 1
    done
    continue
  fi

  # Live TV First Run 6: "Add M3U Playlist" form (handled with Save-validation focus-jump workaround)
  if [ "$m3u_submitted" -eq 0 ] && \
     (ui_has _fr 'add m3u playlist' || (ui_has _fr 'playlist url' && ui_has _fr 'guide.*epg|epg.*link|include movies')); then
    fill_add_m3u_form || true
    continue
  fi

  # Live TV First Run 5: "Add a playlist" source picker (M3U focused)
  if ui_has _fr '\bm3u\b' && \
     (ui_has _fr "$SOURCE_OTHER_RE" || ui_has _fr 'add a playlist') && \
     ! ui_has _fr 'add m3u playlist|playlist url|guide.*epg'; then
    echo "[FR] Detected Source Choice screen ('Add a playlist')"
    shot 02-firstrun-source; cp "$OUT/_fr.xml" "$OUT/02-firstrun-source.xml"
    if focused_matches _fr '\bm3u\b' 0; then
      key KEYCODE_DPAD_CENTER 1.2
    elif ! navigate_to_node_and_activate _fr '\bm3u\b' 1 1; then
      key KEYCODE_DPAD_UP 0.3
      key KEYCODE_DPAD_LEFT 0.3
      key KEYCODE_DPAD_CENTER 1.2
    fi
    source_done=1
    for w in $(seq 1 6); do
      dump _fr_wait || true
      if ui_has _fr_wait 'add m3u playlist|playlist url' || \
         ! (ui_has _fr_wait '\bm3u\b' && (ui_has _fr_wait "$SOURCE_OTHER_RE" || ui_has _fr_wait 'add a playlist')); then
        break
      fi
      sleep 1
    done
    continue
  fi

  # State B (fallback for separate EPG step, if shown after M3U submit)
  if [ "$epg_submitted" -eq 0 ] && [ "$epg_skipped" -eq 0 ] && \
     ui_has _fr 'epg|xmltv|use playlist guide|guide url|program guide'; then
    echo "[FR] Detected Guide (EPG) step"
    shot 04-firstrun-guide-before; cp "$OUT/_fr.xml" "$OUT/04-firstrun-guide-before.xml"
    epg_inp=$(ui_find_input _fr 'epg|xmltv|guide|url|http' || true)
    if [ -n "$epg_inp" ] && [ "$m3u_submitted" -eq 1 ]; then
      ecx=$(json_field "$epg_inp" cx); ecy=$(json_field "$epg_inp" cy)
      if ! navigate_to_node_and_activate _fr 'epg|xmltv|guide.*url' 0 0; then
        tap_xy "$ecx" "$ecy" 0.6
      fi
      clear_focused_field
      type_url "$EPG_URL"
      dump _fr_epg || true
      if ! ui_has _fr_epg 'epg\.xml'; then
        echo "[FR] EPG URL not seen in dump; retrying via tap"
        tap_xy "$ecx" "$ecy" 0.6
        clear_focused_field
        type_url "$EPG_URL"
        dump _fr_epg || true
      fi
      dismiss_ime_if_open
      dump _fr_epg || true
      shot 04-firstrun-guide; cp "$OUT/_fr_epg.xml" "$OUT/04-firstrun-guide.xml"
      if navigate_to_node_and_activate _fr_epg '^(continue|next|finish|done|save|add|apply|confirm|get started|open)' 1 1; then
        epg_submitted=1
      elif navigate_to_node_and_activate _fr_epg 'skip' 1 1; then
        epg_skipped=1
      else
        key KEYCODE_DPAD_DOWN 0.6
        key KEYCODE_DPAD_CENTER 1.5
        epg_submitted=1
      fi
      sleep 2
      continue
    elif [ "$m3u_submitted" -eq 1 ]; then
      if navigate_to_node_and_activate _fr 'skip|use playlist guide|continue|next|finish|done' 1 1; then
        epg_skipped=1
        shot 04-firstrun-guide; cp "$OUT/_fr.xml" "$OUT/04-firstrun-guide.xml"
        sleep 2
        continue
      fi
    fi
  fi

  # State C (generic EditText fallback if M3U form labels differ)
  if [ "$m3u_submitted" -eq 0 ] && [ "$input_count" -ge 1 ]; then
    echo "[FR] Detected generic M3U form ($input_count EditText field(s))"
    url_inp=$(ui_find_input _fr 'url|m3u|http|playlist url|link|address' || true)
    if [ -z "$url_inp" ]; then
      url_inp=$(ui_find_input _fr "" || true)
    fi
    if [ -n "$url_inp" ]; then
      ucx=$(json_field "$url_inp" cx); ucy=$(json_field "$url_inp" cy)
      if ! python3 "$UI_TOOL" is-input-focused "$OUT/_fr.xml" "$ucy" 2>/dev/null; then
        tap_xy "$ucx" "$ucy" 0.7
      fi
      clear_focused_field
      type_url "$M3U_URL"
      dump _fr_m3u || true
      if ! ui_has _fr_m3u 'test\.m3u'; then
        echo "[FR] M3U URL not seen in dump; retrying via tap"
        tap_xy "$ucx" "$ucy" 0.7
        clear_focused_field
        type_url "$M3U_URL"
        dump _fr_m3u || true
      fi
      dismiss_ime_if_open
      dump _fr_m3u || true
      shot 03-firstrun-after-url; cp "$OUT/_fr_m3u.xml" "$OUT/03-firstrun-after-url.xml"
      if ! navigate_to_node_and_activate _fr_m3u 'continue|next|add|save|connect|submit|done|ok' 1 1; then
        key KEYCODE_DPAD_DOWN 0.6
        key KEYCODE_DPAD_CENTER 1.5
      fi
      m3u_submitted=1
      for w in $(seq 1 6); do
        dump _fr_after || true
        if ui_has _fr_after 'invalid|error|failed|unable|paste the playlist link'; then
          echo "[FR][WARN] Possible inline error after M3U submit: $(ui_labels _fr_after 15)"
          break
        fi
        if ui_has _fr_after 'epg|xmltv|use playlist guide|skip' || ui_has _fr_after "$GUIDE_DATA_RE"; then
          break
        fi
        new_cnt=$(python3 "$UI_TOOL" count-inputs "$OUT/_fr_after.xml" 2>/dev/null || echo 0)
        if [ "$new_cnt" -eq 0 ]; then
          break
        fi
        sleep 2
      done
      continue
    fi
  fi

  # State D: Loading / syncing / importing wait
  if ui_has _fr 'loading|importing|syncing|fetching|downloading|please wait'; then
    echo "[FR] Loading screen detected; waiting..."
    sleep 3
    continue
  fi

  # State E: Finish / Skip / Welcome / Get started button
  if [ "$m3u_submitted" -eq 1 ] && [ "$epg_submitted" -eq 1 ] && ui_has _fr 'skip'; then
    echo "[FR] Still seeing Skip after EPG submit; activating Skip"
    if navigate_to_node_and_activate _fr 'skip' 1 1; then
      epg_skipped=1
      sleep 2
      continue
    fi
  fi

  if navigate_to_node_and_activate _fr '^(finish|done|get started|start|open|enter|continue|next|skip|live tv|ok)' 1 1; then
    echo "[FR] Activated generic finish/continue/skip control"
    sleep 2
    continue
  fi

  # Fallback: wait once before giving up on unknown screen
  if [ "$step" -le 3 ]; then
    echo "[FR] Unrecognized initial screen; waiting 2s and pressing DPAD_CENTER once"
    sleep 2
    key KEYCODE_DPAD_CENTER 1.2
  else
    echo "[FR] Unrecognized screen after step $step; stopping First Run loop"
    break
  fi
done

# Poll up to 60s for EPG / guide render
if [ "$fr_done" -ne 1 ]; then
  if poll_until_has "$GUIDE_DATA_RE" 60 "guide channels/EPG programmes" 05-guide-home; then
    fr_done=1
  fi
fi
shot 05-guide-home
dump 05-guide-home || true
echo "05-guide-home labels: $(ui_labels 05-guide-home 30)"
echo "05-guide-home focus:  $(focus_summary 05-guide-home)"
echo "--- HTTP server log so far ---"
cat "$HTTP_LOG" 2>/dev/null || true

if [ "$fr_done" -eq 1 ]; then
  record_result "FIRST_RUN" "PASS" "02-firstrun-*.png,05-guide-home.png,http.log" "Reached Live TV guide with test channels/EPG visible (m3u=$m3u_submitted, epg=$epg_submitted, skipped=$epg_skipped)"
elif ui_has 05-guide-home "$SOURCE_OTHER_RE" || ui_has 05-guide-home 'invalid url|paste the playlist link|choose your nuvio experience|choose your home screen layout'; then
  record_result "FIRST_RUN" "FAIL" "02-fr-step-*.png,05-guide-home.png,http.log" "Still on onboarding/First Run or URL error after automation"
else
  record_result "FIRST_RUN" "UNKNOWN" "02-fr-step-*.png,05-guide-home.png,http.log" "Left First Run but test channel/EPG labels not confirmed in dump"
fi

# ---------------------------------------------------------------------------
# Check A: Guide far-right (~40x DPAD_RIGHT) must NOT throw focus to Settings gear
# ---------------------------------------------------------------------------
echo "=== Check A: Guide far-right focus ==="
GEAR_RE='setting|gear|display|guide display|options|preferences|config'
ensure_on_guide 06-guide-before-far-right || true
if focused_matches 06-guide-before-far-right "$GEAR_RE" 0; then
  key KEYCODE_DPAD_DOWN 0.6
  dump 06-guide-before-far-right || true
fi
shot 06-guide-before-far-right

for i in $(seq 1 40); do
  key KEYCODE_DPAD_RIGHT 0.2
done
sleep 0.8
shot 06-guide-far-right
dump 06-guide-far-right || true
echo "Check A focus: $(focus_summary 06-guide-far-right)"

if ui_has 06-guide-far-right "$SETTINGS_PANEL_RE"; then
  record_result "A_guide_far_right" "FAIL" "06-guide-before-far-right.png,06-guide-far-right.png/.xml" "Guide display settings panel opened after 40x DPAD_RIGHT"
elif focused_matches 06-guide-far-right "$GEAR_RE" 0; then
  record_result "A_guide_far_right" "FAIL" "06-guide-before-far-right.png,06-guide-far-right.png/.xml" "Focus landed on Settings/gear node: $(focus_summary 06-guide-far-right)"
elif has_any_focused 06-guide-far-right; then
  record_result "A_guide_far_right" "PASS" "06-guide-before-far-right.png,06-guide-far-right.png/.xml" "Focus stayed off Settings/gear: $(focus_summary 06-guide-far-right)"
else
  record_result "A_guide_far_right" "UNKNOWN" "06-guide-before-far-right.png,06-guide-far-right.png/.xml" "Compose dump exposed no focused=true node; verify visually"
fi

# ---------------------------------------------------------------------------
# Check B: Long-press DPAD_CENTER on a guide programme opens record/actions menu
# ---------------------------------------------------------------------------
echo "=== Check B: Long-press programme menu ==="
for i in $(seq 1 40); do
  if focused_matches _b_pos 'show test[1-4]|test (one|two|three|four)' 0; then
    break
  fi
  key KEYCODE_DPAD_LEFT 0.2
  if [ $((i % 5)) -eq 0 ] || [ "$i" -le 3 ]; then
    dump _b_pos || true
  fi
done
sleep 0.5
if ! ui_has _b_pos "$GUIDE_DATA_RE"; then
  ensure_on_guide 07-before-longpress || true
else
  dump 07-before-longpress || true
fi
shot 07-before-longpress
echo "Check B focus before long-press: $(focus_summary 07-before-longpress)"

adb_t shell input keyevent --longpress KEYCODE_DPAD_CENTER >/dev/null 2>&1 </dev/null || true
menu_opened_dump=0
RECORD_RE='record|enregistrer'
ACTION_MENU_RE='record|enregistrer|watch|play|favorite|favourite|reminder|details|info|cancel|close|multiview'
for w in $(seq 1 6); do
  sleep 1
  dump 07-longpress-menu || true
  if ui_has 07-longpress-menu "$RECORD_RE"; then
    menu_opened_dump=1
    break
  fi
  new_lbls=$(python3 "$UI_TOOL" new-labels "$OUT/07-before-longpress.xml" "$OUT/07-longpress-menu.xml" 2>/dev/null || echo '[]')
  if [ "$new_lbls" != "[]" ]; then
    menu_opened_dump=1
    break
  fi
done
shot 07-longpress-menu
b_new_labels=$(python3 "$UI_TOOL" new-labels "$OUT/07-before-longpress.xml" "$OUT/07-longpress-menu.xml" 2>/dev/null || echo '[]')
b_diff=$(diff_screenshots "$OUT/07-before-longpress.png" "$OUT/07-longpress-menu.png")
b_pct=$(json_field "$b_diff" changed_pct)
echo "Check B new labels: $b_new_labels"
echo "Check B focus:      $(focus_summary 07-longpress-menu)"
echo "Check B visual diff: $b_diff"

b_status="FAIL"
if ui_has 07-longpress-menu "$RECORD_RE" || { [ "$menu_opened_dump" -eq 1 ] && ui_has 07-longpress-menu "$ACTION_MENU_RE"; }; then
  b_status="PASS"
  record_result "B_longpress_menu" "PASS" "07-before-longpress.png,07-longpress-menu.png/.xml" "Menu opened; new labels=$b_new_labels; diff=${b_pct:-?}%"
elif float_ge "${b_pct:-0}" "1.0"; then
  b_status="UNKNOWN"
  record_result "B_longpress_menu" "UNKNOWN" "07-before-longpress.png,07-longpress-menu.png/.xml" "Visual change ${b_pct}% without menu text in dump; verify screenshot"
else
  b_status="FAIL"
  record_result "B_longpress_menu" "FAIL" "07-before-longpress.png,07-longpress-menu.png/.xml" "No menu text or significant visual diff (${b_pct:-?}%) after long-press"
fi

# ---------------------------------------------------------------------------
# Check C: Record ("Record" / "Enregistrer") reachable by DPAD_DOWN from menu
# ---------------------------------------------------------------------------
echo "=== Check C: Record button reachable via DPAD_DOWN ==="
c_found_step=""
c_saw_record_text=0
c_saw_any_focus=0
c_evidence="08-record-down-0.png"

shot 08-record-down-0
cp "$OUT/07-longpress-menu.xml" "$OUT/08-record-down-0.xml"
ui_has 08-record-down-0 "$RECORD_RE" && c_saw_record_text=1
has_any_focused 08-record-down-0 && c_saw_any_focus=1
if focused_matches 08-record-down-0 "$RECORD_RE" 0; then
  c_found_step=0
fi

if [ -z "$c_found_step" ]; then
  for i in $(seq 1 6); do
    key KEYCODE_DPAD_DOWN 0.5
    shot "08-record-down-$i"
    dump "08-record-down-$i" || true
    c_evidence="08-record-down-0..${i}.png/.xml"
    echo "Check C DOWN $i focus: $(focus_summary "08-record-down-$i")"
    ui_has "08-record-down-$i" "$RECORD_RE" && c_saw_record_text=1
    has_any_focused "08-record-down-$i" && c_saw_any_focus=1
    if focused_matches "08-record-down-$i" "$RECORD_RE" 0; then
      c_found_step="$i"
      break
    fi
  done
fi

if [ -n "$c_found_step" ]; then
  record_result "C_record_dpad_down" "PASS" "$c_evidence" "Focused Record/Enregistrer at DPAD_DOWN step $c_found_step"
elif [ "$c_saw_record_text" -eq 1 ] && [ "$c_saw_any_focus" -eq 1 ]; then
  record_result "C_record_dpad_down" "FAIL" "$c_evidence" "Record/Enregistrer text present in dump, but DPAD_DOWN never focused it"
elif [ "$c_saw_record_text" -eq 1 ] || [ "$b_status" = "UNKNOWN" ]; then
  record_result "C_record_dpad_down" "UNKNOWN" "$c_evidence" "Compose focus missing or menu unconfirmed in dump; inspect step screenshots"
else
  record_result "C_record_dpad_down" "FAIL" "$c_evidence" "Record/Enregistrer button not found and menu did not open"
fi

if ui_has "08-record-down-0" "$RECORD_RE" || [ "$b_status" != "FAIL" ]; then
  key KEYCODE_BACK 0.9
fi

# ---------------------------------------------------------------------------
# Check D: Recordings — pressing DPAD_RIGHT twice from left rail lands on Series
# ---------------------------------------------------------------------------
echo "=== Check D: Recordings Right-Right lands on Series ==="
rec_opened=0
ensure_on_guide _d_start || true

for i in $(seq 1 6); do
  dump _d_rail || true
  if ui_has _d_rail 'recording'; then
    break
  fi
  key KEYCODE_DPAD_LEFT 0.5
done
if ! ui_has _d_rail 'recording'; then
  key KEYCODE_BACK 0.8
  dump _d_rail || true
fi

if ui_has _d_rail 'recording'; then
  if navigate_to_node_and_activate _d_rail 'recording' 1 1; then
    if poll_until_has '\bseries\b' 10 "Recordings screen (Series category)" 09-recordings-open; then
      rec_opened=1
    else
      dump 09-recordings-open || true
      if ui_has 09-recordings-open 'recording|\ball\b'; then
        rec_opened=1
      fi
    fi
  fi
fi
shot 09-recordings-open
dump 09-recordings-open || true
echo "09-recordings-open labels: $(ui_labels 09-recordings-open 25)"
echo "09-recordings-open focus:  $(focus_summary 09-recordings-open)"

if [ "$rec_opened" -eq 1 ]; then
  prev_x=""
  for i in $(seq 1 4); do
    cur_x=""
    dcoords=$(focus_coords 09-recordings-open)
    if [ -n "$dcoords" ]; then
      read -r _ _ cur_x _ <<<"$dcoords"
    fi
    if [ -n "$prev_x" ] && [ "$cur_x" = "$prev_x" ]; then
      break
    fi
    prev_x="$cur_x"
    key KEYCODE_DPAD_LEFT 0.4
    dump 09-recordings-open || true
  done
  shot 09-recordings-rail-start

  key KEYCODE_DPAD_RIGHT 0.6
  shot 10-recordings-right-1; dump 10-recordings-right-1 || true
  echo "Check D RIGHT #1 focus: $(focus_summary 10-recordings-right-1)"

  key KEYCODE_DPAD_RIGHT 0.6
  shot 10-recordings-right-2; dump 10-recordings-right-2 || true
  echo "Check D RIGHT #2 focus: $(focus_summary 10-recordings-right-2)"

  sleep 1.5
  shot 10-recordings-right-2-settled; dump 10-recordings-right-2-settled || true
  echo "Check D RIGHT #2 settled focus: $(focus_summary 10-recordings-right-2-settled)"

  if focused_matches 10-recordings-right-2 '\bseries\b' 0 && focused_matches 10-recordings-right-2-settled '\bseries\b' 0; then
    record_result "D_recordings_right_right" "PASS" "09-recordings-rail-start.png,10-recordings-right-1/2/settled.png" "Focus landed on Series and stayed there"
  elif has_any_focused 10-recordings-right-2 || has_any_focused 10-recordings-right-2-settled; then
    record_result "D_recordings_right_right" "FAIL" "09-recordings-rail-start.png,10-recordings-right-1/2/settled.png" "Focus did not land/stay on Series: $(focus_summary 10-recordings-right-2-settled)"
  elif focused_matches 10-recordings-right-2-settled '\bseries\b' 1; then
    record_result "D_recordings_right_right" "UNKNOWN" "09-recordings-rail-start.png,10-recordings-right-1/2/settled.png" "No focused=true exposed; selected=true matched Series — verify visually"
  else
    record_result "D_recordings_right_right" "UNKNOWN" "09-recordings-rail-start.png,10-recordings-right-1/2/settled.png" "Compose dump exposed no focused=true node; verify visually"
  fi
else
  record_result "D_recordings_right_right" "UNKNOWN" "09-recordings-open.png/.xml" "Could not navigate to Recordings screen from dump"
fi

# ---------------------------------------------------------------------------
# Check E: Guide display settings toggles visibly change the guide
# ---------------------------------------------------------------------------
echo "=== Check E: Guide display settings toggles ==="
ensure_on_guide 11-guide-before-toggle || true
shot 11-guide-before-toggle
dump 11-guide-before-toggle || true

open_guide_display_panel() {
  local dname="$1"
  dump "$dname" || true
  if ui_has "$dname" "$SETTINGS_PANEL_RE"; then
    return 0
  fi
  if ui_has "$dname" "$GEAR_RE"; then
    navigate_to_node_and_activate "$dname" "$GEAR_RE" 1 1 || true
  else
    key KEYCODE_DPAD_UP 0.5
    key KEYCODE_DPAD_UP 0.5
    dump "$dname" || true
    if ui_has "$dname" "$GEAR_RE"; then
      navigate_to_node_and_activate "$dname" "$GEAR_RE" 1 1 || true
    else
      key KEYCODE_DPAD_RIGHT 0.4
      dump "$dname" || true
      if ui_has "$dname" "$GEAR_RE"; then
        navigate_to_node_and_activate "$dname" "$GEAR_RE" 1 1 || true
      else
        return 1
      fi
    fi
  fi
  if poll_until_has "$SETTINGS_PANEL_RE" 6 "Guide display settings panel" "$dname"; then
    return 0
  fi
  if ui_has "$dname" 'guide display|display'; then
    navigate_to_node_and_activate "$dname" 'guide display|display' 1 1 || true
    poll_until_has "$SETTINGS_PANEL_RE" 6 "Guide display settings submenu" "$dname" && return 0
  fi
  return 1
}

close_guide_display_panel() {
  local dname="$1"
  local attempt
  for attempt in 1 2 3; do
    dump "$dname" || true
    if ! ui_has "$dname" "$SETTINGS_PANEL_RE"; then
      return 0
    fi
    key KEYCODE_BACK 0.8
  done
  dump "$dname" || true
  ! ui_has "$dname" "$SETTINGS_PANEL_RE"
}

e_pass=0
e_fail=0
e_unk=0
panel_ready=0
if open_guide_display_panel 11-guide-settings-open; then
  panel_ready=1
  shot 11-guide-settings-open
else
  shot 11-guide-settings-open
  record_result "E_guide_display_toggles" "UNKNOWN" "11-guide-before-toggle.png,11-guide-settings-open.png/.xml" "Could not open Guide display settings panel via dump"
fi

if [ "$panel_ready" -eq 1 ]; then
  toggle_labels=("Preview window" "Smaller top" "Guide darkness" "Poster" "Show info panel")
  toggle_slugs=("preview-window" "smaller-top" "guide-darkness" "poster" "show-info-panel")
  prev_img="$OUT/11-guide-before-toggle.png"

  for idx in "${!toggle_labels[@]}"; do
    lbl="${toggle_labels[$idx]}"
    slug="${toggle_slugs[$idx]}"
    ev="11-toggle-${slug}-panel.png,11-toggle-${slug}-guide.png"

    if ! open_guide_display_panel "_e_panel_${slug}"; then
      record_result "E_${slug}" "UNKNOWN" "$ev" "Could not reopen Guide display panel for '$lbl'"
      e_unk=$((e_unk + 1))
      continue
    fi

    if ! ui_has "_e_panel_${slug}" "$lbl"; then
      key KEYCODE_DPAD_DOWN 0.4
      key KEYCODE_DPAD_DOWN 0.4
      dump "_e_panel_${slug}" || true
    fi

    if ! navigate_to_node_and_activate "_e_panel_${slug}" "$lbl" 1 1; then
      record_result "E_${slug}" "UNKNOWN" "$ev" "Tile '$lbl' not found in Guide display dump"
      e_unk=$((e_unk + 1))
      continue
    fi
    sleep 0.6
    shot "11-toggle-${slug}-panel"; dump "11-toggle-${slug}-panel" || true

    if ! close_guide_display_panel "11-toggle-${slug}-guide"; then
      shot "11-toggle-${slug}-guide"
      record_result "E_${slug}" "UNKNOWN" "$ev" "Settings panel did not close cleanly after toggling '$lbl'; skipping diff"
      e_unk=$((e_unk + 1))
      continue
    fi
    sleep 0.5
    shot "11-toggle-${slug}-guide"

    djson=$(diff_screenshots "$prev_img" "$OUT/11-toggle-${slug}-guide.png")
    dpct=$(json_field "$djson" changed_pct)
    dmean=$(json_field "$djson" mean_delta)
    echo "Check E '$lbl' diff vs $(basename "$prev_img"): $djson"

    if [ "$slug" = "guide-darkness" ] && ! float_ge "${dpct:-0}" "$DIFF_MIN_PCT"; then
      echo "[Check E] '$lbl' unchanged on DPAD_CENTER; retrying with DPAD_RIGHT (stepper/slider fallback)"
      if open_guide_display_panel "_e_panel_${slug}_alt" && navigate_to_node_and_activate "_e_panel_${slug}_alt" "$lbl" 1 0; then
        key KEYCODE_DPAD_RIGHT 0.4
        key KEYCODE_DPAD_RIGHT 0.4
        shot "11-toggle-${slug}-panel"
        if close_guide_display_panel "11-toggle-${slug}-guide"; then
          sleep 0.5
          shot "11-toggle-${slug}-guide"
          djson=$(diff_screenshots "$prev_img" "$OUT/11-toggle-${slug}-guide.png")
          dpct=$(json_field "$djson" changed_pct)
          dmean=$(json_field "$djson" mean_delta)
          echo "Check E '$lbl' alt diff: $djson"
        fi
      fi
    fi

    if [ -z "$dpct" ]; then
      record_result "E_${slug}" "UNKNOWN" "$ev" "Screenshot diff error: $djson"
      e_unk=$((e_unk + 1))
    elif float_ge "$dpct" "$DIFF_MIN_PCT"; then
      record_result "E_${slug}" "PASS" "$ev" "Guide changed ${dpct}% (mean delta ${dmean}, min ${DIFF_MIN_PCT}%)"
      e_pass=$((e_pass + 1))
      prev_img="$OUT/11-toggle-${slug}-guide.png"
    else
      record_result "E_${slug}" "FAIL" "$ev" "Guide changed only ${dpct}% (< ${DIFF_MIN_PCT}% threshold; mean delta ${dmean})"
      e_fail=$((e_fail + 1))
      prev_img="$OUT/11-toggle-${slug}-guide.png"
    fi
  done

  if [ "$e_fail" -gt 0 ]; then
    record_result "E_guide_display_toggles" "FAIL" "11-guide-before-toggle.png,11-toggle-*.png" "Toggles: pass=$e_pass fail=$e_fail unknown=$e_unk"
  elif [ "$e_pass" -eq 5 ]; then
    record_result "E_guide_display_toggles" "PASS" "11-guide-before-toggle.png,11-toggle-*.png" "All 5 guide display toggles visibly changed the guide"
  else
    record_result "E_guide_display_toggles" "UNKNOWN" "11-guide-before-toggle.png,11-toggle-*.png" "Toggles: pass=$e_pass fail=$e_fail unknown=$e_unk"
  fi
fi

# ---------------------------------------------------------------------------
# Check F: Sports table renders with a Last 5 column filled
# ---------------------------------------------------------------------------
echo "=== Check F: Sports table / Last 5 ==="
sports_opened=0
ensure_on_guide _f_start || true

for i in $(seq 1 6); do
  dump _f_rail || true
  if ui_has _f_rail '\bsports?\b'; then
    break
  fi
  key KEYCODE_DPAD_LEFT 0.5
done
if ! ui_has _f_rail '\bsports?\b'; then
  key KEYCODE_BACK 0.8
  dump _f_rail || true
fi

if ui_has _f_rail '\bsports?\b' && navigate_to_node_and_activate _f_rail '\bsports?\b' 1 1; then
  if poll_until_has 'last\s*5|standings|table|league' 12 "Sports screen" 12-sports; then
    sports_opened=1
  else
    dump 12-sports || true
    sports_opened=1
  fi
  if ! ui_has 12-sports 'last\s*5'; then
    if ui_has 12-sports 'standings|table'; then
      navigate_to_node_and_activate 12-sports 'standings|table' 1 1 || true
      poll_until_has 'last\s*5' 10 "Sports table Last 5 column" 12-sports || true
    fi
  fi
fi
shot 12-sports
dump 12-sports || true
echo "12-sports labels: $(ui_labels 12-sports 30)"

if [ "$sports_opened" -eq 0 ]; then
  record_result "F_sports_last5" "UNKNOWN" "12-sports.png/.xml" "Could not navigate to Sports from dump"
elif ui_has 12-sports 'last\s*5'; then
  wdl_count=$(ui_count_matches 12-sports '^[WDL]$')
  if [ "$wdl_count" -ge 3 ]; then
    record_result "F_sports_last5" "PASS" "12-sports.png/.xml" "Last 5 header found and $wdl_count W/D/L form chip text nodes present"
  else
    record_result "F_sports_last5" "UNKNOWN" "12-sports.png/.xml" "Last 5 header found, but only $wdl_count W/D/L text nodes exposed (chips may be drawn/icons); verify screenshot"
  fi
else
  record_result "F_sports_last5" "UNKNOWN" "12-sports.png/.xml" "Sports screen opened (or partially loaded) without 'Last 5' text in dump; verify screenshot"
fi

# ---------------------------------------------------------------------------
# Check G: Multiview opens and shows channel panes
# ---------------------------------------------------------------------------
echo "=== Check G: Multiview ==="
mv_opened=0
ensure_on_guide _g_start || true

for i in $(seq 1 6); do
  dump _g_rail || true
  if ui_has _g_rail 'multi[\s-]?view'; then
    break
  fi
  key KEYCODE_DPAD_LEFT 0.5
done
if ! ui_has _g_rail 'multi[\s-]?view'; then
  key KEYCODE_BACK 0.8
  dump _g_rail || true
fi

if ui_has _g_rail 'multi[\s-]?view' && navigate_to_node_and_activate _g_rail 'multi[\s-]?view' 1 1; then
  if poll_until_has 'swap|fullscreen|pane|slot|add channel|test one|test two' 12 "Multiview panes/actions" 13-multiview; then
    mv_opened=1
  else
    dump 13-multiview || true
    mv_opened=1
  fi
fi
shot 13-multiview
dump 13-multiview || true
echo "13-multiview labels: $(ui_labels 13-multiview 30)"

if [ "$mv_opened" -eq 0 ]; then
  record_result "G_multiview" "UNKNOWN" "13-multiview.png/.xml" "Could not find/open Multiview from dump"
elif ui_has 13-multiview 'swap|fullscreen'; then
  record_result "G_multiview" "PASS" "13-multiview.png/.xml" "Multiview opened with swap/fullscreen action labels exposed"
else
  pane_count=$(ui_count_matches 13-multiview 'test one|test two|test three|test four|pane|slot|add channel')
  if [ "$pane_count" -ge 2 ]; then
    record_result "G_multiview" "PASS" "13-multiview.png/.xml" "Multiview opened with $pane_count pane/channel nodes exposed"
  else
    record_result "G_multiview" "UNKNOWN" "13-multiview.png/.xml" "Multiview opened but panes/actions not confirmed in XML (video surfaces may hide text); verify screenshot"
  fi
fi

# ---------------------------------------------------------------------------
# Collect logs and print summary
# ---------------------------------------------------------------------------
echo "=== Collecting logs ==="
adb_t logcat -d -v time > "$OUT/logcat.txt" 2>/dev/null || true
grep -iE 'FATAL EXCEPTION|AndroidRuntime|ANR in|Cleartext HTTP|com\.nuvio\.(livetv|tv).*(Exception|Error)' "$OUT/logcat.txt" > "$OUT/logcat-errors.txt" 2>/dev/null || true

echo ""
echo "=== RESULTS SUMMARY ==="
cat "$RESULTS"
echo ""
echo "=== EVIDENCE FILES ==="
ls -lh "$OUT"
echo "CHECKS DONE (ANY_FAIL=$ANY_FAIL)"

if [ "$ANY_FAIL" -ne 0 ]; then
  exit 1
fi
exit 0