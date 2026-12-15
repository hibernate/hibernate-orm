package org.hibernate.bytecode.enhance.internal;

import java.util.Collection;
import java.util.SortedSet;
import java.util.TreeSet;

import org.hibernate.MappingException;
import org.hibernate.bytecode.enhance.InconsistentEnhancementException;
import org.hibernate.bytecode.enhance.spi.EnhancementInfo;
import org.hibernate.mapping.MappedSuperclass;
import org.hibernate.mapping.PersistentClass;

/// Verifies that the entities of a boot model which share a hierarchy were
/// enhanced with dirty tracking consistently.
///
/// An entity enhanced with dirty tracking in a hierarchy with an entity
/// which is not, or beneath a mapped superclass which declares persistent
/// attributes and is not enhanced, is refused. Changes made through the
/// other class are not tracked, and are not written.
///
/// An embedded value whose class does not track its own changes is not
/// refused: the persister compares such an attribute with the loaded state.
///
/// Whether a class is enhanced, and how, is read from its [EnhancementInfo].
///
/// @author Steve Ebersole
public final class EnhancementCapabilityCheck {
	private EnhancementCapabilityCheck() {
	}

	/// Verifies the given entity bindings, together with their mapped superclasses.
	///
	/// @throws InconsistentEnhancementException if any mixture which does not
	/// work is found. The exception describes every one found.
	public static void verify(Collection<PersistentClass> entityBindings) {
		final var violations = new TreeSet<String>();
		for ( var entityBinding : entityBindings ) {
			final var entityClass = mappedClassOf( entityBinding );
			if ( entityClass != null ) {
				verifyHierarchy( entityBinding, entityClass, violations );
			}
		}
		if ( !violations.isEmpty() ) {
			final var message = new StringBuilder( "Classes of the mapping model were enhanced inconsistently:" );
			for ( var violation : violations ) {
				message.append( "\n\t- " ).append( violation );
			}
			message.append( "\nEnhance all classes of the model again, using the same options" );
			throw new InconsistentEnhancementException( message.toString() );
		}
	}

	private static void verifyHierarchy(PersistentClass entityBinding, Class<?> entityClass, SortedSet<String> violations) {
		final boolean tracked = isTracked( entityClass );

		// agreement with the nearest entity superclass implies agreement with all of them
		for ( var superBinding = entityBinding.getSuperclass();
				superBinding != null;
				superBinding = superBinding.getSuperclass() ) {
			final var superClass = mappedClassOf( superBinding );
			if ( superClass != null ) {
				if ( tracked != isTracked( superClass ) ) {
					final var lacking = tracked ? superClass : entityClass;
					final var other = tracked ? entityClass : superClass;
					violations.add(
							"'" + lacking.getName() + "' " + describe( lacking )
									+ ", but '" + other.getName() + "', an entity of the same hierarchy, "
									+ describe( other )
					);
				}
				break;
			}
		}

		if ( tracked ) {
			for ( var mappedSuperclass = entityBinding.getSuperMappedSuperclass();
					mappedSuperclass != null;
					mappedSuperclass = mappedSuperclass.getSuperMappedSuperclass() ) {
				final var superClass = mappedSuperclass.getMappedClass();
				if ( superClass != null && !isEnhanced( superClass ) && declaresPersistentState( mappedSuperclass ) ) {
					violations.add(
							"'" + superClass.getName() + "' " + describe( superClass )
									+ ", but '" + entityClass.getName() + "', an entity which extends it, "
									+ describe( entityClass )
					);
				}
			}
		}
	}

	/// The class of an entity, or `null` if it has none or the class cannot be
	/// loaded. A class which cannot be loaded is not in use, enhanced or not;
	/// tooling builds a model from mappings alone, without the classes.
	private static Class<?> mappedClassOf(PersistentClass entityBinding) {
		try {
			return entityBinding.getMappedClass();
		}
		catch (MappingException e) {
			return null;
		}
	}

	/// Whether the mapped superclass itself declares any persistent attribute.
	/// One which declares none holds nothing whose changes could go untracked,
	/// and the enhancer declines some such classes.
	private static boolean declaresPersistentState(MappedSuperclass mappedSuperclass) {
		return !mappedSuperclass.getDeclaredProperties().isEmpty()
			|| mappedSuperclass.getDeclaredIdentifierProperty() != null
			|| mappedSuperclass.getDeclaredIdentifierMapper() != null
			|| mappedSuperclass.getDeclaredVersion() != null;
	}

	private static boolean isEnhanced(Class<?> clazz) {
		return clazz.getDeclaredAnnotation( EnhancementInfo.class ) != null;
	}

	private static boolean isTracked(Class<?> clazz) {
		final var info = clazz.getDeclaredAnnotation( EnhancementInfo.class );
		return info != null && info.includesDirtyChecking();
	}

	private static String describe(Class<?> clazz) {
		final var info = clazz.getDeclaredAnnotation( EnhancementInfo.class );
		if ( info == null ) {
			return "is not enhanced";
		}
		return info.includesDirtyChecking()
				? "is enhanced with dirty tracking"
				: "is enhanced without dirty tracking";
	}
}
