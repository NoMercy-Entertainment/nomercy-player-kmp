import json
import os
import pathlib
import re
import shutil
import subprocess
import sys
import tempfile
import unittest


SCRIPT = pathlib.Path(__file__).with_name("release-xcframework.sh")


class ChecksumStampTest(unittest.TestCase):
    def test_replaces_checksum_from_previous_release(self):
        source = SCRIPT.read_text(encoding="utf-8")
        stamp = re.search(r"python3 - .*?<<'PY'\n(.*?)\nPY", source, re.S)
        self.assertIsNotNone(stamp)
        old = "a" * 64
        new = "b" * 64
        with tempfile.TemporaryDirectory() as directory:
            manifest = pathlib.Path(directory) / "Package.swift"
            manifest.write_text(
                '.binaryTarget(name: "Core", url: "https://example.test/download/v0.2.7/Core.zip", '
                f'checksum: "{old}")\n',
                encoding="utf-8",
            )
            subprocess.run(
                [sys.executable, "-c", stamp.group(1), str(manifest), new, "v0.2.8"],
                check=True,
                capture_output=True,
                text=True,
            )
            stamped = manifest.read_text(encoding="utf-8")
            self.assertIn(f'checksum: "{new}"', stamped)
            self.assertIn("/download/v0.2.8/", stamped)


def git(cwd, *args):
    return subprocess.run(
        ["git", *args], cwd=cwd, check=True, capture_output=True, text=True
    ).stdout.strip()


class SignedStampTest(unittest.TestCase):
    """The stamp is committed through the GitHub API, so it is signed (Verified)."""

    def test_stamp_goes_through_signed_commit_and_never_git_push(self):
        source = SCRIPT.read_text(encoding="utf-8")
        block = re.search(r"\nif ! git diff --quiet -- .*?\nfi\n", source, re.S)
        self.assertIsNotNone(block)
        self.assertIn("signed-commit.sh", block.group(0))
        self.assertNotRegex(block.group(0), r"git (commit|push|config)")


class ChangeDetectionTest(unittest.TestCase):
    """signed-commit.sh skips the API call when the branch already holds the files."""

    def test_unchanged_file_is_a_no_op_and_a_new_file_is_a_change(self):
        bash = shutil.which("bash")
        helper = SCRIPT.with_name("signed-commit.sh")
        with tempfile.TemporaryDirectory() as directory:
            root = pathlib.Path(directory)
            origin, work = root / "origin.git", root / "work"
            git(root, "init", "-q", "--bare", "-b", "master", str(origin))
            git(root, "clone", "-q", str(origin), str(work))
            (work / "Package.swift").write_text("same\n", encoding="utf-8")
            git(work, "add", ".")
            git(work, "-c", "user.name=t", "-c", "user.email=t@example.test", "-c", "commit.gpgsign=false", "commit", "-qm", "base")
            git(work, "push", "-q", "origin", "HEAD:master")
            # A gh that always fails comes first on PATH, so no test ever reaches the API.
            fake = root / "bin"
            fake.mkdir()
            (fake / "gh").write_text("#!/usr/bin/env bash\nexit 1\n", encoding="utf-8")
            (fake / "gh").chmod(0o755)
            env = {**os.environ, "PATH": str(fake) + os.pathsep + os.environ["PATH"]}
            same = subprocess.run([bash, str(helper), "o/r", "master", "m", "Package.swift"],
                                  cwd=work, env=env, capture_output=True, text=True)
            self.assertEqual(same.returncode, 0, same.stderr)
            self.assertIn("no changes", same.stderr)
            (work / "new.txt").write_text("new\n", encoding="utf-8")
            new = subprocess.run([bash, str(helper), "o/r", "master", "m", "new.txt"],
                                 cwd=work, env=env, capture_output=True, text=True)
            self.assertNotIn("no changes", new.stderr)

    def test_a_path_named_twice_is_sent_once(self):
        # v0.2.38: the core stamp passed Package.swift twice and the API refused the commit.
        bash = shutil.which("bash")
        helper = SCRIPT.with_name("signed-commit.sh")
        with tempfile.TemporaryDirectory() as directory:
            root = pathlib.Path(directory)
            origin, work = root / "origin.git", root / "work"
            git(root, "init", "-q", "--bare", "-b", "master", str(origin))
            git(root, "clone", "-q", str(origin), str(work))
            (work / "Package.swift").write_text("old\n", encoding="utf-8")
            git(work, "add", ".")
            git(work, "-c", "user.name=t", "-c", "user.email=t@example.test", "-c", "commit.gpgsign=false", "commit", "-qm", "base")
            git(work, "push", "-q", "origin", "HEAD:master")
            (work / "Package.swift").write_text("stamped\n", encoding="utf-8")
            request = root / "request.json"
            fake = root / "bin"
            fake.mkdir()
            (fake / "gh").write_text(
                "#!/usr/bin/env bash\n"
                'if [ "$2" = graphql ]; then cat > "$REQUEST"; echo oid1; else echo head1; fi\n',
                encoding="utf-8")
            (fake / "gh").chmod(0o755)
            env = {**os.environ, "PATH": str(fake) + os.pathsep + os.environ["PATH"], "REQUEST": str(request)}
            run = subprocess.run([bash, str(helper), "o/r", "master", "m", "Package.swift", "Package.swift"],
                                 cwd=work, env=env, capture_output=True, text=True)
            self.assertEqual(run.returncode, 0, run.stderr)
            changes = json.loads(request.read_text(encoding="utf-8"))["variables"]["input"]["fileChanges"]
            self.assertEqual([a["path"] for a in changes["additions"]], ["Package.swift"])


if __name__ == "__main__":
    unittest.main()
