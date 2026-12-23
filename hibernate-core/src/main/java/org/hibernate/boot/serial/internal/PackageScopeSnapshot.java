package org.hibernate.boot.serial.internal;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import org.hibernate.models.internal.MissingPackageInfoDetails;
import org.hibernate.models.spi.ClassDetails;
import org.hibernate.models.spi.ModelsContext;
import org.hibernate.models.spi.MutableClassDetailsRegistry;

/// Package annotation scopes, including explicit absence of a package descriptor.
///
/// @author Steve Ebersole
final class PackageScopeSnapshot implements Serializable {
	private final List<ClassDetails> descriptors;
	private final Set<String> missingDescriptors;

	private PackageScopeSnapshot(List<ClassDetails> descriptors, Set<String> missingDescriptors) {
		this.descriptors = List.copyOf( descriptors );
		this.missingDescriptors = Set.copyOf( missingDescriptors );
	}

	static PackageScopeSnapshot capture(ModelsContext models) {
		final var classes = new ArrayList<ClassDetails>();
		models.getClassDetailsRegistry().forEachClassDetails( classes::add );
		final var descriptors = new LinkedHashMap<String, ClassDetails>();
		final var missing = new LinkedHashSet<String>();
		for ( var type : classes ) {
			final var className = type.getClassName();
			if ( !type.isRealClass() || className == null || className.indexOf( '.' ) < 0
					|| className.startsWith( "[" ) || className.endsWith( "[]" ) || className.endsWith( ".package-info" ) ) {
				continue;
			}
			final var descriptor = type.getPackage();
			if ( descriptor instanceof MissingPackageInfoDetails absent ) {
				missing.add( absent.packageName() );
			}
			else if ( descriptor != null ) {
				descriptors.putIfAbsent( descriptor.getName(), descriptor );
			}
		}
		return new PackageScopeSnapshot( new ArrayList<>( descriptors.values() ), missing );
	}

	void restore(ModelsContext models) {
		final var registry = models.getClassDetailsRegistry().as( MutableClassDetailsRegistry.class );
		for ( var name : missingDescriptors ) {
			final var descriptorName = name + ".package-info";
			final var existing = registry.findClassDetails( descriptorName );
			if ( existing != null && existing.isRealClass() ) {
				throw new IllegalStateException( "Conflicting archived package descriptor '" + descriptorName + "'" );
			}
			registry.addClassDetails( descriptorName, new MissingPackageInfoDetails( name, descriptorName ) );
		}
		for ( var descriptor : descriptors ) {
			if ( registry.findClassDetails( descriptor.getName() ) != descriptor ) {
				throw new IllegalStateException( "Noncanonical archived package descriptor '" + descriptor.getName() + "'" );
			}
		}
	}
}
