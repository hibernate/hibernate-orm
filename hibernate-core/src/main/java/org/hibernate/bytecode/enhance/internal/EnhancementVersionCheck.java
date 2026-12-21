package org.hibernate.bytecode.enhance.internal;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;

import org.hibernate.Version;
import org.hibernate.bytecode.enhance.VersionMismatchException;
import org.hibernate.bytecode.enhance.spi.EnhancementInfo;

import static org.hibernate.bytecode.enhance.internal.BytecodeEnhancementLogging.ENHANCEMENT_LOGGER;


/// Verifies that an enhanced class was enhanced by the version of Hibernate in use.
///
/// The one comparison is shared by the enhancer, which applies it to classes it
/// finds already enhanced, and by bootstrap, which applies it to the classes of
/// the boot model.
///
/// @author Steve Ebersole
public final class EnhancementVersionCheck {
	/// A value of [EnhancementInfo#version()] which is accepted regardless
	/// of the version of Hibernate in use.
	public static final String IGNORE = "ignore";

	private EnhancementVersionCheck() {
	}

	/// Whether the given enhancement version is acceptable to the version of
	/// Hibernate in use.
	///
	/// @param className The name of the enhanced class, for logging
	/// @param enhancementVersion The version recorded in the class's [EnhancementInfo]
	public static boolean isAcceptable(String className, String enhancementVersion) {
		if ( IGNORE.equals( enhancementVersion ) ) {
			ENHANCEMENT_LOGGER.skippingReEnhancementVersionCheck( className );
			return true;
		}
		return Version.getVersionString().equals( enhancementVersion );
	}

	/// Verifies the enhancement version of a single class.
	///
	/// @throws VersionMismatchException if the class was enhanced by another version of Hibernate
	public static void verify(String className, String enhancementVersion) {
		if ( !isAcceptable( className, enhancementVersion ) ) {
			throw new VersionMismatchException( className, enhancementVersion, Version.getVersionString() );
		}
	}

	/// Verifies the enhancement version of each of the given classes which
	/// declares [EnhancementInfo]. Classes which do not declare it are
	/// accepted.
	///
	/// @throws VersionMismatchException if any class was enhanced by another
	/// version of Hibernate. The exception describes the first such class in
	/// order of class name; the others are attached as suppressed exceptions.
	public static void verify(Collection<Class<?>> classes) {
		final var mismatches = new ArrayList<VersionMismatchException>();
		for ( var clazz : classes ) {
			final var info = clazz.getDeclaredAnnotation( EnhancementInfo.class );
			if ( info != null && !isAcceptable( clazz.getName(), info.version() ) ) {
				mismatches.add(
						new VersionMismatchException(
								clazz.getName(),
								info.version(),
								Version.getVersionString()
						)
				);
			}
		}
		if ( !mismatches.isEmpty() ) {
			mismatches.sort( Comparator.comparing( VersionMismatchException::getTypeName ) );
			throw VersionMismatchException.combine( mismatches );
		}
	}
}
