# Configuration of the 6xxxxx group for gen.py.
GROUP = '6'
ROOTS = ('flush', 'dirtychecking', 'mutation')
EVENT = 'org.hibernate.event.internal'
ACTION = 'org.hibernate.action.internal'
QUEUE = 'org.hibernate.action.queue.internal'
CATEGORIES = {
	'flush': dict(pkg=EVENT, type='FlushLogging', const='FLUSH_LOGGER',
		desc='Flush processing, covering entity and collection flushing and the action queue'),
	'flush.collection': dict(pkg=EVENT, type='FlushCollectionLogging', const='FLUSH_COLLECTION_LOGGER',
		desc='Collection state found during a flush, such as dereferenced, unreferenced and updated collections'),
	'flush.entity': dict(pkg=EVENT, type='FlushEntityLogging', const='FLUSH_ENTITY_LOGGER',
		desc='Entity state found during a flush and the decision to update an entity'),
	'flush.queue': dict(pkg=ACTION, type='ActionQueueLogging', const='ACTION_QUEUE_LOGGER',
		desc='Queueing and execution of entity and collection actions, common to both action queue implementations'),
	'flush.queue.legacy': dict(pkg=ACTION, type='LegacyActionQueueLogging', const='LEGACY_ACTION_QUEUE_LOGGER',
		desc='The legacy action queue'),
	'flush.queue.legacy.dependencies': dict(pkg=ACTION, type='LegacyActionQueueDependenciesLogging',
		const='LEGACY_ACTION_QUEUE_DEPENDENCIES_LOGGER',
		desc='Inserts held back by the legacy action queue until the transient entities they depend on are resolved'),
	'flush.queue.graph': dict(pkg=QUEUE, type='GraphActionQueueLogging', const='GRAPH_ACTION_QUEUE_LOGGER',
		desc='The graph-based action queue'),
	'flush.queue.graph.decomposition': dict(pkg=QUEUE + '.decompose', type='DecompositionLogging', const='DECOMPOSITION_LOGGER',
		desc='Decomposition of actions into planned operations by the graph-based action queue'),
	'flush.queue.graph.dependencies': dict(pkg=QUEUE + '.decompose', type='GraphDependenciesLogging',
		const='GRAPH_DEPENDENCIES_LOGGER',
		desc='Inserts deferred by the graph-based action queue until their dependencies are resolved'),
	'flush.queue.graph.ordering': dict(pkg=QUEUE, type='GraphOrderingLogging', const='GRAPH_ORDERING_LOGGER',
		desc='Ordering of planned operations by the graph-based action queue'),
	'dirtychecking': dict(pkg=EVENT, type='DirtyCheckingLogging', const='DIRTY_CHECKING_LOGGER',
		desc='Detection of dirty entity state, including the properties found dirty'),
	'mutation': dict(pkg='org.hibernate.sql.model.internal', type='MutationLogging', const='MUTATION_LOGGER',
		desc='Execution of entity and collection mutations, including batching decisions and affected row counts'),
	'mutation.collection': dict(pkg='org.hibernate.persister.collection.mutation', type='CollectionMutationLogging',
		const='COLLECTION_MUTATION_LOGGER',
		desc='Insertion, update and removal of collection rows'),
}
PARAMS = {
	('flush.collection', 'forcingCollectionInitialization'): [('String role', [])],
	('flush.queue.graph.decomposition', 'decomposingResolvedInsert'): [('String entityName', [])],
	('flush.queue.graph.dependencies', 'deferringInsertWithUnresolvedDependencies'): [('String entityName', [])],
	('mutation.collection', 'collectionRowUpdateCompleted'): [('String rolePath, Object key', [])],
}
