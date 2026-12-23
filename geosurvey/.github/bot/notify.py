"""Email repository activity. Standard library only; settings come from GitHub secrets."""
import json
import os
import smtplib
import ssl
from email.message import EmailMessage

FAILED = {"failure", "timed_out", "startup_failure"}


def build(name, event):
    """Return (subject, body) for an event, or None if it is not worth an email."""
    action = event.get("action", "")
    who = (event.get("sender") or {}).get("login", "someone")

    if name == "push":
        commits = event.get("commits") or []
        if not commits:
            return None  # branch or tag deleted, or nothing new
        branch = event["ref"].removeprefix("refs/heads/")
        rows = [f"- {c['id'][:7]} {c['message'].splitlines()[0] if c['message'] else ''} "
                f"({c['author']['name']})" for c in commits[:20]]
        return (f"{len(commits)} new commit(s) on {branch}",
                "\n".join([f"Pushed by {who}", "", *rows, "", event["compare"]]))

    if name == "workflow_run":
        run = event["workflow_run"]
        if run["conclusion"] not in FAILED:
            return None
        return (f"FAILED: {run['name']} on {run['head_branch']}",
                f"Result: {run['conclusion']}\nTriggered by: {who}\n\nOpen the log:\n{run['html_url']}")

    item = event.get("pull_request") or event.get("issue")
    if name == "pull_request_review":
        review = event["review"]
        kind, state = "Review", review["state"].replace("_", " ")
        text, url = review.get("body"), review["html_url"]
    elif name in ("issue_comment", "pull_request_review_comment"):
        kind, state = "Comment", "added"
        text, url = event["comment"].get("body"), event["comment"]["html_url"]
    elif name in ("issues", "pull_request_target"):
        kind = "Issue" if name == "issues" else "Pull request"
        state = "merged" if action == "closed" and item.get("merged") else action
        text, url = item.get("body"), item["html_url"]
    else:
        return None
    return (f"{kind} {state}: #{item['number']} {item['title']}",
            f"By: {who}\n\n{(text or '(no text)')[:3000]}\n\n{url}")


def send(subject, body, env):
    msg = EmailMessage()
    msg["Subject"] = " ".join(f"[{env['GITHUB_REPOSITORY']}] {subject}".split())[:200]
    msg["From"], msg["To"] = env["SMTP_USER"], env["MAIL_TO"]
    msg.set_content(body)
    host = env.get("SMTP_HOST") or "smtp.gmail.com"
    with smtplib.SMTP_SSL(host, 465, context=ssl.create_default_context(), timeout=30) as smtp:
        smtp.login(env["SMTP_USER"], env["SMTP_PASSWORD"])
        smtp.send_message(msg)


def main(env=os.environ):
    if not all(env.get(k) for k in ("SMTP_USER", "SMTP_PASSWORD", "MAIL_TO")):
        print("::warning::Email skipped: SMTP_USER, SMTP_PASSWORD or MAIL_TO secret is not available.")
        return
    with open(env["GITHUB_EVENT_PATH"], encoding="utf-8") as fh:
        event = json.load(fh)
    mail = build(env["GITHUB_EVENT_NAME"], event)
    if mail:
        send(*mail, env)
        print("Email sent.")


if __name__ == "__main__":
    main()
