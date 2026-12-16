import json
import os
import re
import subprocess
import sys
import time

EXTS = (".kt", ".kts", ".java")
WINDOW_SEC = 300
HUNK = re.compile(r"^@@ -\d+(?:,\d+)? \+(\d+)(?:,(\d+))? @@")


def scan(src):
    hits = []
    i = 0
    n = len(src)
    line = 1
    while i < n:
        c = src[i]
        if c == "\n":
            line += 1
            i += 1
            continue
        if src.startswith('"""', i):
            i += 3
            while i < n and not src.startswith('"""', i):
                if src[i] == "\n":
                    line += 1
                i += 1
            i += 3
            continue
        if c == '"':
            i += 1
            while i < n and src[i] != '"':
                if src[i] == "\\":
                    i += 1
                elif src[i] == "\n":
                    line += 1
                i += 1
            i += 1
            continue
        if c == "'":
            i += 1
            while i < n and src[i] != "'":
                if src[i] == "\\":
                    i += 1
                elif src[i] == "\n":
                    line += 1
                i += 1
            i += 1
            continue
        if src.startswith("//", i):
            start = i
            while i < n and src[i] != "\n":
                i += 1
            hits.append((line, line, src[start:i].strip()))
            continue
        if src.startswith("/*", i):
            start = i
            start_line = line
            i += 2
            while i < n and not src.startswith("*/", i):
                if src[i] == "\n":
                    line += 1
                i += 1
            i += 2
            snippet = src[start:min(i, n)].strip().splitlines()[0]
            hits.append((start_line, line, snippet))
            continue
        i += 1
    return hits


def added_lines(path):
    repo = os.path.dirname(os.path.abspath(path)) or "."
    try:
        tracked = subprocess.run(
            ["git", "ls-files", "--error-unmatch", path],
            cwd=repo,
            capture_output=True,
        ).returncode == 0
    except Exception:
        return None
    if not tracked:
        return None
    try:
        out = subprocess.run(
            ["git", "diff", "-U0", "--no-color", "HEAD", "--", path],
            cwd=repo,
            capture_output=True,
            text=True,
        ).stdout
    except Exception:
        return None

    lines = set()
    for raw in out.splitlines():
        m = HUNK.match(raw)
        if m:
            start = int(m.group(1))
            count = int(m.group(2)) if m.group(2) else 1
            for k in range(start, start + count):
                lines.add(k)
    return lines


def touched_recently(root):
    try:
        out = subprocess.run(
            ["git", "status", "--porcelain", "--untracked-files=all"],
            cwd=root,
            capture_output=True,
            text=True,
        ).stdout
    except Exception:
        return []

    cutoff = time.time() - WINDOW_SEC
    found = []
    for line in out.splitlines():
        if len(line) < 4:
            continue
        name = line[3:]
        if " -> " in name:
            name = name.split(" -> ")[-1]
        name = name.strip().strip('"')
        if not name.endswith(EXTS):
            continue
        full = os.path.join(root, name)
        if not os.path.isfile(full):
            continue
        try:
            if os.path.getmtime(full) < cutoff:
                continue
        except OSError:
            continue
        found.append(full)
    return found


def candidates(payload):
    path = payload.get("tool_input", {}).get("file_path", "")
    if path:
        if path.endswith(EXTS) and os.path.isfile(path):
            return [path]
        return []
    root = os.environ.get("CLAUDE_PROJECT_DIR") or os.getcwd()
    return touched_recently(root)


def offenders(path):
    try:
        with open(path, "r", encoding="utf-8") as f:
            src = f.read()
    except Exception:
        return []

    hits = scan(src)
    if not hits:
        return []

    fresh = added_lines(path)
    if fresh is not None:
        if not fresh:
            return []
        hits = [h for h in hits if any(l in fresh for l in range(h[0], h[1] + 1))]
    return hits


def report(path, hits):
    out = [
        "Fjern folgende nye kommentarer i %s og skriv koden, sa den er selvforklarende." % path,
    ]
    for start, _, text in hits[:30]:
        if len(text) > 90:
            text = text[:90] + "..."
        out.append("  linje %d: %s" % (start, text))
    if len(hits) > 30:
        out.append("  ... og %d mere" % (len(hits) - 30))
    return out


def main():
    try:
        payload = json.load(sys.stdin)
    except Exception:
        sys.exit(0)

    out = []
    for path in candidates(payload):
        hits = offenders(path)
        if hits:
            out.extend(report(path, hits))
    if not out:
        sys.exit(0)

    header = [
        "Kommentarer er ikke tilladt i denne kodebase.",
        "Ror ikke eksisterende kommentarer, der ikke star pa listen.",
    ]
    print("\n".join(header + out), file=sys.stderr)
    sys.exit(2)


main()
