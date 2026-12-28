import os
import pathlib
import re
import shutil
import subprocess
import tempfile
import textwrap
import unittest

WORKFLOW = pathlib.Path(__file__).resolve().parent.parent / ".github/workflows/release.yml"

# Stands in for git: $PUSH says what becomes of the last push, and with $OFFLINE GitHub cannot be asked afterwards.
GIT = """#!/bin/bash
case "$1 $2" in
  "push --atomic")
    if [ "$PUSH" = refused ]; then exit 1; fi
    "$REAL_GIT" "$@"
    if [ "$PUSH" = "answer lost" ]; then exit 128; fi ;;
  "ls-remote origin")
    if [ -n "$OFFLINE" ]; then exit 128; fi
    "$REAL_GIT" "$@" ;;
  *) "$REAL_GIT" "$@" ;;
esac
"""


def push_step():
    """The script of the step "Commit changelog and tag"."""
    text = WORKFLOW.read_text(encoding="utf-8")
    step = text.split("- name: Commit changelog and tag\n")[1].split("\n      - name: ")[0]
    return textwrap.dedent(re.split(r"^ +run: \|\n", step, flags=re.MULTILINE)[1])


class PushReleaseTest(unittest.TestCase):
    """Runs the step against a local repository in place of GitHub."""

    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.root = pathlib.Path(directory.name)
        self.real_git = shutil.which("git")
        self.work = self.root / "work"
        self.git("init", "-q", "--bare", "-b", "main", "origin.git", cwd=self.root)
        self.git("init", "-q", "-b", "main", "work", cwd=self.root)
        for name, value in {"user.name": "Test", "user.email": "test@example.com", "commit.gpgsign": "false"}.items():
            self.git("config", name, value)
        changelog = self.work / "CHANGELOG.md"
        changelog.write_text("old", encoding="utf-8")
        self.git("add", "-A")
        self.git("commit", "-q", "-m", "old")
        self.git("remote", "add", "origin", "../origin.git")
        self.git("push", "-q", "origin", "main")
        changelog.write_text("new", encoding="utf-8")

        commands = self.root / "bin"
        commands.mkdir()
        for name, script in {"git": GIT, "gh": "#!/bin/sh\n", "sleep": "#!/bin/sh\n"}.items():
            (commands / name).write_text(script, encoding="utf-8")
            (commands / name).chmod(0o755)

    def git(self, *args, cwd=None):
        return subprocess.run(
            [self.real_git, *args], cwd=cwd or self.work, check=True, capture_output=True, text=True
        ).stdout.strip()

    def run_step(self, push, offline=False):
        return subprocess.run(
            ["bash", "-e", "-c", push_step()], cwd=self.work, capture_output=True, text=True,
            env={
                **os.environ,
                "PATH": f"{self.root / 'bin'}{os.pathsep}{os.environ['PATH']}",
                "REAL_GIT": self.real_git,
                "PUSH": push,
                "OFFLINE": "yes" if offline else "",
                "VERSION": "1.0.0",
                "TAG": "v1.0.0",
            },
        )

    def pushed(self):
        """Whether the release commit has reached both main and the tag. One without the other is an error."""
        refs = dict(reversed(line.split("\t")) for line in self.git("ls-remote", "origin").splitlines())
        commit = self.git("rev-parse", "HEAD")
        main, tag = refs["refs/heads/main"] == commit, refs.get("refs/tags/v1.0.0") == commit
        self.assertEqual(main, tag)
        return tag

    def test_passes_when_the_push_succeeds(self):
        self.assertEqual(0, self.run_step("accepted").returncode)
        self.assertTrue(self.pushed())

    def test_passes_when_only_the_answer_to_the_push_is_lost(self):
        self.assertEqual(0, self.run_step("answer lost").returncode)
        self.assertTrue(self.pushed())

    def test_fails_when_github_refuses_the_push(self):
        self.assertEqual(1, self.run_step("refused").returncode)
        self.assertFalse(self.pushed())

    def test_does_not_claim_a_failed_push_when_github_cannot_be_asked(self):
        result = self.run_step("answer lost", offline=True)
        self.assertEqual(1, result.returncode)
        self.assertIn("Could not confirm that v1.0.0 was pushed", result.stdout)


if __name__ == "__main__":
    unittest.main()
