#!/usr/bin/env python3
"""Static source boundary audit; no network or Android runtime required."""
import pathlib
import re
import subprocess
import sys

BASE = "15610e67e4a13e20f104bc515923ddcdc6a92fdc"
files = subprocess.check_output(["git", "ls-files", "-z"], text=True).split("\0")
paths = [pathlib.Path(p) for p in files if p.endswith((".kt", ".kts", ".java"))]
vendor = re.compile(r"\b(?:Atoon[A-Z]\w*|DCtoon[A-Z]\w*|DCtoonVendor|AtoonVendor|Komora[A-Z]\w*|ComicImportScreen|UrlComicImporter)\b")
direct = []
hooks = []
for path in paths:
    if "/ui/komora/" in str(path) or "/test/" in str(path) or "/androidTest/" in str(path):
        continue
    for line_number, line in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
        if vendor.search(line):
            direct.append(f"{path}:{line_number}: {line.strip()}")
        elif "ui.komora." in line:
            hooks.append(f"{path}:{line_number}: {line.strip()}")
print(f"Tracked Kotlin/Java source files: {len(paths)}")
print(f"Direct vendor symbol matches outside implementation/test paths: {len(direct)}")
print("\n".join(direct) or "(none)")
print(f"Common extension-hook references: {len(hooks)}")
print("\n".join(hooks) or "(none)")
print("\nFork-point diff (not current upstream HEAD):")
subprocess.run(["git", "diff", "--stat", BASE, "HEAD"], check=True)
print("\nChanged non-vendor source files:")
subprocess.run(["git", "diff", "--name-status", BASE, "HEAD", "--", "*.kt", "*.kts", "*.java", ":(exclude)**/ui/komora/**"], check=True)
# Intentionally report-only: existing upstream integration symbols may be legitimate.
# New vendor-specific imports in common code are not allowed.
violations = [line for line in direct if re.search(r"\bimport\s+.*\.ui\.komora\.(?:atoon\.|DCtoon|Atoon)", line)]
if violations:
    print("\nUnexpected concrete vendor imports:\n" + "\n".join(violations), file=sys.stderr)
    sys.exit(1)
