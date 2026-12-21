"""Manage only this project's build output; never delete runs, commits, or tags."""
import json
import os
import re
import subprocess
import sys

CONFIG = {
    "shin-kor/AToon-PC": ("atpc-build-", "AToon-PC.exe", "atpc-build-105", "c5dd3f55a2bd210b7fa606ed7337cc95de502b43"),
    "shin-kor/Komora": ("komora-dev-", "Komora.apk", "komora-dev-218", "80905527d847b5f3a0867f3fe2027e37198a2e90"),
}
repo = os.environ["GITHUB_REPOSITORY"]
prefix, filename, baseline_tag, baseline_sha = CONFIG[repo]
root = f"repos/{repo}"

def gh(*args):
    return subprocess.check_output(["gh", *args], encoding="utf-8")

def get(path):
    return json.loads(gh("api", f"{root}/{path}"))

def pages(path):
    return json.loads(gh("api", "--paginate", "--slurp", f"{root}/{path}"))

def valid_asset(release):
    return [a for a in release["assets"]
            if a["name"] == filename and a["state"] == "uploaded" and a["size"] > 0]

def verified(tag, sha):
    release = get(f"releases/tags/{tag}")
    assert not release["draft"] and valid_asset(release), f"Missing published {filename} for {tag}"
    ref = get(f"git/ref/tags/{tag}")["object"]
    assert ref["type"] == "commit" and ref["sha"] == sha, f"Unexpected tag target: {tag}"
    return release

def delete(path):
    subprocess.run(["gh", "api", "--method", "DELETE", f"{root}/{path}"], check=True)

if sys.argv[1] == "migration-cleanup":
    # Only the already inventoried artifacts, and only after the previous
    # latest executable/APK was confirmed to exist independently of Actions.
    verified(baseline_tag, baseline_sha)
    artifacts = [a for page in pages("actions/artifacts?per_page=100") for a in page["artifacts"]
                 if a["created_at"] < "2026-12-20T00:00:00Z"]
    print(f"Removing {len(artifacts)} pre-migration artifacts ({sum(a['size_in_bytes'] for a in artifacts)} bytes)", flush=True)
    for a in artifacts:
        delete(f"actions/artifacts/{a['id']}")
    print("Artifact cleanup completed; workflow runs and logs were not deleted.")
elif sys.argv[1] == "retain-releases":
    current = f"{prefix}{os.environ['GITHUB_RUN_NUMBER']}"
    verified(current, os.environ["GITHUB_SHA"])
    releases = [r for page in pages("releases?per_page=100") for r in page
                if not r["draft"] and re.fullmatch(re.escape(prefix) + r"[0-9]+", r["tag_name"]) and valid_asset(r)]
    releases.sort(key=lambda r: int(r["tag_name"][len(prefix):]), reverse=True)
    # Keep five most recent successful binaries; keep all release metadata and tags.
    keep = {r["tag_name"] for r in releases[:5]} | {current}
    for r in releases:
        if r["tag_name"] not in keep:
            for a in valid_asset(r):
                delete(f"releases/assets/{a['id']}")
                print(f"Pruned binary {r['tag_name']}; retained tag and release metadata")
else:
    raise SystemExit("Unknown operation")
