# GeoSurvey Bot

| Feature | When it runs |
|---|---|
| Label and answer new issues | Issue opened |
| Comment commands (`/help`) | New comment |
| Secret, large-file, missing-test and size checks; area labels | Pull request |
| Survey CSV validation | Pull request changing `geosurvey/sample-data/*.csv` |
| Weekly project report | Monday 08:00 Nairobi |
| Mark idle issues stale, later close them | Daily (30 + 14 days) |
| Build and publish a release | Push a tag such as `v1.0.0` |
| Email: commits, issues, comments, pull requests, reviews, failures | As they happen (needs `SMTP_USER`, `SMTP_PASSWORD`, `MAIL_TO` secrets) |
| Dependency update pull requests | Weekly (Dependabot) |

Settings are at the top of `bot.py`. Test with `python3 -m unittest discover -s .github/bot`.

Pull requests from forks get a read-only token and no secrets: their check result appears in
the job summary instead of a comment, and no email is sent.

Limits: the secret check knows only common key formats. GitHub pauses scheduled
workflows in public repositories after 60 days without activity.
