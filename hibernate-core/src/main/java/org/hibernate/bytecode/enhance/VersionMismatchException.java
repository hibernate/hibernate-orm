package org.hibernate.bytecode.enhance;

import java.util.List;
import java.util.Locale;

import org.hibernate.bytecode.enhance.spi.EnhancementException;

import net.bytebuddy.description.type.TypeDescription;

/**
 * Indicates that the version of Hibernate used to enhance
 * a class is different from the version being used at runtime.
 *
 * @author Steve Ebersole
 */
public class VersionMismatchException extends EnhancementException {
	private final String typeName;
	private final String enhancementVersion;
	private final String runtimeVersion;

	public VersionMismatchException(
			TypeDescription typeDescription,
			String enhancementVersion,
			String runtimeVersion) {
		this( typeDescription.getName(), enhancementVersion, runtimeVersion );
	}

	/**
	 * @param typeName The name of the enhanced class
	 * @param enhancementVersion The version of Hibernate which enhanced the class
	 * @param runtimeVersion The version of Hibernate in use
	 *
	 * @since 8.0
	 */
	public VersionMismatchException(
			String typeName,
			String enhancementVersion,
			String runtimeVersion) {
		this(
				String.format(
						Locale.ROOT,
						"Mismatch between Hibernate version used for bytecode enhancement (%s) and runtime (%s) for `%s`;"
								+ " enhance the class again using the runtime version of Hibernate",
						enhancementVersion,
						runtimeVersion,
						typeName
				),
				typeName,
				enhancementVersion,
				runtimeVersion
		);
	}

	private VersionMismatchException(
			String message,
			String typeName,
			String enhancementVersion,
			String runtimeVersion) {
		super( message );
		this.typeName = typeName;
		this.enhancementVersion = enhancementVersion;
		this.runtimeVersion = runtimeVersion;
	}

	/**
	 * Combines the mismatches found for several classes into a single exception.
	 *
	 * The result describes the first mismatch. Its message names every class,
	 * and the remaining mismatches are attached as suppressed exceptions, in
	 * the order given.
	 *
	 * @param mismatches The mismatches found; must not be empty
	 *
	 * @since 8.0
	 */
	public static VersionMismatchException combine(List<VersionMismatchException> mismatches) {
		final var first = mismatches.get( 0 );
		if ( mismatches.size() == 1 ) {
			return first;
		}
		final var types = new StringBuilder();
		for ( var mismatch : mismatches ) {
			if ( !types.isEmpty() ) {
				types.append( ", " );
			}
			types.append( '`' ).append( mismatch.getTypeName() ).append( "` (" )
					.append( mismatch.getEnhancementVersion() ).append( ')' );
		}
		final var combined = new VersionMismatchException(
				String.format(
						Locale.ROOT,
						"Mismatch between Hibernate version used for bytecode enhancement and runtime (%s) for %s;"
								+ " enhance the classes again using the runtime version of Hibernate",
						first.getRuntimeVersion(),
						types
				),
				first.getTypeName(),
				first.getEnhancementVersion(),
				first.getRuntimeVersion()
		);
		for ( var mismatch : mismatches.subList( 1, mismatches.size() ) ) {
			combined.addSuppressed( mismatch );
		}
		return combined;
	}

	public String getTypeName() {
		return typeName;
	}

	public String getEnhancementVersion() {
		return enhancementVersion;
	}

	public String getRuntimeVersion() {
		return runtimeVersion;
	}
}
