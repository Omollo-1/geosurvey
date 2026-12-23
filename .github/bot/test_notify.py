import json
from pathlib import Path
import tempfile
import unittest
from unittest import mock

import notify


class NotifyTest(unittest.TestCase):
    def test_push_lists_commits(self):
        subject, body = notify.build("push", {"ref": "refs/heads/main", "compare": "u", "commits": [
            {"id": "abcdef123", "message": "Fix CSV\n\ndetail", "author": {"name": "J"}}]})
        self.assertEqual(subject, "1 new commit(s) on main")
        self.assertIn("abcdef1 Fix CSV (J)", body)

    def test_only_failed_runs_are_sent(self):
        run = {"name": "CI", "head_branch": "main", "html_url": "u", "conclusion": "success"}
        self.assertIsNone(notify.build("workflow_run", {"workflow_run": run}))
        run["conclusion"] = "failure"
        self.assertTrue(notify.build("workflow_run", {"workflow_run": run})[0].startswith("FAILED"))

    def test_review_and_merge(self):
        pull = {"number": 2, "title": "T", "html_url": "u", "body": None, "merged": True}
        review = {"state": "changes_requested", "body": "Please fix", "html_url": "r"}
        self.assertIn("changes requested", notify.build("pull_request_review",
                                                        {"pull_request": pull, "review": review})[0])
        self.assertIn("merged", notify.build("pull_request_target",
                                             {"action": "closed", "pull_request": pull})[0])

    def test_send_uses_secrets_and_flattens_subject(self):
        issue = {"number": 1, "title": "a\nBcc: x@y.z", "html_url": "u", "body": "b"}
        with tempfile.TemporaryDirectory() as directory:
            event_path = Path(directory) / "event.json"
            event_path.write_text(json.dumps({"action": "opened", "issue": issue}), encoding="utf-8")
            env = {"SMTP_USER": "a@b.c", "SMTP_PASSWORD": "p", "MAIL_TO": "d@e.f",
                   "GITHUB_REPOSITORY": "o/r", "GITHUB_EVENT_NAME": "issues",
                   "GITHUB_EVENT_PATH": str(event_path)}
            with mock.patch("smtplib.SMTP_SSL") as server:
                notify.main(env)
        msg = server.return_value.__enter__.return_value.send_message.call_args[0][0]
        self.assertEqual(msg["To"], "d@e.f")
        self.assertIsNone(msg["Bcc"])

    def test_missing_secrets_does_not_send(self):
        with mock.patch("smtplib.SMTP_SSL") as server:
            notify.main({})
        server.assert_not_called()


if __name__ == "__main__":
    unittest.main()
