# Contributing

Issues and pull requests are welcome here.

This repository is a copy. SSC edits the mod in its private main repository and copies each release here, so a merge in this repository would be overwritten by the next release. When we accept a pull request, we apply the same change in the main repository, with you as the commit's co-author, and it shows up here with the next release. We then close your pull request with a link to that release.

By opening a pull request you agree that your change is licensed under the LGPL-3.0, the same as the rest of the mod ([LICENSE](LICENSE)).

Before you start on something big, open an issue first, so we can say whether it fits.

- Build with JDK 25: `./gradlew build`. It runs the tests and checks the jar's size budget.
- If your change alters what the mod reads, sends or runs, update the matching page in `docs/` in the same pull request.
- Security problems go through [SECURITY.md](SECURITY.md), not a public issue.
