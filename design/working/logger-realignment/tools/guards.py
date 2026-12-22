#!/usr/bin/env python3
"""Moves an enabled check to the logger used by the call it guards.

Usage, from the repository root:
    python3 design/working/logger-realignment/tools/guards.py <group-config.py> [--write]

A check is moved only when the next logger call after it, within the window, is on a
logger of the configured group and the check is on a different logger outside that group.
Review the printed list; a block which logs to several loggers needs manual attention.
"""
import re
import subprocess
import sys

WINDOW = 6000


def main():
	config = {}
	exec(open(sys.argv[1]).read(), config)
	write = '--write' in sys.argv
	new = set(v['const'] for v in config['CATEGORIES'].values() if v['const'])
	guard = re.compile(r'\b([A-Z_]*(?:LOGGER|LOG|INSTANCE))(\s*\.\s*is(?:Trace|Debug|Info)Enabled\(\))')
	call = re.compile(r'\b([A-Z_]+_LOGGER)\s*\.\s*(?!is\w+Enabled)\w+\s*\(')
	files = subprocess.run(['git', 'ls-files', '*/src/main/java/*.java'], capture_output=True, text=True).stdout.split()
	for path in files:
		text = open(path).read()
		if not any(k in text for k in new):
			continue
		out = []
		pos = 0
		changed = 0
		for m in guard.finditer(text):
			n = call.search(text, m.end(), m.end() + WINDOW)
			out.append(text[pos:m.start()])
			if n and n.group(1) != m.group(1) and n.group(1) in new and m.group(1) not in new:
				out.append(n.group(1) + m.group(2))
				changed += 1
				print('%s:%d %s -> %s' % (path.split('org/hibernate/')[-1], text.count('\n', 0, m.start()) + 1, m.group(1), n.group(1)))
			else:
				out.append(m.group(0))
			pos = m.end()
		out.append(text[pos:])
		if changed and write:
			open(path, 'w').write(''.join(out))


if __name__ == '__main__':
	main()
