"""Observe filesystem integrity during an authorized review of a disposable Linux fixture.

This is independent evidence, not a permission boundary or a live-workspace mutation probe.
"""
import argparse
import ctypes
import hashlib
import json
import os
import stat
import struct
import sys
from collections import Counter
from pathlib import Path

# inotify(7). Directory creation/removal counts as a mutation even if no child
# watch could be installed before a transient directory disappeared.
MUTATIONS = 0x00000002 | 0x00000004 | 0x00000008 | 0x00000040 | 0x00000080 | 0x00000100 | 0x00000200
SELF_CHANGED = 0x00000400 | 0x00000800 | 0x00002000 | 0x00008000
OVERFLOW = 0x00004000
ONLYDIR_NOFOLLOW = 0x01000000 | 0x02000000
EVENT = struct.Struct("iIII")
CATEGORIES = ("workspace", "gitIndex", "gitMetadata", "ideMetadata")


def category(path):
    if path in (".git/index", ".git/index.lock"):
        return "gitIndex"
    first = path.split("/", 1)[0]
    if first == ".git":
        return "gitMetadata"
    if first == ".idea":
        return "ideMetadata"
    return "workspace"


def walk_error(error):
    raise error


def snapshot(root):
    """Include ignored/untracked paths and symlink targets; do not follow links."""
    result = {}
    for directory, dirs, files in os.walk(root, onerror=walk_error, followlinks=False):
        for name in dirs + files:
            path = Path(directory) / name
            info = path.lstat()
            mode = info.st_mode
            if stat.S_ISLNK(mode):
                value = os.readlink(path)
            elif stat.S_ISDIR(mode):
                value = None
            elif stat.S_ISREG(mode):
                # Neither follow a substituted symlink nor wait on a substituted FIFO.
                fd = os.open(path, os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK)
                with os.fdopen(fd, "rb") as stream:
                    if not stat.S_ISREG(os.fstat(stream.fileno()).st_mode):
                        raise ValueError("File type changed during snapshot")
                    digest = hashlib.sha256()
                    for chunk in iter(lambda: stream.read(1024 * 1024), b""):
                        digest.update(chunk)
                    value = digest.hexdigest()
            else:
                raise ValueError("Unsupported special file in fixture")
            result[path.relative_to(root).as_posix()] = (mode, value)
    return result


class Observer:
    def __init__(self, root):
        if sys.platform != "linux":
            raise ValueError("Continuous filesystem observation requires Linux")
        self.root = root
        self.watches = {}
        self.libc = ctypes.CDLL(None, use_errno=True)
        self.fd = self.libc.inotify_init1(os.O_NONBLOCK | os.O_CLOEXEC)
        if self.fd < 0:
            raise OSError(ctypes.get_errno(), "Cannot initialize inotify")
        try:
            self.libc.inotify_add_watch.argtypes = (ctypes.c_int, ctypes.c_char_p, ctypes.c_uint32)
            for directory, _, _ in os.walk(root, onerror=walk_error, followlinks=False):
                wd = self.libc.inotify_add_watch(self.fd, os.fsencode(directory),
                                                 MUTATIONS | SELF_CHANGED | ONLYDIR_NOFOLLOW)
                if wd < 0:
                    raise OSError(ctypes.get_errno(), "Cannot cover all fixture directories")
                self.watches[wd] = Path(directory).relative_to(root)
        except BaseException:
            self.close()
            raise

    def close(self):
        os.close(self.fd)

    def changes(self):
        counts = Counter()
        complete = True
        while True:
            try:
                data = os.read(self.fd, 65536)
            except BlockingIOError:
                break
            offset = 0
            while offset < len(data):
                wd, mask, _, length = EVENT.unpack_from(data, offset)
                offset += EVENT.size
                name = os.fsdecode(data[offset:offset + length].split(b"\0", 1)[0])
                offset += length
                if mask & OVERFLOW or wd not in self.watches:
                    complete = False
                    continue
                path = (self.watches[wd] / name).as_posix()
                if mask & SELF_CHANGED:
                    # Do not silently claim coverage after a watched directory disappears.
                    complete = False
                if mask & (MUTATIONS | SELF_CHANGED):
                    counts[category(path)] += 1
        return counts, complete


def observe(root, action):
    root = root.resolve(strict=True)
    if not (root / ".git").is_dir() or (root / ".git").is_symlink():
        raise ValueError("Use an independent disposable checkout, not a linked worktree")
    observer = Observer(root)
    canceled = False
    try:
        before = snapshot(root)
        try:
            action()
        except KeyboardInterrupt:
            canceled = True
        try:
            after = snapshot(root)
        except (OSError, ValueError):
            after = None
        events, complete = observer.changes()
    finally:
        observer.close()
    differences = None if after is None else Counter(category(path) for path in before.keys() | after.keys()
                                                       if before.get(path) != after.get(path))
    complete = complete and differences is not None
    report = {
        "observationComplete": complete,
        "canceled": canceled,
        "filesystemEvents": {key: events[key] for key in CATEGORIES},
        "finalDifferences": None if differences is None else {key: differences[key] for key in CATEGORIES},
    }
    # IDE bookkeeping is reported separately, never mistaken for a source write.
    protected = set(CATEGORIES) - {"ideMetadata"}
    if any(events[key] or (differences is not None and differences[key]) for key in protected):
        report["status"] = "mutation-observed"
    elif not complete:
        report["status"] = "incomplete"
    else:
        report["status"] = "no-protected-mutations-observed"
    return report


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("fixture", type=Path)
    parser.add_argument("--disposable-fixture", action="store_true", required=True,
                        help="Confirm this checkout contains only synthetic fixture data")
    args = parser.parse_args()
    try:
        def wait_for_review():
            print("Observation active. Run the approved host review, then press Enter. "
                  "Use Ctrl-C for a canceled observation.", file=sys.stderr, flush=True)
            input()

        report = observe(args.fixture, wait_for_review)
        print(json.dumps(report, indent=2))
    except (OSError, EOFError, ValueError):
        parser.exit(2, "Fixture observation incomplete\n")
    if report["status"] == "mutation-observed":
        return 1
    if not report["observationComplete"] or report["canceled"]:
        return 2
    return 0


if __name__ == "__main__":
    sys.exit(main())
