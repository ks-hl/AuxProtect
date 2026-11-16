#!/usr/bin/env python3
"""Fail when a shipped jar contains bytecode newer than Java 17 (class file major 61).

Usage: check-class-versions.py <jar>

Classes under META-INF/versions/ are reported but ignored for the major-version failure check,
so a correct multi-release dependency is not rejected. An entry under the unrelocated
dev/kshl/kshlib/ package is a failure even when it sits below META-INF/versions/<n>/, because
the plugin shades KshLib into dev/kshl/auxprotect/kshlib/.

Jars nested inside the jar are scanned one level deep and reported as
<outer>.jar!/<inner entry>. A jar inside a nested jar is not opened.

Exits: 1 on a violation, 2 on usage/IO problems, 0 otherwise.
"""

import collections
import io
import os
import re
import sys
import zipfile

MAX_MAJOR = 61
UNRELOCATED_PREFIX = "dev/kshl/kshlib/"
VERSIONED_PREFIX = re.compile(r"^META-INF/versions/\d+/")


class ScanError(Exception):
    """A jar or class entry that cannot be read: an IO problem, not a pass."""


def usage(message):
    sys.stderr.write("error: %s\nusage: %s <jar>\n" % (message, sys.argv[0]))
    return 2


def is_unrelocated(name):
    """True for a KshLib class that is not relocated, ignoring an optional versions prefix."""
    return VERSIONED_PREFIX.sub("", name, count=1).startswith(UNRELOCATED_PREFIX)


def scan(archive, prefix, main_counts, versioned_counts, unrelocated, allow_nested):
    for name in archive.namelist():
        display = prefix + name
        if is_unrelocated(name):
            unrelocated.append(display)

        if allow_nested and name.endswith(".jar"):
            try:
                data = archive.read(name)
            except (OSError, zipfile.BadZipFile) as exc:
                raise ScanError("cannot read nested jar %s: %s" % (display, exc))
            try:
                inner = zipfile.ZipFile(io.BytesIO(data))
            except (OSError, zipfile.BadZipFile) as exc:
                raise ScanError("cannot read nested jar %s: %s" % (display, exc))
            with inner:
                scan(inner, display + "!/", main_counts, versioned_counts, unrelocated, False)
            continue

        if not name.endswith(".class"):
            continue
        try:
            data = archive.read(name)
        except (OSError, zipfile.BadZipFile) as exc:
            raise ScanError("cannot read %s: %s" % (display, exc))
        if len(data) < 8:
            raise ScanError("truncated class file: %s" % display)
        major = int.from_bytes(data[6:8], "big")
        if name.startswith("META-INF/versions/"):
            versioned_counts[major] += 1
        else:
            main_counts[major] += 1


def compile_report(path):
    try:
        archive = zipfile.ZipFile(path)
    except (OSError, zipfile.BadZipFile) as exc:
        raise ScanError("cannot open %s: %s" % (path, exc))

    main_counts = collections.Counter()
    versioned_counts = collections.Counter()
    unrelocated = []
    with archive:
        scan(archive, "", main_counts, versioned_counts, unrelocated, True)
    return main_counts, versioned_counts, unrelocated


def main(argv):
    if len(argv) != 2:
        return usage("expected exactly one argument")

    path = argv[1]
    if not os.path.exists(path):
        return usage("no such file: %s" % path)
    if os.path.isdir(path) or not zipfile.is_zipfile(path):
        return usage("not a jar file: %s" % path)

    try:
        main_counts, versioned_counts, unrelocated = compile_report(path)
    except ScanError as exc:
        return usage(str(exc))

    print("%s" % path)
    print("major: count")
    for major in sorted(main_counts):
        print("%d: %d" % (major, main_counts[major]))
    if not main_counts:
        print("(no classes)")

    if versioned_counts:
        print("META-INF/versions (reported only, not checked):")
        for major in sorted(versioned_counts):
            print("%d: %d" % (major, versioned_counts[major]))

    failed = False

    too_new = sorted(m for m in main_counts if m > MAX_MAJOR)
    if too_new:
        failed = True
        print("FAIL: class file major(s) above %d: %s" % (MAX_MAJOR, ", ".join(str(m) for m in too_new)))

    if unrelocated:
        failed = True
        print("FAIL: %d entry/entries under %s:" % (len(unrelocated), UNRELOCATED_PREFIX))
        for name in sorted(unrelocated)[:20]:
            print("  %s" % name)
        if len(unrelocated) > 20:
            print("  ... %d more" % (len(unrelocated) - 20))

    if failed:
        return 1

    print("OK: no class above major %d, KshLib relocated" % MAX_MAJOR)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
