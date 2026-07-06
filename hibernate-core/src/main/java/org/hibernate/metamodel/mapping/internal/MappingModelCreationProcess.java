package org.hibernate.metamodel.mapping.internal;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.hibernate.metamodel.mapping.ModelPart;
import org.hibernate.metamodel.mapping.NonTransientException;
import org.hibernate.metamodel.spi.RuntimeModelCreationContext;
import org.hibernate.persister.collection.CollectionPersister;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.persister.state.spi.AuxiliaryMappingCreationContext;
import org.hibernate.query.sqm.function.SqmFunctionRegistry;
import org.hibernate.type.CollectionType;
import org.hibernate.type.EntityType;

import static org.hibernate.metamodel.mapping.internal.MappingModelCreationLogging.MAPPING_MODEL_CREATION_MESSAGE_LOGGER;

/**
 * @author Steve Ebersole
 */
public class MappingModelCreationProcess implements AuxiliaryMappingCreationContext, FetchOptionsHelper.AssociationPersisterResolver {
	private final String EOL = System.lineSeparator();

	/**
	 * Triggers creation of the mapping model
	 */
	public static void process(
			Map<String, EntityPersister> entityPersisterMap,
			Map<String, CollectionPersister> collectionPersisterMap,
			RuntimeModelCreationContext creationContext) {
		final var process = new MappingModelCreationProcess(
				entityPersisterMap,
				collectionPersisterMap,
				creationContext
		);
		process.execute();
	}

	private final Map<String, EntityPersister> entityPersisterMap;
	private final Map<String, CollectionPersister> collectionPersisterMap;
	private final RuntimeModelCreationContext creationContext;

	@Nullable private String currentlyProcessingRole;
	@Nullable private List<PostInitCallbackEntry> postInitCallbacks;

	private MappingModelCreationProcess(
			Map<String, EntityPersister> entityPersisterMap,
			Map<String, CollectionPersister> collectionPersisterMap,
			RuntimeModelCreationContext creationContext) {
		this.entityPersisterMap = entityPersisterMap;
		this.collectionPersisterMap = collectionPersisterMap;
		this.creationContext = creationContext;
	}

	@Override
	@Nonnull
	public RuntimeModelCreationContext getCreationContext() {
		return creationContext;
	}

	@Override
	@Nullable
	public EntityPersister getEntityPersister(@Nonnull String name) {
		return entityPersisterMap.get( name );
	}

	public CollectionPersister getCollectionPersister(String role) {
		return collectionPersisterMap.get( role );
	}

	@Override
	public EntityPersister resolveEntityPersister(EntityType entityType) {
		return getEntityPersister( entityType.getAssociatedEntityName() );
	}

	@Override
	public CollectionPersister resolveCollectionPersister(CollectionType collectionType) {
		return getCollectionPersister( collectionType.getRole() );
	}

	public SqmFunctionRegistry getSqmFunctionRegistry() {
		return creationContext.getFunctionRegistry();
	}

	/**
	 * Instance-level trigger for {@link #process}
	 */
	private void execute() {
		for ( var entityPersister : entityPersisterMap.values() ) {
			if ( entityPersister instanceof InFlightEntityMappingType inFlightEntityMappingType ) {
				inFlightEntityMappingType.linkWithSuperType( this );
			}
		}

		for ( var entityPersister : entityPersisterMap.values() ) {
			currentlyProcessingRole = entityPersister.getEntityName();
			if ( entityPersister instanceof InFlightEntityMappingType inFlightEntityMappingType ) {
				inFlightEntityMappingType.prepareMappingModel( this );
			}
		}

		for ( var entry : collectionPersisterMap.entrySet() ) {
			if ( entry.getValue() instanceof InFlightCollectionMapping inFlightCollectionMapping ) {
				inFlightCollectionMapping.prepareMappingModel( this,
						creationContext.getBootModel()
								.getCollectionBinding( entry.getKey() ) );
			}
		}

		executePostInitCallbacks();
	}

	private void executePostInitCallbacks() {
//		MAPPING_MODEL_CREATION_MESSAGE_LOGGER.tracef( "Starting post-init callbacks" );

		final Map<PostInitCallbackEntry, Exception> exceptions = new HashMap<>();
		while ( postInitCallbacks != null && !postInitCallbacks.isEmpty() ) {
			// Callbacks registered during this pass must wait until the next pass.
			final int callbackCount = postInitCallbacks.size();
			int remaining = 0;
			for ( int i = 0; i < callbackCount; i++ ) {
				final var callbackEntry = postInitCallbacks.get( i );
				try {
					if ( callbackEntry.process() ) {
						exceptions.remove( callbackEntry );
						continue;
					}
				}
				catch (Exception e) {
					if ( e instanceof NonTransientException ) {
						MAPPING_MODEL_CREATION_MESSAGE_LOGGER.debugf(
								"Mapping-model creation encountered non-transient error: %s",
								e
						);
						throw e;
					}
					exceptions.put( callbackEntry, e );

					final String format = "Mapping-model creation encountered (possibly) transient error: %s";
					if ( MAPPING_MODEL_CREATION_MESSAGE_LOGGER.isTraceEnabled() ) {
						MAPPING_MODEL_CREATION_MESSAGE_LOGGER.tracef( e, format, e );
					}
					else {
						MAPPING_MODEL_CREATION_MESSAGE_LOGGER.debugf( format, e );
					}
				}
				postInitCallbacks.set( remaining++, callbackEntry );
			}
			// Compact once, preserving retries ahead of callbacks appended during the pass.
			postInitCallbacks.subList( remaining, callbackCount ).clear();

			if ( remaining == callbackCount ) {
				// none of the remaining callbacks could complete fully, this is an error
				final var illegalStateException =
						new IllegalStateException( errorMessage( postInitCallbacks ) );
				for ( var entry : exceptions.entrySet() ) {
					illegalStateException.addSuppressed( entry.getValue() );
				}
				throw illegalStateException;
			}
		}
	}

	@Nonnull
	private static String errorMessage(List<PostInitCallbackEntry> postInitCallbacks) {
		final var message
				= new StringBuilder( "PostInitCallback queue could not be processed..." );
		final String EOL = System.lineSeparator();
		for ( var callbackEntry : postInitCallbacks ) {
			message.append( EOL )
					.append( "        - " )
					.append( callbackEntry );
		}
		message.append( EOL );
		return message.toString();
	}

	public <T extends ModelPart> T processSubPart(
			String localName,
			SubPartMappingProducer<T> subPartMappingProducer) {
		assert currentlyProcessingRole != null;
		final String initialRole = currentlyProcessingRole;
		currentlyProcessingRole = currentlyProcessingRole + '#' + localName;
		try {
			return subPartMappingProducer.produceSubMapping( currentlyProcessingRole, this );
		}
		finally {
			currentlyProcessingRole = initialRole;
		}
	}

	@Override
	public void registerInitializationCallback(@Nonnull String description, @Nonnull InitializationCallback callback) {
		if ( postInitCallbacks == null ) {
			postInitCallbacks = new ArrayList<>();
		}
		postInitCallbacks.add( new PostInitCallbackEntry( description, callback ) );
	}

	public void registerForeignKeyPostInitCallbacks(String description, PostInitCallback callback) {
		registerInitializationCallback( description, callback );
	}

//	private final Map<NavigableRole,ForeignKeyDescriptor> keyDescriptorMap = new HashMap<>();
//	private final Map<NavigableRole,List<Consumer<ForeignKeyDescriptor>>> keyDescriptorWaitingConsumerMap = new HashMap<>();

//	public void withForeignKey(ModelPart keyOwner, Consumer<ForeignKeyDescriptor> consumer) {
//		withForeignKey( keyOwner.getNavigableRole(), consumer );
//	}
//
//	private void withForeignKey(NavigableRole navigableRole, Consumer<ForeignKeyDescriptor> consumer) {
//		final var keyDescriptor = keyDescriptorMap.get( navigableRole );
//		if ( keyDescriptor != null ) {
//			consumer.accept( keyDescriptor );
//		}
//		else {
//			final var existingConsumers = keyDescriptorWaitingConsumerMap.get( navigableRole );
//			final List<Consumer<ForeignKeyDescriptor>> consumers;
//			if ( existingConsumers != null ) {
//				consumers = existingConsumers;
//			}
//			else {
//				consumers = new ArrayList<>();
//				keyDescriptorWaitingConsumerMap.put( navigableRole, consumers );
//			}
//			consumers.add( consumer );
//		}
//	}

//	public void registerForeignKey(ModelPart keyOwner, ForeignKeyDescriptor keyDescriptor) {
//		final var navigableRole = keyOwner.getNavigableRole();
//		keyDescriptorMap.put( navigableRole, keyDescriptor );
//		final var waitingConsumers = keyDescriptorWaitingConsumerMap.remove( navigableRole );
//		if ( waitingConsumers != null ) {
//			for ( int i = 0; i < waitingConsumers.size(); i++ ) {
//				waitingConsumers.get( i ).accept( keyDescriptor );
//			}
//		}
//	}

	@FunctionalInterface
	public interface PostInitCallback extends InitializationCallback {
	}

	/**
	 * Explicitly defined to better control (for now) the args
	 */
	@FunctionalInterface
	public interface SubPartMappingProducer<T> {
		T produceSubMapping(String role, MappingModelCreationProcess creationProcess);
	}

	private record PostInitCallbackEntry(String description, InitializationCallback callback) {
		private boolean process() {
	//		MAPPING_MODEL_CREATION_MESSAGE_LOGGER.tracef(
	//				"Starting PostInitCallbackEntry : %s",
	//				description
	//		);
			return callback.process();
		}

		@Override
		public String toString() {
			return "PostInitCallbackEntry - " + description;
		}
	}
}
