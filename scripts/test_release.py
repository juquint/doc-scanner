import contextlib
import io
import pathlib
import tempfile
import unittest
from unittest import mock

from release import check_format, main, next_version, release_changelog


class NextVersionTest(unittest.TestCase):
    def test_first_release_is_1_0_0(self):
        self.assertEqual("1.0.0", next_version(["something-else"], "patch"))

    def test_bumps_the_highest_version(self):
        tags = ["v1.9.4", "v1.10.2", "v1.2.0"]
        self.assertEqual("1.10.3", next_version(tags, "patch"))
        self.assertEqual("1.11.0", next_version(tags, "minor"))
        self.assertEqual("2.0.0", next_version(tags, "major"))


class ReleaseChangelogTest(unittest.TestCase):
    def test_moves_entries_under_the_version(self):
        changelog, notes = release_changelog(
            "# Changelog\n\n## Unreleased\n\n### Neu\n\n- B\n\n## 1.0.0 - 2026-12-24\n\n### Neu\n\n- A\n",
            "1.1.0",
            "2027-01-02",
        )
        self.assertEqual(
            "# Changelog\n\n## Unreleased\n\n## 1.1.0 - 2027-01-02\n\n### Neu\n\n- B\n\n"
            "## 1.0.0 - 2026-12-24\n\n### Neu\n\n- A\n",
            changelog,
        )
        self.assertEqual("### Neu\n\n- B\n", notes)

    def test_refuses_a_release_without_entries(self):
        with self.assertRaises(ValueError):
            release_changelog(
                "## Unreleased\n\n### Neu\n\n## 1.0.0 - 2026-12-24\n\n### Neu\n\n- A\n", "1.0.1", "2027-01-02"
            )


class CheckFormatTest(unittest.TestCase):
    """The app shows CHANGELOG.md itself and knows only this format."""

    VALID = "# Changelog\n\nIntro.\n\n## Unreleased\n\n## 1.0.0 - 2026-12-24\n\n### Neu\n\n- A\n"

    def test_accepts_the_format_the_app_can_read(self):
        check_format(self.VALID)

    def test_accepts_the_real_changelog(self):
        root = pathlib.Path(__file__).resolve().parent.parent
        check_format((root / "CHANGELOG.md").read_text(encoding="utf-8"))

    def test_names_the_line_the_app_could_not_read(self):
        for wrong in (
            "a line of its own",
            "  - nested",
            "* other bullet",
            "#### Too deep",
            "## 1.0.0",
            "## 1.0.0 - 2026-13-24",
        ):
            with self.subTest(wrong), self.assertRaisesRegex(ValueError, "line 12"):
                check_format(self.VALID + wrong + "\n")

    def test_refuses_an_entry_without_a_heading(self):
        with self.assertRaisesRegex(ValueError, "line 3"):
            check_format("## Unreleased\n\n- A\n")

    def test_refuses_a_heading_without_entries(self):
        for wrong, line in (
            ("## Unreleased\n\n### Neu\n\n### Behoben\n\n- A\n", 3),
            ("## Unreleased\n\n### Neu\n\n- A\n\n### Behoben\n", 7),
            ("## Unreleased\n\n## 1.0.0 - 2026-12-24\n", 3),
        ):
            with self.subTest(wrong), self.assertRaisesRegex(ValueError, f"line {line} "):
                check_format(wrong)

    def test_a_release_checks_the_format(self):
        with self.assertRaisesRegex(ValueError, "line 6"):
            release_changelog("## Unreleased\n\n### Neu\n\n- A\nmore of A\n", "1.0.0", "2026-12-24")


class TrialTest(unittest.TestCase):
    def test_without_notes_only_prints_the_version(self):
        changelog = "# Changelog\n\n## Unreleased\n\n## 1.0.0 - 2026-12-24\n\n### Neu\n\n- A\n"
        with tempfile.TemporaryDirectory() as directory, contextlib.chdir(directory):
            path = pathlib.Path("CHANGELOG.md")
            path.write_text(changelog, encoding="utf-8")
            output = io.StringIO()
            with (
                mock.patch("sys.argv", ["release.py", "minor"]),
                mock.patch("release.subprocess.run", return_value=mock.Mock(stdout="v1.0.0\n")),
                contextlib.redirect_stdout(output),
            ):
                main()
            self.assertEqual("1.1.0\n", output.getvalue())
            self.assertEqual(changelog, path.read_text(encoding="utf-8"))

    def test_refuses_a_changelog_the_app_cannot_show(self):
        with tempfile.TemporaryDirectory() as directory, contextlib.chdir(directory):
            pathlib.Path("CHANGELOG.md").write_text("## 1.0.0 - 2026-13-24\n\n### Neu\n\n- A\n", encoding="utf-8")
            with (
                mock.patch("sys.argv", ["release.py", "minor"]),
                mock.patch("release.subprocess.run", return_value=mock.Mock(stdout="v1.0.0\n")),
                self.assertRaisesRegex(SystemExit, "line 1 "),
            ):
                main()


if __name__ == "__main__":
    unittest.main()
