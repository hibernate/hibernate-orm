#!/usr/bin/env python3
"""Removes moved message methods from a former logger interface which is only partly consumed.

Usage, from the repository root:
    python3 design/working/logger-realignment/tools/prune.py rewrite-<group>.json <Interface>=<path> ...
"""
import json
import os
import re
import sys

TOOLS = 'design/working/logger-realignment/tools'


def main():
	entries = json.load(open(os.path.join(TOOLS, sys.argv[1])))
	for spec in sys.argv[2:]:
		iface, path = spec.split('=')
		lines = open(path).read().split('\n')
		removed = 0
		done = set()
		for e in entries:
			if e['iface'] != iface or (e['method'], e['params']) in done:
				continue
			done.add((e['method'], e['params']))
			found = [i for i, l in enumerate(lines) if re.match(r'\t(?:void|String) ' + re.escape(e['method']) + r'\s*\(', l)]
			if len(found) != 1:
				raise SystemExit('%s.%s: %d declarations' % (iface, e['method'], len(found)))
			first = last = found[0]
			while first > 0 and lines[first - 1].strip() != '' and not lines[first - 1].rstrip().endswith(('{', ';')):
				first -= 1
			while not re.sub(r'\s*//.*$', '', lines[last]).rstrip().endswith(';'):
				last += 1
			if last + 1 < len(lines) and lines[last + 1].strip() == '':
				last += 1
			del lines[first:last + 1]
			removed += 1
		open(path, 'w').write('\n'.join(lines))
		print('%s: removed %d' % (iface, removed))


if __name__ == '__main__':
	main()
