#!/usr/bin/env python3
"""Routes the plain calls and enabled checks of one logger constant in given files to another.

Usage, from the repository root:
    python3 design/working/logger-realignment/tools/plain.py OLD_CONST new.pkg.Type.NEW_CONST <file> ...

Only plain calls (trace, debug, info, warn, error and their f and v forms) and enabled
checks are moved. Typed calls on the old constant are left alone.
"""
import re
import sys


def main():
	old = sys.argv[1]
	new_type, new = sys.argv[2].rsplit('.', 1)
	pattern = re.compile(
		r'(?<![\w.])(?:\w+\s*\.\s*)?%s(\s*\.\s*(?:(?:trace|debug|info|warn|error)[fv]?|is(?:Trace|Debug|Info)Enabled|isEnabled|log[fv]?)\s*\()' % old
	)
	for path in sys.argv[3:]:
		text = open(path).read()
		text, count = pattern.subn(lambda m: new + m.group(1), text)
		if not count:
			print('%s: nothing to move' % path)
			continue
		new_import = 'import static %s.%s;' % (new_type, new)
		if new_import not in text:
			statics = list(re.finditer(r'^import static .*;\n', text, re.M))
			imports = list(re.finditer(r'^import .*;\n', text, re.M))
			if statics:
				at = statics[-1].end()
				text = text[:at] + new_import + '\n' + text[at:]
			else:
				at = imports[-1].end()
				text = text[:at] + '\n' + new_import + '\n' + text[at:]
		open(path, 'w').write(text)
		print('%s: moved %d' % (path, count))


if __name__ == '__main__':
	main()
