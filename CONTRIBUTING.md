# Contributing to Koltar

Thanks for helping make driving in Mauritius easier.

## Ways to help
- **Road data:** wrong turn, missing road, wrong name or speed limit. Open a *Road data* issue, or fix it in OpenStreetMap and link the change.
- **Translations:** every screen is in English and French. Open a *Translation* issue for wording that reads badly.
- **Code:** pick an issue labelled `good first issue` or `help wanted` and say you are on it.

## Workflow
1. Open or pick an issue, so the work is agreed before you start.
2. Branch from `main`: `feat/<issue>-short-name`, `fix/<issue>-short-name`, `docs/...`, `chore/...`.
3. Commit with [Conventional Commits](https://www.conventionalcommits.org/) (`feat:`, `fix:`, `docs:`, `test:`, `ci:`, `chore:`, `refactor:`), one change per commit.
4. Open a pull request with the template filled in and the issue linked (`Closes #12`).
5. CI must pass and a code owner must approve. Pull requests are squash-merged.

## Rules for every change
- Every user-facing string goes into `shared/strings/en.json` and `shared/strings/fr.json` together.
- No secrets, keys or personal data in the repository.
- Tests for new logic; screenshots for UI changes (light and dark, English and French).
- Map data stays under the ODbL; credit OpenStreetMap wherever the map is shown.

## Releases
Versions follow [Semantic Versioning](https://semver.org/). Release notes are drafted from merged pull requests by label, and each release attaches the Android build and the map packs.
