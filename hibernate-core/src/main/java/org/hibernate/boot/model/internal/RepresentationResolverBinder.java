package org.hibernate.boot.model.internal;

import org.hibernate.annotations.ManagedTypeRepresentationResolver;
import org.hibernate.boot.spi.MetadataBuildingContext;
import org.hibernate.models.spi.AnnotationTarget;
import org.hibernate.models.spi.ClassDetails;

import static org.hibernate.internal.util.StringHelper.isEmpty;
import static org.hibernate.internal.util.StringHelper.qualifier;

/**
 * Determines the {@link ManagedTypeRepresentationResolver} declared for a managed type. The closest
 * declaration wins: on the class, then on its package, then on its module. A type mapped without a class
 * (for example in {@code hbm.xml}) takes the package of its mapping document.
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
				: context.getMetadataCollector().getClassDetailsRegistry().findClassDetails( className );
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
			declared = declaredOn( classDetailsRegistry.findPackageDetails( packageName ) );
			if ( declared != null ) {
				return declared;
			}
		}
		final var javaClass = classDetails == null || isEmpty( className ) ? null : classDetails.toJavaClass();
		if ( javaClass != null && javaClass.getModule().isNamed() ) {
			return declaredOn( context.getBootstrapContext().getModelsContext().getModuleDetailsRegistry()
					.resolveModuleDetails( javaClass.getModule().getName() ) );
		}
		return null;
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
