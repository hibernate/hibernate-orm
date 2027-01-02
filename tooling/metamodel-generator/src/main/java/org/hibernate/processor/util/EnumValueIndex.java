package org.hibernate.processor.util;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

import javax.lang.model.element.ElementKind;
import javax.lang.model.element.TypeElement;

/**
 * Shared resource and lookup keys for the processor's enum-value index.
 */
public final class EnumValueIndex {
	public static final String RESOURCE_PACKAGE = "entity.enumindex";

	private EnumValueIndex() {
	}

	public static String resourceName(String key) {
		// Lower-case hex distinguishes differently cased keys even on a case-insensitive filesystem.
		// A fixed-size digest also avoids making a qualified lookup key too long for a filename.
		try {
			final var digest = MessageDigest.getInstance( "SHA-256" );
			return HexFormat.of().formatHex( digest.digest( key.getBytes( StandardCharsets.UTF_8 ) ) );
		}
		catch (NoSuchAlgorithmException e) {
			throw new AssertionError( e );
		}
	}

	/**
	 * A legacy resource may have been looked up under the wrong spelling on a case-insensitive filesystem.
	 */
	public static boolean matchesLegacyKey(TypeElement enumType, String key) {
		if ( enumType.getKind() != ElementKind.ENUM ) {
			return false;
		}
		final var constant = key.substring( key.lastIndexOf( '.' ) + 1 );
		if ( enumType.getEnclosedElements().stream().noneMatch(
				element -> element.getKind() == ElementKind.ENUM_CONSTANT
						&& element.getSimpleName().contentEquals( constant )
		) ) {
			return false;
		}
		if ( constant.equals( key ) ) {
			return true;
		}
		final var qualified = enumType.getQualifiedName().toString();
		final var simple = enumType.getSimpleName().toString();
		// Match the exact qualified forms recorded by Context.addEnumValue().
		final var prefix = key.substring( 0, key.lastIndexOf( '.' ) );
		if ( prefix.equals( qualified ) || prefix.equals( simple ) ) {
			return true;
		}
		return enumType.getEnclosingElement() instanceof TypeElement outer
				&& ( prefix.equals( outer.getSimpleName() + "." + simple )
						|| prefix.equals( outer.getSimpleName() + "$" + simple )
						|| prefix.equals( outer.getQualifiedName() + "$" + simple ) );
	}
}
