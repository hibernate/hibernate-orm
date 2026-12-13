package org.hibernate.boot.mapping.internal.binders;

import java.lang.annotation.Annotation;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import org.hibernate.AnnotationException;
import org.hibernate.binder.EntityMappingFinalizationContext;
import org.hibernate.boot.mapping.internal.context.BindingState;
import org.hibernate.mapping.Collection;
import org.hibernate.mapping.PersistentClass;

/// Invokes scoped entity extension work at the completed-mapping boundary.
/// Registrations are drained before metadata can become factory-ready.
///
/// @author Steve Ebersole
public final class EntityMappingFinalization {
	private EntityMappingFinalization() {
	}

	public record Registration(
			PersistentClass entity,
			Annotation annotation,
			Consumer<EntityMappingFinalizationContext> action
	) {
	}

	public static void run(List<Registration> registrations, BindingState state) {
		final Map<PersistentClass, List<Collection>> collectionsByRoot = new IdentityHashMap<>();
		for ( var registration : registrations ) {
			collectionsByRoot.computeIfAbsent(
					registration.entity().getRootClass(),
					root -> state.getMetadataBuildingContext().getMetadataCollector().getCollectionBindings().stream()
							.filter( collection -> collection.getOwner().getRootClass() == root )
							.sorted( Comparator.comparing( Collection::getRole ) )
							.toList()
			);
		}
		for ( var registration : registrations ) {
			final var context = new Context(
					registration.entity(),
					collectionsByRoot.get( registration.entity().getRootClass() )
			);
			try {
				registration.action().accept( context );
			}
			catch (AnnotationException exception) {
				throw exception;
			}
			catch (Exception exception) {
				throw new AnnotationException(
						"Error processing '" + registration.annotation() + "' for entity '"
								+ registration.entity().getEntityName() + "' during afterMappingBound",
						exception
				);
			}
			finally {
				context.active = false;
			}
		}
	}

	private static final class Context implements EntityMappingFinalizationContext {
		private final PersistentClass entity;
		private final List<Collection> collections;
		private boolean active = true;

		private Context(PersistentClass entity, List<Collection> collections) {
			this.entity = entity;
			this.collections = collections;
		}

		@Override
		public PersistentClass getPersistentClass() {
			checkActive();
			return entity;
		}

		@Override
		public List<Collection> getHierarchyCollections() {
			checkActive();
			return collections;
		}

		private void checkActive() {
			if ( !active ) {
				throw new IllegalStateException( "Entity mapping finalization callback has returned" );
			}
		}
	}
}
