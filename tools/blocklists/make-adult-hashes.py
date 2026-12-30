#!/usr/bin/env python3
"""Rebuild android/app/src/main/assets/blocklists/adult.hashes.

The asset is the sorted first eight bytes (big-endian int64) of each
domain's SHA-256 — hashes only, no readable sites ship in the app.
It is merged from the public lists named in the in-app notices
(android/app/src/main/assets/notices.txt):

  - HaGeZi dns-blocklists NSFW (GPL-3.0)
    https://github.com/hagezi/dns-blocklists
  - ShadowWhisperer BlockLists Adult (Unlicense)
    https://github.com/ShadowWhisperer/BlockLists
  - StevenBlack hosts porn alternates (MIT / CC BY 4.0 sources)
    https://github.com/StevenBlack/hosts

Usage: download the three lists (hosts or plain-domain format), then

    python3 tools/blocklists/make-adult-hashes.py list1 list2 list3

Domains are normalised exactly as the app checks them: lower case, no
trailing dot, "www." kept when the list kept it.
"""
import hashlib
import os
import struct
import sys


def domains(path):
    with open(path, encoding="utf-8", errors="ignore") as fh:
        for line in fh:
            line = line.split("#", 1)[0].strip().lower()
            if not line:
                continue
            parts = line.split()
            host = parts[-1].rstrip(".")
            if "." in host and all(c.isalnum() or c in "-." for c in host):
                yield host


def main():
    if len(sys.argv) < 2:
        sys.exit(__doc__)
    found = set()
    for path in sys.argv[1:]:
        found.update(domains(path))
    prefixes = sorted(
        struct.unpack(">q", hashlib.sha256(d.encode("utf-8")).digest()[:8])[0]
        for d in found
    )
    here = os.path.dirname(os.path.abspath(__file__))
    out = os.path.normpath(os.path.join(
        here, "..", "..", "android", "app", "src", "main", "assets",
        "blocklists", "adult.hashes"))
    os.makedirs(os.path.dirname(out), exist_ok=True)
    with open(out, "wb") as fh:
        for v in prefixes:
            fh.write(struct.pack(">q", v))
    print(f"{len(found)} domains -> {out} ({os.path.getsize(out)} bytes)")


if __name__ == "__main__":
    main()
