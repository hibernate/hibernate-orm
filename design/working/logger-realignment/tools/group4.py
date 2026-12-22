# Configuration of the 4xxxxx group for gen.py.
GROUP = '4'
ROOTS = ('connections', 'dialect', 'jdbc', 'transaction', 'encryption')
CONN = 'org.hibernate.engine.jdbc.connections.internal'
JDBC = 'org.hibernate.engine.jdbc.internal'
RES = 'org.hibernate.resource.jdbc.internal'
JTA = 'org.hibernate.resource.transaction.backend.jta.internal'
CATEGORIES = {
	'connections': dict(pkg=CONN, type='ConnectionsLogging', const=None,
		desc='JDBC connections, covering connection access, connection providers and connection pools'),
	'connections.access': dict(pkg=CONN, type='ConnectionAccessLogging', const='CONNECTION_ACCESS_LOGGER',
		desc='Obtaining and releasing connections outside the session, such as isolated work and schema tooling'),
	'connections.provider': dict(pkg=CONN, type='ConnectionProviderLogging', const='CONNECTION_PROVIDER_LOGGER',
		desc='Selection, instantiation and configuration of the connection provider'),
	'connections.pooling': dict(pkg=CONN, type='ConnectionPoolLogging', const='CONNECTION_POOL_LOGGER',
		desc='Configuration, creation and cleanup of connection pools, common to every pool integration'),
	'connections.pooling.builtin': dict(pkg=CONN, type='BuiltInConnectionPoolLogging', const='BUILT_IN_CONNECTION_POOL_LOGGER',
		desc='Activity of the built-in connection pool, which is not intended for production use'),
	'connections.pooling.c3p0': dict(pkg='org.hibernate.c3p0.internal', type='C3P0Logging', const='C3P0_LOGGER',
		module='hibernate-c3p0',
		desc='Configuration of the c3p0 connection pool integration'),
	'dialect': dict(pkg='org.hibernate.dialect', type='DialectLogging', const='DIALECT_LOGGER', direct='410001-410099',
		desc='Dialect resolution and selection, and dialect-specific behavior'),
	'jdbc': dict(pkg=JDBC, type='JdbcLogging', const='JDBC_LOGGER',
		desc='JDBC coordination, covering batching, statements, LOBs, metadata, resources, errors and warnings'),
	'jdbc.batch': dict(pkg='org.hibernate.engine.jdbc.batch.internal', type='JdbcBatchLogging', const='JDBC_BATCH_LOGGER',
		desc='JDBC statement batching, including batch creation, additions, execution and release'),
	'jdbc.error': dict(pkg=JDBC, type='JdbcErrorLogging', const='JDBC_ERROR_LOGGER',
		desc='Error code and SQL state of each SQLException reported by the JDBC driver'),
	'jdbc.lob': dict(pkg=JDBC, type='JdbcLobLogging', const='JDBC_LOB_LOGGER',
		desc='LOB creation strategy and closing of LOB streams'),
	'jdbc.metadata': dict(pkg='org.hibernate.engine.jdbc.env.internal', type='JdbcMetadataLogging', const='JDBC_METADATA_LOGGER',
		desc='Access to JDBC database metadata, and the database and driver it reports'),
	'jdbc.resource': dict(pkg=RES, type='JdbcResourceLogging', const=None,
		desc='JDBC resources, covering the logical connection and the registry of statements, result sets and LOBs'),
	'jdbc.resource.connection': dict(pkg=RES, type='LogicalConnectionLogging', const='LOGICAL_CONNECTION_LOGGER',
		desc='Acquisition, release and closing of the JDBC connection held by a session'),
	'jdbc.resource.registry': dict(pkg=RES, type='ResourceRegistryLogging', const='RESOURCE_REGISTRY_LOGGER',
		desc='Registration and release of JDBC statements, result sets and LOBs'),
	'jdbc.statement': dict(pkg=JDBC, type='JdbcStatementLogging', const='JDBC_STATEMENT_LOGGER',
		desc='JDBC statement options, such as fetch size and query timeout'),
	'jdbc.warn': dict(pkg=JDBC, type='JdbcWarningLogging', const='JDBC_WARNING_LOGGER',
		desc='Error code and SQL state of each SQLWarning reported by the JDBC driver'),
	'transaction': dict(pkg='org.hibernate.engine.transaction.internal', type='TransactionLogging', const='TRANSACTION_LOGGER',
		desc='Transaction demarcation through the Hibernate Transaction, including rollback-only marking'),
	'transaction.jta': dict(pkg=JTA, type='JtaLogging', const='JTA_LOGGER',
		desc='JTA transaction joining, suspension and resumption'),
	'transaction.jta.manager': dict(pkg=JTA, type='JtaTransactionManagerLogging', const='JTA_TRANSACTION_MANAGER_LOGGER',
		desc='Transaction control through the JTA TransactionManager'),
	'transaction.jta.platform': dict(pkg='org.hibernate.engine.transaction.jta.platform.internal', type='JtaPlatformLogging',
		const='JTA_PLATFORM_LOGGER',
		desc='Selection of the JTA platform and access to its TransactionManager and UserTransaction'),
	'transaction.jta.synchronization': dict(pkg=JTA + '.synchronization', type='JtaSynchronizationLogging',
		const='JTA_SYNCHRONIZATION_LOGGER',
		desc='Registration of the JTA Synchronization and its completion callbacks'),
	'transaction.jta.user': dict(pkg=JTA, type='JtaUserTransactionLogging', const='JTA_USER_TRANSACTION_LOGGER',
		desc='Transaction control through the JTA UserTransaction'),
	'transaction.local': dict(pkg='org.hibernate.resource.transaction.backend.jdbc.internal', type='LocalTransactionLogging',
		const='LOCAL_TRANSACTION_LOGGER',
		desc='Resource-local transactions on the JDBC connection, including auto-commit handling'),
	'transaction.synchronization': dict(pkg='org.hibernate.resource.transaction.internal', type='SynchronizationLogging',
		const='SYNCHRONIZATION_LOGGER',
		desc='Registration and notification of local transaction synchronizations'),
	'encryption': dict(pkg='org.hibernate.dialect.encryption.internal', type='EncryptionLogging', const='ENCRYPTION_LOGGER',
		desc='Verification of database settings for encrypted attributes'),
}
PARAMS = {
	('connections.access', 'unableToReleaseIsolatedConnection'): [('@Cause Throwable ignored', [])],
	('connections.provider', 'unableToInstantiateConnectionProvider'): [('String strategy', [])],
	('jdbc.resource.connection', 'closingLogicalConnection'): [('', []), ('int hashCode', [])],
	('jdbc.resource.connection', 'logicalConnectionClosed'): [('', []), ('int hashCode', [])],
}
# declared by hand on the community dialect logger
EXCLUDE = {
	('dialect', 'legacyH2TemporaryTableCommit'),
}
# texts built from setting-name constants
TEMPLATES = {
	('connections.pooling', 'jdbcDriverClassNotSpecified'): (
		'"No JDBC Driver class was specified by property \'" + JAKARTA_JDBC_DRIVER + "\', \'" + JPA_JDBC_DRIVER + "\', or \'" + DRIVER + "\'"',
		['org.hibernate.cfg.JdbcSettings.JAKARTA_JDBC_DRIVER', 'org.hibernate.cfg.JdbcSettings.JPA_JDBC_DRIVER', 'org.hibernate.cfg.JdbcSettings.DRIVER'],
	),
	('jdbc.resource.connection', 'providerDisablesAutoCommitSettingEnabled'): (
		'"\'" + CONNECTION_PROVIDER_DISABLES_AUTOCOMMIT + "\' was enabled. This setting should only be enabled when JDBC Connections"\n'
		'\t\t\t\t\t+ " obtained by Hibernate from the ConnectionProvider have auto-commit disabled. Enabling this setting"\n'
		'\t\t\t\t\t+ " when connections have auto-commit enabled leads to execution of SQL operations outside of any"\n'
		'\t\t\t\t\t+ " JDBC transaction."',
		['org.hibernate.cfg.JdbcSettings.CONNECTION_PROVIDER_DISABLES_AUTOCOMMIT'],
	),
}
