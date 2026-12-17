package org.hibernate.boot.mapping.internal.binders;

import java.util.Comparator;

import org.hibernate.AnnotationException;
import org.hibernate.annotations.Temporal;
import org.hibernate.boot.spi.MetadataBuildingContext;
import org.hibernate.models.spi.AnnotationTarget;
import org.hibernate.models.spi.ClassDetails;
import org.hibernate.models.spi.ModelsContext;

import jakarta.persistence.MappedSuperclass;
import jakarta.annotation.Nullable;

/// Resolves entity temporal declarations without implicitly temporalizing collections.
/// Meta-annotations are considered one level deep at each declaration source.
///
/// @author Steve Ebersole
final class TemporalAnnotationHelper {
	private TemporalAnnotationHelper() {
	}

	static Temporal resolve(ClassDetails entity, MetadataBuildingContext context) {
		final var models = context.getModelsContext();
		final var local = declared( entity, models, entity.getName() );
		if ( local != null ) {
			return local;
		}
		for ( var parent = entity.getSuperClass(); parent != null; parent = parent.getSuperClass() ) {
			if ( parent.hasAnnotationUsage( MappedSuperclass.class, models ) ) {
				final var inherited = declared( parent, models, entity.getName() );
				if ( inherited != null ) {
					return inherited;
				}
			}
		}
		return entity.getName().indexOf( '.' ) < 0
				? null
				: declared( entity.getPackage(), models, entity.getName() );
	}

	private static Temporal declared(@Nullable AnnotationTarget target, ModelsContext models, String role) {
		if ( target == null ) {
			return null;
		}
		final var direct = target.getDirectAnnotationUsage( Temporal.class );
		if ( direct != null ) {
			return direct;
		}
		Temporal selected = null;
		String source = null;
		for ( var annotation : target.getDirectAnnotationUsages().stream()
				.sorted( Comparator.comparing( usage -> usage.annotationType().getName() ) ).toList() ) {
			final var annotationType = models.getClassDetailsRegistry().resolveClassDetails( annotation.annotationType().getName() );
			final var candidate = annotationType.getDirectAnnotationUsage( Temporal.class );
			if ( candidate != null ) {
				if ( selected != null && !( selected.rowStart().equals( candidate.rowStart() )
						&& selected.rowEnd().equals( candidate.rowEnd() )
						&& selected.secondPrecision() == candidate.secondPrecision() ) ) {
					throw new AnnotationException( "Conflicting @Temporal meta-annotations on entity '" + role
							+ "' from '" + source + "' and '" + annotation.annotationType().getName() + "'" );
				}
				selected = candidate;
				source = annotation.annotationType().getName();
			}
		}
		return selected;
	}
}
