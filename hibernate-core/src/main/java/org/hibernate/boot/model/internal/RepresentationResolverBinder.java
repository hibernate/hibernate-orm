package org.hibernate.boot.model.internal;

import org.hibernate.annotations.ManagedTypeRepresentationResolver;
import org.hibernate.boot.internal.DefaultRepresentationResolver;
import org.hibernate.boot.spi.MetadataBuildingContext;
import org.hibernate.models.ModelsException;
import org.hibernate.models.spi.AnnotationTarget;
import org.hibernate.models.spi.ClassDetails;
import org.hibernate.models.spi.ClassDetailsRegistry;

import static org.hibernate.internal.util.StringHelper.isEmpty;
import static org.hibernate.internal.util.StringHelper.qualifier;

/**
 * Determines the {@link ManagedTypeRepresentationResolver} declared for a managed type. The closest
 * declaration wins: on the class, then on its package, then on its module, and last the one at the root
 * of the type's {@code mapping.xml} document. A type mapped without a class (for example in
 * {@code hbm.xml}) takes the package of its mapping document.
 *
 * @since 8.1
 */
public final class RepresentationResolverBinder {
	private RepresentationResolverBinder() {
	}

	/**
	 * @param className the managed type's class, or {@code null} if it has none
	 * @param documentPackage the package of the mapping document, used when there is no class
	 *
	 * @return the declared resolver, or {@code null} for the bootstrap default
	 */
	public static Class<? extends org.hibernate.metamodel.spi.ManagedTypeRepresentationResolver> resolve(
			String className,
			String documentPackage,
			MetadataBuildingContext context) {
		final var classDetails = isEmpty( className )
				? null
				: classDetails( context.getMetadataCollector().getClassDetailsRegistry(), className );
		return resolve( classDetails, className, documentPackage, context );
	}

	/**
	 * @param classDetails the managed type's class details (possibly dynamic), or {@code null}
	 * @param className the managed type's class, or {@code null} if it has none
	 * @param documentPackage the package of the mapping document, used when there is no class
	 */
	public static Class<? extends org.hibernate.metamodel.spi.ManagedTypeRepresentationResolver> resolve(
			ClassDetails classDetails,
			String className,
			String documentPackage,
			MetadataBuildingContext context) {
		final var classDetailsRegistry = context.getMetadataCollector().getClassDetailsRegistry();
		var declared = declaredOn( classDetails );
		if ( declared != null ) {
			return declared;
		}
		final String packageName = isEmpty( className ) ? documentPackage : qualifier( className );
		if ( !isEmpty( packageName ) ) {
			declared = declaredOn( packageDetails( classDetailsRegistry, packageName ) );
			if ( declared != null ) {
				return declared;
			}
		}
		if ( classDetails != null && classDetails.isRealClass() ) {
			declared = declaredOn( classDetails.getModule() );
			if ( declared != null ) {
				return declared;
			}
		}
		return documentDefault( classDetails );
	}

	/**
	 * The {@code <managed-type-representation-resolver/>} at the root of the type's {@code mapping.xml}
	 * document, if any: the fallback when nothing closer is declared.
	 */
	private static Class<? extends org.hibernate.metamodel.spi.ManagedTypeRepresentationResolver> documentDefault(
			ClassDetails classDetails) {
		if ( classDetails == null ) {
			return null;
		}
		final var usage = classDetails.getDirectAnnotationUsage( DefaultRepresentationResolver.class );
		return usage == null ? null : usage.value();
	}

	/**
	 * The class details of a class that might not be registered yet, for example one mapped only in
	 * {@code hbm.xml}, or {@code null} if the name does not identify a class.
	 */
	private static ClassDetails classDetails(ClassDetailsRegistry registry, String className) {
		final var registered = registry.findClassDetails( className );
		if ( registered != null ) {
			return registered;
		}
		try {
			return registry.resolveClassDetails( className );
		}
		catch (ModelsException e) {
			return null;
		}
	}

	private static ClassDetails packageDetails(ClassDetailsRegistry registry, String packageName) {
		final var registered = registry.findPackageDetails( packageName );
		if ( registered != null ) {
			return registered;
		}
		try {
			return registry.resolvePackageDetails( packageName );
		}
		catch (ModelsException e) {
			return null;
		}
	}

	private static Class<? extends org.hibernate.metamodel.spi.ManagedTypeRepresentationResolver> declaredOn(
			AnnotationTarget target) {
		if ( target == null ) {
			return null;
		}
		final var usage = target.getDirectAnnotationUsage( ManagedTypeRepresentationResolver.class );
		return usage == null ? null : usage.value();
	}
}
