# Configuration of the 8xxxxx group for gen.py.
GROUP = '8'
ROOTS = ('schema', 'spatial', 'statistics', 'org', 'deprecation', 'incubating', 'assertion')
SCHEMA = 'org.hibernate.tool.schema.internal'
LOG = 'org.hibernate.internal.log'
STAT = 'org.hibernate.stat.internal'
CATEGORIES = {
	'schema': dict(pkg=SCHEMA, type='SchemaLogging', const='SCHEMA_LOGGER',
		desc='Schema management, covering export, update, validation, drop, database metadata and scripts'),
	'schema.export': dict(pkg=SCHEMA, type='SchemaExportLogging', const='SCHEMA_EXPORT_LOGGER',
		desc='Schema export through the legacy schema export tooling'),
	'schema.update': dict(pkg=SCHEMA, type='SchemaUpdateLogging', const='SCHEMA_UPDATE_LOGGER',
		desc='Schema migration, including the tooling which runs it'),
	'schema.validate': dict(pkg=SCHEMA, type='SchemaValidateLogging', const='SCHEMA_VALIDATE_LOGGER',
		desc='Schema validation, including the tooling which runs it'),
	'schema.drop': dict(pkg=SCHEMA, type='SchemaDropLogging', const='SCHEMA_DROP_LOGGER',
		desc='Schema drop, including the delayed drop performed when the session factory closes'),
	'schema.metadata': dict(pkg='org.hibernate.tool.schema.extract.internal', type='SchemaMetadataLogging',
		const='SCHEMA_METADATA_LOGGER',
		desc='Extraction of existing tables, columns, keys, indexes and sequences from the database'),
	'schema.script': dict(pkg=SCHEMA, type='SchemaScriptLogging', const='SCHEMA_SCRIPT_LOGGER',
		desc='Schema script sources and targets'),
	'spatial': dict(module='hibernate-spatial', pkg='org.hibernate.spatial', type='SpatialLogging', const='SPATIAL_LOGGER',
		desc='Hibernate Spatial, covering its activation and the contribution of spatial types and functions'),
	'statistics': dict(pkg=STAT, type='StatisticsLogging', const='STATISTICS_LOGGER',
		desc='Statistics collection and the summary of collected statistics'),
	'statistics.query': dict(pkg=STAT, type='QueryStatisticsLogging', const='QUERY_STATISTICS_LOGGER',
		desc='Execution of individual queries as seen by statistics'),
	'org.hibernate.session.metrics': dict(pkg='org.hibernate.engine.internal', type='SessionMetricsLogging',
		const='SESSION_METRICS_LOGGER', name='"org.hibernate.session.metrics"',
		desc='Metrics collected for a session and reported when it closes'),
	'deprecation': dict(pkg=LOG, type='DeprecationLogging', const='DEPRECATION_LOGGER',
		desc='Use of deprecated settings, mappings, hints and other features'),
	'incubating': dict(pkg=LOG, type='IncubationLogging', const='INCUBATION_LOGGER',
		desc='Use of incubating settings and features'),
	'assertion': dict(pkg=LOG, type='AssertionLogging', const='ASSERTION_LOGGER',
		desc='Assertion failures, which indicate a bug in Hibernate'),
}
PARAMS = {
	('schema.drop', 'delayedDropCommandFailureDetails'): [
		('@Cause CommandAcceptanceException e', ['org.hibernate.tool.schema.spi.CommandAcceptanceException'])
	],
	('schema.script', 'resolvingScriptSetting'): [('String role, String setting', [])],
	('deprecation', 'deprecatedHint'): [('String deprecatedHint', []), ('String deprecatedHint, String replacementHint', [])],
	('deprecation', 'deprecatedSetting'): [('String settingName', []), ('String oldSettingName, String newSettingName', [])],
	('deprecation', 'deprecatedSettingForRemoval'): [('String settingName', []), ('String settingName, String defaultValue', [])],
}
