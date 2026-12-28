import contextlib
import datetime as dt
import io
import unittest
import urllib.error
from email.message import Message
from unittest import mock

import bot

NOW = dt.datetime(2026, 12, 23, tzinfo=dt.timezone.utc)


class Fake:
    def __init__(self, pages=None):
        self.calls, self.data = [], pages or {}

    def call(self, method, path, data=None, ok=()):
        self.calls.append((method, path, data))

    def pages(self, path):
        return iter(self.data.get(path, []))

    def did(self, method, path):
        return [d for m, p, d in self.calls if m == method and p == path]


def note(body, who="OWNER"):
    return {"issue": {"number": 7, "labels": []},
            "comment": {"body": body, "author_association": who, "user": {"login": "u", "type": "User"}}}


def changed(name, patch="", changes=1):
    return {"filename": name, "status": "modified", "patch": patch, "changes": changes}


class BotTest(unittest.TestCase):
    def test_triage_labels_bug_and_asks_for_detail(self):
        gh = Fake()
        bot.triage(gh, {"issue": {"number": 1, "title": "Crash on CSV upload", "body": "",
                                  "user": {"login": "u", "type": "User"}}})
        self.assertEqual(gh.did("POST", "/issues/1/labels")[0]["labels"], ["bug", "survey-data"])
        self.assertIn("steps to reproduce", gh.did("POST", "/issues/1/comments")[0]["body"])

    def test_stranger_cannot_close(self):
        gh = Fake()
        bot.command(gh, note("/close", who="NONE"))
        self.assertEqual(gh.did("PATCH", "/issues/7"), [])

    def test_owner_can_close(self):
        gh = Fake()
        bot.command(gh, note("done\n/close"))
        self.assertEqual(gh.did("PATCH", "/issues/7"), [{"state": "closed"}])

    def test_env_blocked_but_example_allowed(self):
        self.assertTrue(bot.inspect_pr([changed(".env")], {})[1])
        self.assertTrue(bot.inspect_pr([changed("geosurvey/.env.local")], {})[1])
        self.assertFalse(bot.inspect_pr([changed("geosurvey/.env.example")], {})[1])

    def test_token_in_added_line_is_blocked(self):
        token = "ghp_" + "a" * 36
        self.assertTrue(bot.inspect_pr([changed("A.java", "+String t = \"" + token + "\";")], {})[1])
        self.assertFalse(bot.inspect_pr([changed("A.java", "-String t = \"" + token + "\";")], {})[1])

    def test_missing_tests_warning_and_large_file(self):
        _, _, warnings = bot.inspect_pr([changed("geosurvey/src/main/java/A.java")], {})
        self.assertIn("tests", warnings[0])
        _, _, warnings = bot.inspect_pr([changed("big.tif")], {"big.tif": 10**8})
        self.assertIn("5 MB", warnings[0])

    def test_stale_marks_then_closes_and_spares_bugs(self):
        def item(n, days, *labels):
            return {"number": n, "labels": [{"name": x} for x in labels],
                    "updated_at": (NOW - dt.timedelta(days=days)).isoformat()}
        gh = Fake({"/issues?state=open": [item(1, 40), item(2, 20, "stale"), item(3, 90, "bug"), item(4, 2)]})
        bot.stale(gh, {}, now=NOW)
        self.assertTrue(gh.did("POST", "/issues/1/labels"))
        self.assertTrue(gh.did("PATCH", "/issues/2"))
        self.assertFalse([c for c in gh.calls if "/issues/3" in c[1] or "/issues/4" in c[1]])

    def test_digest_creates_then_updates(self):
        gh = Fake()
        bot.digest(gh, {}, now=NOW)
        self.assertTrue(gh.did("POST", "/issues"))
        gh = Fake({"/issues?state=open": [{"number": 9, "labels": [{"name": "digest"}]}]})
        bot.digest(gh, {}, now=NOW)
        self.assertTrue(gh.did("PATCH", "/issues/9"))

    def test_upsert_edits_existing_bot_comment(self):
        gh = Fake({"/issues/1/comments": [{"id": 5, "body": "<!-- geosurvey-bot:pr -->\nold",
                                           "user": {"type": "Bot"}}]})
        bot.upsert(gh, 1, "pr", "new")
        self.assertTrue(gh.did("PATCH", "/issues/comments/5"))

    def test_upsert_survives_deleted_author_and_empty_body(self):
        gh = Fake({"/issues/1/comments": [{"id": 5, "body": None, "user": None},
                                           {"id": 6, "body": None, "user": {"type": "Bot"}}]})
        bot.upsert(gh, 1, "pr", "new")
        self.assertTrue(gh.did("POST", "/issues/1/comments"))

    def test_pages_handles_empty_response_and_follows_pages(self):
        gh = bot.GitHub("o/r", "t")
        with mock.patch.object(gh, "call", return_value=None):
            self.assertEqual(list(gh.pages("/issues")), [])
        with mock.patch.object(gh, "call", side_effect=[[0] * 100, [1]]) as call:
            self.assertEqual(len(list(gh.pages("/issues?state=open"))), 101)
        self.assertIn("&per_page=100&page=2", call.call_args[0][1])

    def run_pr_with_write_error(self, code, filename):
        gh = Fake({"/pulls/3/files": [changed(filename)]})

        def call(method, path, data=None, ok=()):
            if method != "GET":
                raise urllib.error.HTTPError(path, code, "no", Message(), None)
        event = {"pull_request": {"number": 3, "head": {"sha": "abc"}, "labels": []}}
        with mock.patch.object(gh, "call", call), mock.patch.object(bot, "job_summary") as summary, \
                contextlib.redirect_stdout(io.StringIO()):
            result = bot.pr(gh, event)
        return result, summary.call_args[0][0]

    def test_read_only_token_still_reports_the_result(self):
        result, summary = self.run_pr_with_write_error(403, ".env")
        self.assertEqual(result, 1)
        self.assertIn("secrets file", summary)
        self.assertEqual(self.run_pr_with_write_error(403, "a.txt")[0], 0)

    def test_other_api_errors_are_not_hidden(self):
        with self.assertRaises(urllib.error.HTTPError):
            self.run_pr_with_write_error(500, "a.txt")

    def test_main_explains_bad_usage_and_missing_settings(self):
        for argv, expected in (([], "Usage"), (["nope"], "Usage"), (["pr"], "GITHUB_EVENT_PATH")):
            err = io.StringIO()
            with contextlib.redirect_stderr(err):
                self.assertEqual(bot.main(argv, {}), 2)
            self.assertIn(expected, err.getvalue())


if __name__ == "__main__":
    unittest.main()
