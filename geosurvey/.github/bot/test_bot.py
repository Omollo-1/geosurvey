import datetime as dt
import unittest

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


if __name__ == "__main__":
    unittest.main()
