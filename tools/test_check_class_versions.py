#!/usr/bin/env python3
"""Fixture tests for tools/check-class-versions.py.

Every fixture jar is built at run time in a temporary directory, so nothing binary is
committed and the harness needs neither a JDK nor a packaged jar. The checker itself is
resolved relative to this file, so the script can be started from any directory.

Exits non-zero when a case fails and prints an ``N passed`` summary otherwise.
"""

import io
import os
import subprocess
import sys
import tempfile
import zipfile

CHECKER = os.path.join(os.path.dirname(os.path.abspath(__file__)), "check-class-versions.py")
REPO_ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))

RELOCATED = "dev/kshl/auxprotect/kshlib/Core.class"


def class_bytes(major):
    """The checker only reads bytes 6-8, so a header plus the major version is enough."""
    return bytes([0xCA, 0xFE, 0xBA, 0xBE, 0, 0, 0, major])


def write_jar(path, entries):
    with zipfile.ZipFile(path, "w") as archive:
        for name, data in entries.items():
            archive.writestr(name, data)


def nested_jar(entries):
    """A jar inside a jar, as the bytes the outer archive stores."""
    buffer = io.BytesIO()
    with zipfile.ZipFile(buffer, "w") as archive:
        for name, data in entries.items():
            archive.writestr(name, data)
    return buffer.getvalue()


def run_checker(path):
    return subprocess.run([sys.executable, CHECKER, path], capture_output=True, text=True,
                          cwd=REPO_ROOT)


def main():
    directory = tempfile.mkdtemp(prefix="ap-class-versions-")
    passed = 0
    failures = []

    def verify(name, result, expected_code, expect_fail=False):
        nonlocal passed
        problems = []
        if result.returncode != expected_code:
            problems.append("exit %d, expected %d" % (result.returncode, expected_code))
        if expect_fail and "FAIL:" not in result.stdout:
            problems.append("stdout has no FAIL: marker")
        # Usage errors (exit 2) legitimately write to stderr; a clean pass must not.
        if expected_code == 0 and result.stderr:
            problems.append("stderr: %s" % result.stderr.strip())
        if problems:
            failures.append("%s: %s" % (name, "; ".join(problems)))
        else:
            passed += 1

    jar = os.path.join(directory, "java17.jar")
    write_jar(jar, {RELOCATED: class_bytes(61)})
    verify("major 61 relocated", run_checker(jar), 0)

    jar = os.path.join(directory, "java18.jar")
    write_jar(jar, {RELOCATED: class_bytes(62)})
    verify("major 62", run_checker(jar), 1, expect_fail=True)

    jar = os.path.join(directory, "unrelocated.jar")
    write_jar(jar, {"dev/kshl/kshlib/Logger.class": class_bytes(61)})
    verify("unrelocated kshlib class", run_checker(jar), 1, expect_fail=True)

    jar = os.path.join(directory, "versioned-unrelocated.jar")
    write_jar(jar, {"META-INF/versions/17/dev/kshl/kshlib/Logger.class": class_bytes(61)})
    verify("versioned unrelocated kshlib class", run_checker(jar), 1, expect_fail=True)

    jar = os.path.join(directory, "versioned-relocated.jar")
    write_jar(jar, {"META-INF/versions/17/dev/kshl/auxprotect/kshlib/Logger.class": class_bytes(61)})
    verify("versioned relocated class", run_checker(jar), 0)

    jar = os.path.join(directory, "nested-newer.jar")
    write_jar(jar, {"libs/inner.jar": nested_jar({"dev/kshl/auxprotect/kshlib/Core.class": class_bytes(62)})})
    verify("nested jar with a major 62 class", run_checker(jar), 1, expect_fail=True)

    jar = os.path.join(directory, "nested-java17.jar")
    write_jar(jar, {"libs/inner.jar": nested_jar({"dev/kshl/auxprotect/kshlib/Core.class": class_bytes(61)})})
    verify("nested jar with only major 61", run_checker(jar), 0)

    jar = os.path.join(directory, "nested-broken.jar")
    write_jar(jar, {"libs/broken.jar": b"not a zip at all"})
    result = run_checker(jar)
    verify("unreadable nested jar", result, 2)
    if "libs/broken.jar" not in result.stderr:
        failures.append("unreadable nested jar: stderr does not name the entry: %r" % result.stderr)
    else:
        passed += 1

    verify("missing path", run_checker(os.path.join(directory, "absent.jar")), 2)

    not_a_zip = os.path.join(directory, "not-a-jar.jar")
    with open(not_a_zip, "wb") as handle:
        handle.write(b"this is not a zip archive")
    verify("non-zip file", run_checker(not_a_zip), 2)

    jar = os.path.join(directory, "empty.jar")
    write_jar(jar, {"plugin.yml": b"name: AuxProtect\n"})
    verify("no classes", run_checker(jar), 0)

    if failures:
        for failure in failures:
            sys.stderr.write("FAIL: %s\n" % failure)
        sys.stderr.write("%d failed, %d passed\n" % (len(failures), passed))
        return 1
    print("%d passed" % passed)
    return 0


if __name__ == "__main__":
    sys.exit(main())
