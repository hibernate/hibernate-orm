#!/usr/bin/env python3
"""Generates typed logger interfaces and grouping holders from the ledger catalog.

Usage, from the repository root:
    python3 design/working/logger-realignment/tools/gen.py <group-config.py> [--write]

The group config defines CATEGORIES (category -> dict(pkg, type, const, desc, module)),
PARAMS (overrides keyed by (category, method) -> list of (params, extra imports)) and
optionally SKIP_SRC (source declarations which must not be mapped) and EXCLUDE
(catalog events, as (category, method), which are declared by hand elsewhere).
TEMPLATES maps (category, method) to (Java expression, static imports) for a message
whose text is built from constants; the catalog shows the resolved text.
Without --write it only reports. It also writes rewrite-<group>.json, the map from
former (interface, method, params) to the new constant and method, for rewrite.py.
"""
import json
import os
import re
import sys

ROOT = os.getcwd()
TOOLS = os.path.join(ROOT, 'design/working/logger-realignment/tools')
LEDGER = os.path.join(ROOT, 'design/working/logger-realignment/ledger.adoc')
LEVEL_ORDER = ['DEBUG', 'ERROR', 'INFO', 'TRACE', 'WARN']


def split_row(text):
	return [c.strip() for c in re.split(r'(?<!\\)\|', text)[1:]]


def read_catalog():
	lines = open(LEDGER).read().split('\n')
	start = next(i for i, l in enumerate(lines) if l.startswith('[[contract-events]]'))
	rows = []
	current = None
	for line in lines[start:]:
		if line.startswith('|`'):
			if current is not None:
				rows.append(current)
			current = line
		elif current is not None and line.startswith('overload ('):
			current += '\n' + line
		elif line.startswith('|===') or line.startswith('[['):
			if current is not None:
				rows.append(current)
			current = None
	events = []
	for row in rows:
		cells = split_row(row)
		if len(cells) != 7:
			raise SystemExit('unexpected row: ' + row[:120])
		template_lines = cells[4].split('\n')
		overloads = []
		for extra in template_lines[1:]:
			m = re.match(r'overload \((.*?)\): (".*")$', extra.strip())
			if not m:
				raise SystemExit('bad overload line: ' + extra)
			overloads.append((m.group(1), m.group(2)))
		events.append({
			'cat': cells[0].strip('`'),
			'method': cells[1].strip('`'),
			'level': cells[2],
			'id': cells[3],
			'template': template_lines[0].strip().replace('\\|', '|'),
			'overloads': overloads,
			'note': cells[6],
		})
	return events


def read_blocks():
	lines = open(LEDGER).read().split('\n')
	start = next(i for i, l in enumerate(lines) if l.startswith('[[contract-blocks]]'))
	end = next(i for i, l in enumerate(lines) if l.startswith('[[contract-events]]'))
	blocks = {}
	for line in lines[start:end]:
		if line.startswith('|`'):
			cells = split_row(line)
			blocks[cells[0].strip('`')] = (cells[1], cells[2])
	return blocks


SOURCES = os.path.join(TOOLS, 'sources.json')
SOURCE_CACHE = json.load(open(SOURCES)) if os.path.exists(SOURCES) else {}


def source_imports(module, iface):
	# The first lookup of a former interface is remembered in sources.json, since
	# generation may replace or remove the file its imports are read from.
	key = module + ':' + iface
	if key not in SOURCE_CACHE:
		SOURCE_CACHE[key] = [{}, None, None]
		for base, _dirs, files in os.walk(os.path.join(ROOT, module, 'src/main/java')):
			if iface + '.java' in files:
				text = open(os.path.join(base, iface + '.java')).read()
				found = dict((m.group(2), m.group(1)) for m in re.finditer(r'^import ((?:[\w]+\.)+(\w+));', text, re.M))
				pkg = re.search(r'^package ([\w.]+);', text, re.M).group(1)
				SOURCE_CACHE[key] = [found, pkg, os.path.relpath(base, ROOT)]
				break
		json.dump(SOURCE_CACHE, open(SOURCES, 'w'), indent=1, sort_keys=True)
	found, pkg, base = SOURCE_CACHE[key]
	return found, pkg, os.path.join(ROOT, base) if base else None


def imports_for(params, src, target_pkg):
	needed = set()
	if '@Cause' in params:
		needed.add('org.jboss.logging.annotations.Cause')
	if not src:
		return needed
	known, src_pkg, src_dir = source_imports(src['module'], src['iface'])
	for token in set(re.findall(r'\b[A-Z]\w*', params)):
		if token in known:
			if known[token].rsplit('.', 1)[0] != target_pkg:
				needed.add(known[token])
		elif src_pkg and src_pkg != target_pkg and os.path.exists(os.path.join(src_dir, token + '.java')):
			needed.add(src_pkg + '.' + token)
	return needed


def message(level, msg_id, template, name, params):
	head = '\t@LogMessage(level = %s)\n' % level
	one = '\t@Message(id = %s, value = %s)\n' % (msg_id, template)
	if len(one.expandtabs(4)) > 120:
		one = '\t@Message(\n\t\t\tid = %s,\n\t\t\tvalue = %s\n\t)\n' % (msg_id, template)
	return head + one + '\tvoid %s(%s);\n' % (name, params)


def main():
	config_path = sys.argv[1]
	write = '--write' in sys.argv
	config = {}
	exec(open(config_path).read(), config)
	categories = config['CATEGORIES']
	param_overrides = config.get('PARAMS', {})
	skip_src = config.get('SKIP_SRC', set())
	template_overrides = config.get('TEMPLATES', {})
	# events which joined.json still records under the category of an earlier draft
	moved = config.get('MOVED', {})
	group = config['GROUP']

	exclude = config.get('EXCLUDE', set())
	catalog = [e for e in read_catalog() if e['cat'] in categories and (e['cat'], e['method']) not in exclude]
	blocks = read_blocks()
	joined = dict(((e['cat'], e['method']), e) for e in json.load(open(os.path.join(TOOLS, 'joined.json'))))
	rewrite = []
	problems = []
	for e in catalog:
		for src in joined.get(moved.get((e['cat'], e['method']), (e['cat'], e['method'])), {}).get('src', []):
			source_imports(src['module'], src['iface'])

	for cat, info in categories.items():
		block, direct = blocks[cat]
		events = [e for e in catalog if e['cat'] == cat]
		holder = direct == '-'
		if holder and events:
			problems.append('holder %s has events' % cat)
		imports = set([
			'org.hibernate.Internal',
			'org.hibernate.internal.log.MessageIdBlock',
			'org.hibernate.internal.log.SubSystemLogging',
		])
		if info['pkg'] == 'org.hibernate.internal.log':
			imports -= set(['org.hibernate.internal.log.MessageIdBlock', 'org.hibernate.internal.log.SubSystemLogging'])
		# imports the former declaration can no longer supply once it has been removed
		imports |= set(info.get('imports', ()))
		static_imports = set()
		body = []
		for e in events:
			key = (cat, e['method'])
			srcs = [s for s in joined.get(moved.get(key, key), {}).get('src', []) if (s['iface'], s['method']) not in skip_src]
			variants = []
			if key in param_overrides:
				for index, (params, extra) in enumerate(param_overrides[key]):
					same = [x for x in srcs if x['params'] == params]
					variants.append((params, set(extra) | imports_for(params, None, info['pkg']), same[0] if same else srcs[index] if index < len(srcs) else None))
			elif not srcs:
				problems.append('no parameters known for %s.%s' % key)
				continue
			else:
				for s in srcs:
					variants.append((s['params'], imports_for(s['params'], s, info['pkg']), s))
			templates = [e['template']] + [t for _p, t in e['overloads']]
			if key in template_overrides:
				# the catalog shows the resolved text; the declaration keeps the setting-name constants
				expression, extra_static = template_overrides[key]
				templates = [expression]
				static_imports |= set(extra_static)
			if len(variants) != len(templates):
				problems.append('%s.%s: %d parameter lists for %d templates' % (cat, e['method'], len(variants), len(templates)))
			numeric = e['id'] != 'NONE'
			static_imports.add('org.jboss.logging.Logger.Level.' + e['level'])
			if not numeric:
				static_imports.add('org.jboss.logging.annotations.Message.NONE')
			for index, (params, extra, src) in enumerate(variants):
				template = templates[min(index, len(templates) - 1)]
				if not numeric:
					msg_id = 'NONE'
				elif index == 0:
					msg_id = e['id']
				else:
					msg_id = 'INHERIT'
					static_imports.add('org.jboss.logging.annotations.Message.INHERIT')
				placeholders = len(re.findall(r'%(?:\d+\$)?[sd]', e['template'] if key in template_overrides else template))
				plain = len([p for p in params.split(',') if p.strip() and '@Cause' not in p])
				if '%1$' not in template and placeholders != plain:
					problems.append('%s.%s: %d placeholders, %d arguments (%s)' % (cat, e['method'], placeholders, plain, params))
				imports |= extra
				body.append(message(e['level'], msg_id, template, e['method'], params))
				if src:
					mapped = [src]
					if len(variants) == 1:
						# several former declarations merged into the one declared here
						mapped = srcs
					for one in mapped:
						rewrite.append({
							'iface': one['iface'], 'method': one['method'], 'params': one['params'],
							'const': info['const'], 'type': info['pkg'] + '.' + info['type'],
							'newMethod': e['method'], 'newParams': params, 'note': e['note'],
						})

		annotations = []
		lines = []
		if holder and info.get('const'):
			imports.add('org.jboss.logging.Logger')
		if not holder:
			imports |= set([
				'java.lang.invoke.MethodHandles', 'java.util.Locale',
				'org.jboss.logging.BasicLogger', 'org.jboss.logging.Logger',
				'org.jboss.logging.annotations.MessageLogger', 'org.jboss.logging.annotations.ValidIdRange',
			])
			if body:
				imports |= set(['org.jboss.logging.annotations.LogMessage', 'org.jboss.logging.annotations.Message'])
			annotations.append('@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)')
		bmin, bmax = block.split('-')
		if not info.get('noBlock'):
			annotations.append('@MessageIdBlock(min = %s, max = %s)' % (bmin, bmax))
		else:
			imports.discard('org.hibernate.internal.log.MessageIdBlock')
		if not holder:
			dmin, dmax = info.get('direct', direct).split('-')
			annotations.append('@ValidIdRange(min = %s, max = %s)' % (dmin, dmax))
		annotations.append('@SubSystemLogging(\n\t\tname = %s.NAME,\n\t\tdescription = "%s"\n)' % (info['type'], info['desc']))
		annotations.append('@Internal')

		ordered = sorted(i for i in imports if i.startswith('org.hibernate')) \
				+ ['']+ sorted(i for i in imports if i.startswith('org.jboss')) \
				+ [''] + sorted(i for i in imports if not i.startswith('org.'))
		lines.append('package %s;\n' % info['pkg'])
		block_text = '\n'.join('import %s;' % i if i else '' for i in ordered)
		lines.append(re.sub(r'\n{3,}', '\n\n', block_text).strip() + '\n')
		if static_imports:
			lines.append('\n'.join('import static %s;' % i for i in sorted(static_imports)) + '\n')
		doc = info.get('doc', info['desc'] + '.')
		lines.append('/// %s\n///\n/// @since 9.0\n///\n/// @author Steve Ebersole' % doc)
		lines.append('\n'.join(annotations))
		if holder:
			plain = ''
			if info.get('const'):
				# a grouping node with plain calls declares a plain logger for them
				plain = '\n\tLogger %s = Logger.getLogger( NAME );\n' % info['const']
			lines[-1] += '\npublic interface %s {\n\tString NAME = SubSystemLogging.BASE + ".%s";\n%s}\n' % (info['type'], cat, plain)
		else:
			decl = 'public interface %s extends BasicLogger {\n' % info['type']
			# a category outside the base keeps its literal name
			decl += '\tString NAME = %s;\n\n' % info.get('name', 'SubSystemLogging.BASE + ".%s"' % cat)
			decl += '\t%s %s = Logger.getMessageLogger(\n\t\t\tMethodHandles.lookup(),\n\t\t\t%s.class,\n\t\t\tNAME,\n\t\t\tLocale.ROOT\n\t);\n' % (
				info['type'], info['const'], info['type'])
			if body:
				decl += '\n' + '\n'.join(body)
			decl += '}\n'
			lines[-1] += '\n' + decl
		text = '\n'.join(lines)
		path = os.path.join(ROOT, info.get('module', 'hibernate-core'), 'src/main/java', info['pkg'].replace('.', '/'), info['type'] + '.java')
		if write:
			os.makedirs(os.path.dirname(path), exist_ok=True)
			open(path, 'w').write(text)
		print('%-34s %-3d methods %s' % (cat, len(body), os.path.relpath(path, ROOT)))

	json.dump(rewrite, open(os.path.join(TOOLS, 'rewrite-%s.json' % group), 'w'), indent=1)
	missing = set(e['cat'] for e in read_catalog() if e['cat'].split('.')[0] in config.get('ROOTS', ())) - set(categories)
	if missing:
		problems.append('catalog categories without configuration: %s' % sorted(missing))
	print('%d problems' % len(problems))
	for p in problems:
		print('  ' + p)


if __name__ == '__main__':
	main()
