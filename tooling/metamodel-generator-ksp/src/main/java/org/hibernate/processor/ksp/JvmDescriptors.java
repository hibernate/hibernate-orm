package org.hibernate.processor.ksp;

import jakarta.annotation.Nullable;

import javax.lang.model.type.TypeKind;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Reads JVM type descriptors as produced by {@code Resolver.mapToJvmSignature()}.
 * <p>
 * The descriptor is the authority on whether a Kotlin {@code Int} ends up as {@code int}
 * or {@code java.lang.Integer} in the class file, which depends on nullability, generics,
 * overriding, and whether the declaration comes from Java.
 */
final class JvmDescriptors {

	private static final Map<Character, TypeKind> PRIMITIVES = Map.of(
			'Z', TypeKind.BOOLEAN,
			'B', TypeKind.BYTE,
			'C', TypeKind.CHAR,
			'S', TypeKind.SHORT,
			'I', TypeKind.INT,
			'J', TypeKind.LONG,
			'F', TypeKind.FLOAT,
			'D', TypeKind.DOUBLE,
			'V', TypeKind.VOID
	);

	record MethodDescriptor(List<String> parameterTypes, @Nullable String returnType) {

		static final MethodDescriptor UNKNOWN = new MethodDescriptor( List.of(), null );

		int parameterCount() {
			return parameterTypes.size();
		}

		@Nullable String parameterType(int index) {
			return index < parameterTypes.size() ? parameterTypes.get( index ) : null;
		}
	}

	private JvmDescriptors() {
	}

	static @Nullable TypeKind primitiveKind(String descriptor) {
		return descriptor.length() == 1 ? PRIMITIVES.get( descriptor.charAt( 0 ) ) : null;
	}

	static boolean isArray(String descriptor) {
		return descriptor.startsWith( "[" );
	}

	static String componentOf(String arrayDescriptor) {
		return arrayDescriptor.substring( 1 );
	}

	static MethodDescriptor parseMethod(@Nullable String signature) {
		if ( signature == null || !signature.startsWith( "(" ) ) {
			return MethodDescriptor.UNKNOWN;
		}
		final int closingParenthesis = signature.indexOf( ')' );
		final var parameterTypes = new ArrayList<String>();
		int position = 1;
		while ( position < closingParenthesis ) {
			final int end = endOfTypeDescriptor( signature, position );
			parameterTypes.add( signature.substring( position, end ) );
			position = end;
		}
		return new MethodDescriptor( List.copyOf( parameterTypes ), signature.substring( closingParenthesis + 1 ) );
	}

	private static int endOfTypeDescriptor(String signature, int start) {
		int position = start;
		while ( signature.charAt( position ) == '[' ) {
			position++;
		}
		return signature.charAt( position ) == 'L'
				? signature.indexOf( ';', position ) + 1
				: position + 1;
	}
}
