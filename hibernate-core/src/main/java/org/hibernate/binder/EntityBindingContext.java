package org.hibernate.binder;

import java.lang.annotation.Annotation;
import java.util.function.Consumer;

import org.hibernate.AnnotationException;
import org.hibernate.Incubating;
import org.hibernate.boot.mapping.spi.CategorizedDomainModel;
import org.hibernate.boot.mapping.spi.EntityTypeMetadata;
import org.hibernate.mapping.PersistentClass;
import org.hibernate.temporal.TemporalTableStrategy;

/// Correlates a categorized entity type with the mutable boot mapping
/// materialized for it.
///
/// The categorized domain model and entity metadata are read-only source-side
/// inputs. The [PersistentClass] is the destination-side object a
/// [TypeBinder] may customize after its managed-type structure has been
/// materialized and before later resolution and finalization.
///
/// @since 9.0
/// @author Steve Ebersole
@Incubating(since = "9.0")
public interface EntityBindingContext {
	/// The complete, read-only categorized domain model for this bootstrap.
	CategorizedDomainModel getDomainModel();

	/// The categorized entity description corresponding to
	/// [#getPersistentClass()].
	EntityTypeMetadata getEntityType();

	/// The mutable entity mapping produced from [#getEntityType()].
	PersistentClass getPersistentClass();

	/// The effective temporal strategy, with AUTO and unsupported NATIVE resolved.
	/// Framework contexts provide this capability during the entity callback.
	default TemporalTableStrategy getTemporalTableStrategy() {
		throw new UnsupportedOperationException( "Temporal binding strategy is not available from this context" );
	}

	/// Registers work after collections, keys and temporal finalizers are complete,
	/// before entity constraint finalization. Registration is allowed only during
	/// the originating entity bind callback. Each registration runs once.
	///
	/// @throws NullPointerException if action is null
	/// @throws IllegalStateException if the originating callback has returned
	default void afterMappingBound(Consumer<EntityMappingFinalizationContext> action) {
		throw new UnsupportedOperationException( "Late entity binding is not available from this context" );
	}

	/// Reports that the given custom annotation is not supported on this entity.
	///
	/// A [TypeBinder] default method delegates here so that implementations only
	/// need to override their supported target kinds.
	///
	/// @param annotation the unsupported annotation instance
	///
	/// @throws AnnotationException always
	default void unsupportedAnnotationPlacement(Annotation annotation) {
		throw new AnnotationException(
				"Annotation '" + annotation + "' may not be applied to entity type '"
						+ getEntityType().getClassDetails().getName() + "'"
		);
	}
}
