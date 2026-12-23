import unittest

from release import next_version, release_changelog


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
            "# Changelog\n\n## Unreleased\n\n### Neu\n\n- B\n\n## 1.0.0 - 2026-12-24\n\n- A\n",
            "1.1.0",
            "2027-01-02",
        )
        self.assertEqual(
            "# Changelog\n\n## Unreleased\n\n## 1.1.0 - 2027-01-02\n\n### Neu\n\n- B\n\n"
            "## 1.0.0 - 2026-12-24\n\n- A\n",
            changelog,
        )
        self.assertEqual("### Neu\n\n- B\n", notes)

    def test_refuses_a_release_without_entries(self):
        with self.assertRaises(ValueError):
            release_changelog(
                "## Unreleased\n\n### Neu\n\n## 1.0.0 - 2026-12-24\n\n- A\n", "1.0.1", "2027-01-02"
            )


if __name__ == "__main__":
    unittest.main()
