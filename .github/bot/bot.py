"""GeoSurvey Bot. Standard library only. Usage: python3 bot.py <triage|pr|command|digest|stale|report>"""
import datetime as dt
import json
import os
import re
import sys
import urllib.error
import urllib.parse
import urllib.request
from typing import Any

TRUSTED = {"OWNER", "MEMBER", "COLLABORATOR"}
STALE_DAYS, CLOSE_DAYS = 30, 14
EXEMPT = {"pinned", "bug", "digest", "priority: high"}
MAX_BYTES = 5 * 1024 * 1024

# label -> (colour, words that trigger it)
ISSUE_RULES = {
    "bug": ("d73a4a", r"bug|error|crash(es|ed)?|fail(s|ed|ure)?|exception|broken"),
    "enhancement": ("a2eeef", r"feature|request|improve(ment)?|enhancement"),
    "survey-data": ("0e8a16", r"csv|coordinates?|elevation|utm|rtk|volume|geojson"),
    "documentation": ("0075ca", r"docs?|readme|documentation|typo"),
    "security": ("b60205", r"security|password|token|jwt|vulnerability"),
}
# label -> path pattern
PATH_RULES = {
    "area: api": r"/api/", "area: web": r"/resources/web/", "area: database": r"/store/|/db/migration/",
    "area: compute": r"/compute/|/geometry/|/validation/|/ingest/", "area: security": r"/security/",
    "survey-data": r"/sample-data/", "documentation": r"\.md$", "area: ci": r"^\.github/|Dockerfile|docker-compose",
}
SECRET_FILES = r"(^|/)\.env(\.(?!example$)[\w-]+)?$|\.(pem|p12|pfx|jks|key)$|(^|/)id_(rsa|ed25519)$"
SECRET_TEXT = {
    "private key": r"-----BEGIN [A-Z ]*PRIVATE KEY-----",
    "GitHub token": r"gh[pousr]_[A-Za-z0-9]{36}|github_pat_[A-Za-z0-9_]{60,}",
    "AWS access key": r"AKIA[0-9A-Z]{16}",
}
HELP = """**GeoSurvey Bot commands** (write them on their own line)

| Command | What it does |
|---|---|
| `/help` | Show this list |
| `/assign` / `/unassign` | Take or drop this item |
| `/label NAME` / `/unlabel NAME` | Add or remove a label |
| `/priority high`, `medium` or `low` | Set the priority |
| `/close` / `/reopen` | Close or reopen |

All commands except `/help` are for repository collaborators."""


class GitHub:
    def __init__(self, repo, token):
        self.base, self.token = f"https://api.github.com/repos/{repo}", token

    def call(self, method, path, data=None, ok=()) -> Any:
        """Return the decoded JSON, or None for an empty body or a status listed in `ok`."""
        req = urllib.request.Request(
            self.base + path, method=method, data=json.dumps(data).encode() if data is not None else None,
            headers={"Authorization": f"Bearer {self.token}", "Accept": "application/vnd.github+json"})
        try:
            with urllib.request.urlopen(req, timeout=30) as res:
                body = res.read()
                return json.loads(body) if body else None
        except urllib.error.HTTPError as err:
            if err.code in ok:
                return None
            raise

    def pages(self, path):
        sep, page = "&" if "?" in path else "?", 1
        while True:
            batch = self.call("GET", f"{path}{sep}per_page=100&page={page}") or []
            yield from batch
            if len(batch) < 100:
                return
            page += 1


def add_labels(gh, number, labels):
    for name, colour in labels.items():
        gh.call("POST", "/labels", {"name": name, "color": colour}, ok=(422,))  # 422 = already exists
    if labels:
        gh.call("POST", f"/issues/{number}/labels", {"labels": list(labels)})


def remove_label(gh, number, name):
    gh.call("DELETE", f"/issues/{number}/labels/{urllib.parse.quote(name, safe='')}", ok=(404,))


def comment(gh, number, body):
    gh.call("POST", f"/issues/{number}/comments", {"body": body})


def upsert(gh, number, key, body):
    """Keep one comment per topic: edit it if it exists, otherwise create it."""
    marker = f"<!-- geosurvey-bot:{key} -->"
    text = f"{marker}\n{body}"[:65000]
    for c in gh.pages(f"/issues/{number}/comments"):
        author = c.get("user") or {}  # null when the account was deleted
        if author.get("type") == "Bot" and (c.get("body") or "").startswith(marker):
            gh.call("PATCH", f"/issues/comments/{c['id']}", {"body": text})
            return
    comment(gh, number, text)


def job_summary(text):
    """Show text on the workflow run page. Does nothing outside GitHub Actions."""
    path = os.environ.get("GITHUB_STEP_SUMMARY")
    if path:
        with open(path, "a", encoding="utf-8") as fh:
            fh.write(text + "\n")


def triage(gh, event):
    issue = event["issue"]
    if issue["user"]["type"] == "Bot":
        return
    title, body = issue["title"], issue.get("body") or ""
    labels = {n: c for n, (c, words) in ISSUE_RULES.items() if re.search(rf"\b({words})\b", title, re.I)}
    add_labels(gh, issue["number"], labels or {"triage": "ededed"})
    notes = [f"Thanks @{issue['user']['login']}! Your issue has been logged."]
    if "bug" in labels and len(body.strip()) < 80:
        notes.append("To help fix it, please add: **steps to reproduce**, **what you expected**, "
                     "**what happened**, and the log or a small sample CSV. Remove any private data first.")
    notes.append("Type `/help` to see what I can do.")
    comment(gh, issue["number"], "\n\n".join(notes))


def inspect_pr(files, sizes):
    """Pure checks on a pull request's file list. Returns (labels, blockers, warnings)."""
    labels, blockers, warnings = {}, [], []
    changed = 0
    for f in files:
        name = f["filename"]
        for label, pattern in PATH_RULES.items():
            if re.search(pattern, name):
                labels[label] = "c5def5"
        if f["status"] == "removed":
            continue
        changed += f.get("changes", 0) if not name.endswith(".csv") else 0
        if re.search(SECRET_FILES, name):
            blockers.append(f"`{name}` looks like a secrets file.")
        added = "\n".join(line[1:] for line in (f.get("patch") or "").splitlines() if line.startswith("+"))
        for kind, pattern in SECRET_TEXT.items():
            if re.search(pattern, added):
                blockers.append(f"`{name}` seems to contain a {kind}.")
        if sizes.get(name, 0) > MAX_BYTES:
            warnings.append(f"`{name}` is over 5 MB. Keep large datasets out of Git.")
    names = [f["filename"] for f in files]
    if any("/src/main/java/" in n for n in names) and not any("/src/test/" in n for n in names):
        warnings.append("Java code changed but no tests did. Please add or update a test.")
    size = "size: S" if changed < 100 else "size: M" if changed < 500 else "size: L"
    labels[size] = "fbca04"
    if size == "size: L":
        warnings.append("This is a large change. Smaller pull requests are easier to review.")
    return labels, blockers, warnings


def pr(gh, event):
    pull = event["pull_request"]
    number = pull["number"]
    files = list(gh.pages(f"/pulls/{number}/files"))
    tree = gh.call("GET", f"/git/trees/{pull['head']['sha']}?recursive=1", ok=(404,)) or {}
    sizes = {t["path"]: t.get("size", 0) for t in tree.get("tree", [])}
    labels, blockers, warnings = inspect_pr(files, sizes)
    lines = ["## Pull request check"]
    if blockers:
        lines += ["", "**Must fix:**", *[f"- {b}" for b in blockers], "",
                  "A pushed secret is already exposed. **Change it**, then remove it from the branch history."]
    if warnings:
        lines += ["", "**Please look at:**", *[f"- {w}" for w in warnings]]
    if not blockers and not warnings:
        lines += ["", "No problems found."]
    text = "\n".join(lines)
    job_summary(text)
    try:
        for old in pull.get("labels", []):
            if old["name"].startswith("size: ") and old["name"] not in labels:
                remove_label(gh, number, old["name"])
        add_labels(gh, number, labels)
        upsert(gh, number, "pr", text)
    except urllib.error.HTTPError as err:
        if err.code != 403:
            raise
        # Pull requests from forks get a read-only token. The check result still counts.
        print("::warning::No permission to label or comment here. See the job summary for the result.")
    return 1 if blockers else 0


def command(gh, event):
    item, note = event["issue"], event["comment"]
    if note["user"]["type"] == "Bot":
        return
    number, user = item["number"], note["user"]["login"]
    if any(l["name"] == "stale" for l in item.get("labels", [])):
        remove_label(gh, number, "stale")
    for line in (note.get("body") or "").splitlines():
        match = re.match(r"^/(\w+)(?:[ \t]+(.+?))?\s*$", line)
        if not match:
            continue
        cmd, arg = match.group(1).lower(), (match.group(2) or "").strip()
        if cmd == "help":
            comment(gh, number, HELP)
        elif cmd not in {"assign", "unassign", "label", "unlabel", "priority", "close", "reopen"}:
            continue
        elif note["author_association"] not in TRUSTED:
            comment(gh, number, f"@{user}, only repository collaborators can use `/{cmd}`.")
            return
        elif cmd == "assign":
            gh.call("POST", f"/issues/{number}/assignees", {"assignees": [user]})
        elif cmd == "unassign":
            gh.call("DELETE", f"/issues/{number}/assignees", {"assignees": [user]})
        elif cmd == "label" and arg:
            add_labels(gh, number, {arg[:50]: "ededed"})
        elif cmd == "unlabel" and arg:
            remove_label(gh, number, arg)
        elif cmd == "priority" and arg.lower() in {"high", "medium", "low"}:
            for level in ("high", "medium", "low"):
                remove_label(gh, number, f"priority: {level}")
            add_labels(gh, number, {f"priority: {arg.lower()}": "d93f0b"})
        elif cmd in {"close", "reopen"}:
            gh.call("PATCH", f"/issues/{number}", {"state": "closed" if cmd == "close" else "open"})
        else:
            comment(gh, number, f"@{user}, I couldn't read `/{cmd}`. Type `/help`.")


def age_days(stamp, now):
    return (now - dt.datetime.fromisoformat(stamp.replace("Z", "+00:00"))).days


def stale(gh, _event, now=None):
    now = now or dt.datetime.now(dt.timezone.utc)
    for item in list(gh.pages("/issues?state=open")):
        names = {l["name"] for l in item["labels"]}
        if "pull_request" in item or names & EXEMPT:
            continue
        idle = age_days(item["updated_at"], now)
        if "stale" in names and idle >= CLOSE_DAYS:
            comment(gh, item["number"], "Closing this because it has had no activity. Reopen it any time.")
            gh.call("PATCH", f"/issues/{item['number']}", {"state": "closed", "state_reason": "not_planned"})
        elif "stale" not in names and idle >= STALE_DAYS:
            add_labels(gh, item["number"], {"stale": "cfd3d7"})
            comment(gh, item["number"], f"No activity for {STALE_DAYS} days. Comment to keep this open, "
                                        f"or it will close in {CLOSE_DAYS} days.")


def digest(gh, _event, now=None):
    now = now or dt.datetime.now(dt.timezone.utc)
    items = list(gh.pages("/issues?state=open"))
    report = [i for i in items if any(l["name"] == "digest" for l in i["labels"])]
    items = [i for i in items if i not in report]
    pulls = [i for i in items if "pull_request" in i]
    issues = [i for i in items if "pull_request" not in i]
    high = [i for i in issues if any(l["name"] == "priority: high" for l in i["labels"])]

    def listing(rows):
        return [f"- #{i['number']} ({age_days(i['created_at'], now)} days old)" for i in rows[:20]] or ["- None"]

    body = "\n".join([f"Updated {now:%d %B %Y}", "",
                      f"**Open pull requests: {len(pulls)}**", *listing(pulls), "",
                      f"**High priority issues: {len(high)}**", *listing(high), "",
                      f"**All open issues: {len(issues)}**", *listing(issues)])
    if report:
        gh.call("PATCH", f"/issues/{report[0]['number']}", {"body": body})
    else:
        gh.call("POST", "/labels", {"name": "digest", "color": "5319e7"}, ok=(422,))
        gh.call("POST", "/issues", {"title": "Weekly project report", "body": body, "labels": ["digest"]})


def report(gh, event):
    with open(os.environ["REPORT_FILE"], encoding="utf-8") as fh:
        upsert(gh, event["pull_request"]["number"], "survey", fh.read())


JOBS = {"triage": triage, "pr": pr, "command": command, "stale": stale, "digest": digest, "report": report}


def main(argv, env=os.environ):
    if len(argv) != 1 or argv[0] not in JOBS:
        print(f"Usage: python3 bot.py <{'|'.join(JOBS)}>", file=sys.stderr)
        return 2
    missing = [k for k in ("GITHUB_EVENT_PATH", "GITHUB_REPOSITORY", "GITHUB_TOKEN") if not env.get(k)]
    if missing:
        print(f"Missing environment variables: {', '.join(missing)}. GitHub Actions sets these; "
              "to test locally run: python3 -m unittest discover -s .github/bot", file=sys.stderr)
        return 2
    with open(env["GITHUB_EVENT_PATH"], encoding="utf-8") as fh:
        payload = json.load(fh)
    client = GitHub(env["GITHUB_REPOSITORY"], env["GITHUB_TOKEN"])
    return JOBS[argv[0]](client, payload) or 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
