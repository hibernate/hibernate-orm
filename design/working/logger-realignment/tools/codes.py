#!/usr/bin/env python3
"""Lists tests and documents citing the former codes or logger types of one group.

Usage, from the repository root:
    python3 design/working/logger-realignment/tools/codes.py <group-config.py>
"""
import json
import os
import re
import subprocess
import sys

TOOLS = 'design/working/logger-realignment/tools'
sys.path.insert(0, TOOLS)
import gen  # noqa: E402


def main():
	config = {}
	exec(open(sys.argv[1]).read(), config)
	codes = {}
	for e in gen.read_catalog():
		if e['cat'] in config['CATEGORIES']:
			for code in re.findall(r'HHH\d+', e['note']):
				codes[code] = (codes[code] + ' or ' if code in codes else '') + '%s %s.%s' % (e['id'], e['cat'], e['method'])
	entries = json.load(open(os.path.join(TOOLS, 'rewrite-%s.json' % config['GROUP'])))
	consts = json.load(open(os.path.join(TOOLS, 'consts.json')))
	new_types = set(v['type'] for v in config['CATEGORIES'].values())
	names = set(e['iface'] for e in entries if e['iface'] not in ('CoreMessageLogger',) and e['iface'] not in new_types)
	for iface in list(names):
		names |= set(c for c in consts.get(iface, []) if len(c) > 8)
	# whole-word matching through -w; \b is not portable across git grep builds
	pattern = '(%s)' % '|'.join(sorted(codes) + sorted(names))
	out = subprocess.run(
		['git', 'grep', '-n', '-w', '-E', pattern, '--', '*/src/test/*', '*/src/intTest/*', '*.adoc', '*.properties', ':!design'],
		capture_output=True, text=True
	).stdout
	for line in out.split('\n'):
		if line:
			hits = [codes[c] for c in set(re.findall(r'HHH\d+', line)) if c in codes]
			print(line[:170], '=>', hits)


if __name__ == '__main__':
	main()
