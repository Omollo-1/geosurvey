import json
from pathlib import Path
import smtplib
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
        self.assertIn("merged", notify.build("pull_request",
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

    def test_strips_whitespace_and_gmail_app_password_spaces(self):
        env = {"SMTP_USER": " a@b.c \n", "SMTP_PASSWORD": " abcd efgh ijkl mnop \n",
               "MAIL_TO": " d@e.f ", "GITHUB_REPOSITORY": "o/r"}
        with mock.patch("smtplib.SMTP_SSL") as server:
            notify.send("Sub", "Body", env)
        smtp = server.return_value.__enter__.return_value
        smtp.login.assert_called_once_with("a@b.c", "abcdefghijklmnop")
        msg = smtp.send_message.call_args[0][0]
        self.assertEqual(msg["From"], "a@b.c")
        self.assertEqual(msg["To"], "d@e.f")

    def test_custom_port_uses_starttls(self):
        env = {"SMTP_USER": "u", "SMTP_PASSWORD": "my secret pass", "SMTP_HOST": "mail.example.com",
               "SMTP_PORT": "587", "MAIL_TO": "d@e.f", "GITHUB_REPOSITORY": "o/r"}
        with mock.patch("smtplib.SMTP") as server:
            notify.send("Sub", "Body", env)
        server.assert_called_once_with("mail.example.com", 587, timeout=30)
        smtp = server.return_value.__enter__.return_value
        smtp.starttls.assert_called_once()
        smtp.login.assert_called_once_with("u", "my secret pass")

    def test_retries_once_on_disconnect(self):
        env = {"SMTP_USER": "u", "SMTP_PASSWORD": "p", "MAIL_TO": "d@e.f", "GITHUB_REPOSITORY": "o/r"}
        ok_smtp = mock.MagicMock()
        bad_smtp = mock.MagicMock()
        bad_smtp.login.side_effect = smtplib.SMTPServerDisconnected("closed")
        with mock.patch("smtplib.SMTP_SSL") as server:
            server.return_value.__enter__.side_effect = [bad_smtp, ok_smtp]
            notify.send("Sub", "Body", env)
        self.assertEqual(server.call_count, 2)
        ok_smtp.send_message.assert_called_once()

    def test_main_prints_clear_error_without_secret(self):
        for failure in (smtplib.SMTPServerDisconnected("Connection unexpectedly closed"), TimeoutError("timed out")):
            with self.subTest(type(failure).__name__):
                self.check_clear_error(failure)

    def check_clear_error(self, failure):
        issue = {"number": 1, "title": "T", "html_url": "u", "body": "b"}
        with tempfile.TemporaryDirectory() as directory:
            event_path = Path(directory) / "event.json"
            event_path.write_text(json.dumps({"action": "opened", "issue": issue}), encoding="utf-8")
            env = {"SMTP_USER": "a@b.c", "SMTP_PASSWORD": "super-secret-value", "MAIL_TO": "d@e.f",
                   "GITHUB_REPOSITORY": "o/r", "GITHUB_EVENT_NAME": "issues",
                   "GITHUB_EVENT_PATH": str(event_path)}
            with mock.patch("smtplib.SMTP_SSL") as server, mock.patch("builtins.print") as printer:
                server.return_value.__enter__.return_value.login.side_effect = failure
                with self.assertRaises(SystemExit) as ctx:
                    notify.main(env)
        self.assertEqual(ctx.exception.code, 1)
        logged = " ".join(str(c) for c in printer.call_args_list)
        self.assertIn("::error::Email delivery failed", logged)
        self.assertNotIn("super-secret-value", logged)


if __name__ == "__main__":
    unittest.main()
