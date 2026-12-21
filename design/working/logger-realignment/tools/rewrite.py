#!/usr/bin/env python3
"""Rewrites typed logger calls from the former declarations to the realigned ones.

Usage, from the repository root:
    python3 design/working/logger-realignment/tools/rewrite.py rewrite-<group>.json [--write]

Only typed calls are rewritten. Plain calls and enabled checks on a former constant
are left for manual routing; the compiler finds them once the former interface is gone.
A former interface only partly consumed by its group may live on as Legacy<Interface>.
"""
import json
import os
import re
import subprocess
import sys

TOOLS = 'design/working/logger-realignment/tools'


def main():
	entries = json.load(open(os.path.join(TOOLS, sys.argv[1])))
	write = '--write' in sys.argv
	consts = json.load(open(os.path.join(TOOLS, 'consts.json')))
	files = subprocess.run(['git', 'ls-files', '*.java'], capture_output=True, text=True).stdout.split()
	files = [f for f in files if not f.startswith('design/') and '/src/' in f]
	by_method = {}
	for e in entries:
		by_method.setdefault((e['iface'], e['method']), []).append(e)
	ambiguous = [k for k, v in by_method.items() if len(set((x['const'], x['newMethod']) for x in v)) > 1]
	total = 0
	touched = 0
	for path in files:
		text = open(path).read()
		original = text
		needed = set()
		for (iface, method), targets in by_method.items():
			if (iface, method) in ambiguous or path.endswith('/' + iface + '.java') or path.endswith('/Legacy' + iface + '.java'):
				continue
			target = targets[0]
			for const in consts.get(iface, []):
				if const not in text:
					continue
				pattern = re.compile(r'(?<![\w.])(?:(?:Legacy)?%s\s*\.\s*)?%s(\s*\.\s*)%s(\s*\()' % (iface, const, re.escape(method)))
				text, count = pattern.subn(lambda m: target['const'] + m.group(1) + target['newMethod'] + m.group(2), text)
				if count:
					total += count
					needed.add((target['type'], target['const'], iface, const))
		if not needed:
			continue
		touched += 1
		package = re.search(r'^package ([\w.]+);', text, re.M).group(1)
		for new_type, new_const, iface, old_const in sorted(needed):
			new_import = 'import static %s.%s;' % (new_type, new_const)
			old_import = re.compile(r'^import static [\w.]+\.(?:Legacy)?%s\.%s;\n' % (iface, old_const), re.M)
			body = re.sub(r'^import .*$', '', text, flags=re.M)
			old_used = re.search(r'(?<![\w.])(?:(?:Legacy)?%s\s*\.\s*)?%s\b' % (iface, old_const), body) if old_const != new_const else None
			if not old_used:
				text = old_import.sub('', text)
			if new_import in text:
				continue
			statics = list(re.finditer(r'^import static .*;\n', text, re.M))
			imports = list(re.finditer(r'^import .*;\n', text, re.M))
			if statics:
				at = statics[-1].end()
				text = text[:at] + new_import + '\n' + text[at:]
			elif imports:
				at = imports[-1].end()
				text = text[:at] + '\n' + new_import + '\n' + text[at:]
			else:
				at = re.search(r'^package .*;\n', text, re.M).end()
				text = text[:at] + '\n' + new_import + '\n' + text[at:]
		if write:
			open(path, 'w').write(text)
	print('%d calls rewritten in %d files%s' % (total, touched, '' if write else ' (dry run)'))
	for k in ambiguous:
		print('ambiguous, route by hand: %s.%s' % k)


if __name__ == '__main__':
	main()
