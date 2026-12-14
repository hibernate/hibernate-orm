package org.hibernate.bytecode.enhance.spi;

import org.hibernate.bytecode.enhance.VersionMismatchException;
import org.hibernate.bytecode.enhance.internal.EnhancementVersionCheck;

/// Entry point called by bytecode which Hibernate generates, to verify that
/// the class containing that bytecode was enhanced by the version of Hibernate
/// in use.
///
/// A class rewritten by client enhancement calls [#verify] from its static
/// initializer. Such a class is not part of the mapping model, so it cannot be
/// verified while a `SessionFactory` is built.
///
/// @apiNote The name and signature of [#verify] are compiled into enhanced
/// classes, including classes enhanced by earlier versions of Hibernate. They
/// must never change: a stale class has to be able to call this method in
/// order to be reported as stale.
///
/// @author Steve Ebersole
///
/// @since 8.1
public final class EnhancementVersionVerifier {
	/// The name of [#verify(String, String)], for use by the enhancer.
	public static final String VERIFY_METHOD_NAME = "verify";

	private EnhancementVersionVerifier() {
	}

	/// Verifies that a class was enhanced by the version of Hibernate in use.
	///
	/// @param className The name of the enhanced class
	/// @param enhancementVersion The version of Hibernate which enhanced the class
	///
	/// @throws VersionMismatchException if the versions differ
	public static void verify(String className, String enhancementVersion) {
		EnhancementVersionCheck.verify( className, enhancementVersion );
	}
}
