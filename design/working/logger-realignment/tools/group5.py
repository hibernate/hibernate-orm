# Configuration of the 5xxxxx group for gen.py.
GROUP = '5'
ROOTS = ('session', 'lifecycle', 'event', 'cascade', 'collection', 'proxy')
CORE = 'org.hibernate.internal'
EVENT = 'org.hibernate.event.internal'
COLL = 'org.hibernate.collection.internal'
CATEGORIES = {
	'session': dict(pkg=CORE, type='SessionLogging', const='SESSION_LOGGER',
		desc='Opening and closing sessions and stateless sessions, and session creation options'),
	'session.context': dict(pkg='org.hibernate.engine.internal', type='PersistenceContextLogging', const='PERSISTENCE_CONTEXT_LOGGER',
		desc='State of the persistence context, such as entity and collection entries and its cleanup'),
	'session.current': dict(pkg='org.hibernate.context.internal', type='CurrentSessionLogging', const='CURRENT_SESSION_LOGGER',
		desc='Resolution and lifecycle of the contextual current session'),
	'session.flushmode': dict(pkg='org.hibernate.jpa.internal.util', type='FlushModeLogging', const='FLUSH_MODE_LOGGER',
		desc='Interpretation of flush mode settings and conversion between Hibernate and JPA flush modes'),
	'session.serialization': dict(pkg=CORE, type='SessionSerializationLogging', const='SESSION_SERIALIZATION_LOGGER',
		desc='Serialization and deserialization of a session and its persistence context'),
	'session.transaction': dict(pkg=CORE, type='SessionTransactionLogging', const='SESSION_TRANSACTION_LOGGER',
		desc='Transaction joining and completion callbacks as seen by the session'),
	'lifecycle': dict(pkg=EVENT, type='LifecycleLogging', const='LIFECYCLE_LOGGER',
		desc='Entity state transitions, covering persist, merge, refresh, evict and remove, and the transient-or-detached decision'),
	'lifecycle.persist': dict(pkg=EVENT, type='PersistLogging', const='PERSIST_LOGGER',
		desc='Persisting transient entities'),
	'lifecycle.merge': dict(pkg=EVENT, type='MergeLogging', const='MERGE_LOGGER',
		desc='Merging detached, transient and managed entity state'),
	'lifecycle.merge.copy': dict(pkg=EVENT, type='EntityCopyLogging', const='ENTITY_COPY_LOGGER',
		desc='Handling of multiple representations of the same entity during a merge'),
	'lifecycle.refresh': dict(pkg=EVENT, type='RefreshLogging', const='REFRESH_LOGGER',
		desc='Refreshing entity state from the database'),
	'lifecycle.evict': dict(pkg=EVENT, type='EvictLogging', const='EVICT_LOGGER',
		desc='Evicting entities and their collections from the session'),
	'lifecycle.remove': dict(pkg=EVENT, type='RemoveLogging', const='REMOVE_LOGGER',
		desc='Removing entities, including orphans and detached instances'),
	'event': dict(pkg=EVENT, type='EventLogging', const=None,
		desc='The event system, covering event listener registration'),
	'event.listener': dict(pkg='org.hibernate.event.service.internal', type='EventListenerRegistryLogging',
		const='EVENT_LISTENER_REGISTRY_LOGGER',
		desc='Registration of event listeners, including duplicates and post-commit listeners'),
	'cascade': dict(pkg='org.hibernate.cascade.internal', type='CascadeLogging', const='CASCADE_LOGGER',
		desc='Cascading of operations to associated entities and collections, including orphan removal'),
	'collection': dict(pkg=COLL, type='CollectionLogging', const=None,
		desc='Persistent collections, covering queued operations, session attachment and collection wrappers'),
	'collection.queued': dict(pkg=COLL, type='QueuedOperationLogging', const='QUEUED_OPERATION_LOGGER',
		desc='Operations queued against an uninitialized collection'),
	'collection.session': dict(pkg=COLL, type='CollectionSessionLogging', const='COLLECTION_SESSION_LOGGER',
		desc='Attachment of a persistent collection to a session and detachment from it'),
	'collection.wrapper': dict(pkg=COLL, type='CollectionWrapperLogging', const='COLLECTION_WRAPPER_LOGGER',
		desc='Creation and replacement of persistent collection wrappers'),
	'proxy': dict(pkg='org.hibernate.proxy', type='ProxyLogging', const='PROXY_LOGGER',
		desc='Creation, narrowing and initialization of entity proxies'),
}
PARAMS = {
	('session', 'sessionAlreadyClosed'): [('', [])],
	('lifecycle.refresh', 'refreshingEntityInStatelessSession'): [('String entityInfo', [])],
	('proxy', 'entityProxyFoundInSessionCache'): [('', [])],
	('proxy', 'ignoringNoProxyToHonorLaziness'): [('', [])],
	('proxy', 'narrowingProxy'): [('Class<?> concreteProxyClass', [])],
}
# the factory half of this former pair was realigned with the 2xxxxx group
SKIP_SRC = {('SessionFactoryLogging', 'alreadyClosed')}
MOVED = {
	('lifecycle', 'idUnsavedValue'): ('id', 'idUnsavedValue'),
	('lifecycle', 'idUnsavedValueStrategy'): ('id', 'idUnsavedValueStrategy'),
	('lifecycle', 'versionUnsavedValue'): ('versioning', 'versionUnsavedValue'),
	('lifecycle', 'versionUnsavedValueStrategy'): ('versioning', 'versionUnsavedValueStrategy'),
}
