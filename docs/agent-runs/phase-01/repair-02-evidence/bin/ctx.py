#!/usr/bin/env python3
"""Read-only: print context windows around a literal needle in a large binary file.
Usage: ctx.py <file> <needle> [window] [max_hits]"""
import sys

path, needle = sys.argv[1], sys.argv[2].encode()
win = int(sys.argv[3]) if len(sys.argv) > 3 else 400
maxhits = int(sys.argv[4]) if len(sys.argv) > 4 else 6
data = open(path, "rb").read()
i = 0
hits = 0
while hits < maxhits:
    j = data.find(needle, i)
    if j < 0:
        break
    s = data[max(0, j - win): j + len(needle) + win]
    print("=== hit at %d" % j)
    print(s.decode("utf-8", "replace").replace("\n", "\\n"))
    hits += 1
    i = j + len(needle)
print("=== total hits shown: %d" % hits)
