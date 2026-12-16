package org.hibernate.bytecode.enhance.internal.agent;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

import net.bytebuddy.jar.asm.AnnotationVisitor;
import net.bytebuddy.jar.asm.ClassReader;
import net.bytebuddy.jar.asm.ClassVisitor;
import net.bytebuddy.utility.OpenedClassReader;

/// Reads the few facts about a class file which decide whether the agent has
/// anything to do with it, without building a full description of the class.
///
/// @author Steve Ebersole
final class ManagedClassProbe {
	private static final byte[] ANNOTATION_PREFIX = "Ljakarta/persistence/".getBytes( StandardCharsets.US_ASCII );
	private static final byte[][] ANNOTATION_NAMES = {
			"Entity;".getBytes( StandardCharsets.US_ASCII ),
			"Embeddable;".getBytes( StandardCharsets.US_ASCII ),
			"MappedSuperclass;".getBytes( StandardCharsets.US_ASCII )
	};
	private static final byte[] ENHANCEMENT_INFO =
			"Lorg/hibernate/bytecode/enhance/spi/EnhancementInfo;".getBytes( StandardCharsets.US_ASCII );
	private static final Set<String> ANNOTATION_DESCRIPTORS = Set.of(
			"Ljakarta/persistence/Entity;",
			"Ljakarta/persistence/Embeddable;",
			"Ljakarta/persistence/MappedSuperclass;"
	);

	private ManagedClassProbe() {
	}

	/// Whether the class file mentions one of the annotations which mark a managed
	/// class. Costs one pass over the bytes and loads no further classes. A yes
	/// is not proof; see [#isAnnotatedManaged].
	static boolean mentionsManagedAnnotation(byte[] bytes) {
		final int last = bytes.length - ANNOTATION_PREFIX.length;
		for ( int i = 0; i <= last; i++ ) {
			if ( bytes[i] == ANNOTATION_PREFIX[0] && matchesAt( bytes, i, ANNOTATION_PREFIX ) ) {
				final int next = i + ANNOTATION_PREFIX.length;
				for ( var name : ANNOTATION_NAMES ) {
					if ( matchesAt( bytes, next, name ) ) {
						return true;
					}
				}
			}
		}
		return false;
	}

	/// Whether the class file mentions the annotation which enhancement leaves on a class.
	static boolean mentionsEnhancementInfo(byte[] bytes) {
		final int last = bytes.length - ENHANCEMENT_INFO.length;
		for ( int i = 0; i <= last; i++ ) {
			if ( bytes[i] == ENHANCEMENT_INFO[0] && matchesAt( bytes, i, ENHANCEMENT_INFO ) ) {
				return true;
			}
		}
		return false;
	}

	private static boolean matchesAt(byte[] bytes, int offset, byte[] expected) {
		if ( offset + expected.length > bytes.length ) {
			return false;
		}
		for ( int i = 0; i < expected.length; i++ ) {
			if ( bytes[offset + i] != expected[i] ) {
				return false;
			}
		}
		return true;
	}

	/// Whether the class itself is annotated as an entity, embeddable or mapped superclass.
	static boolean isAnnotatedManaged(byte[] bytes) {
		if ( !mentionsManagedAnnotation( bytes ) ) {
			return false;
		}
		final boolean[] managed = new boolean[1];
		OpenedClassReader.of( bytes ).accept(
				new ClassVisitor( OpenedClassReader.ASM_API ) {
					@Override
					public AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
						if ( ANNOTATION_DESCRIPTORS.contains( descriptor ) ) {
							managed[0] = true;
						}
						return null;
					}
				},
				ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES
		);
		return managed[0];
	}

	/// The superclass of the class, in JVM internal form, or null.
	static String superclassOf(byte[] bytes) {
		return OpenedClassReader.of( bytes ).getSuperName();
	}

	/// The classes, other than the class itself, to whose fields the class refers,
	/// as internal names. These are the classes whose fields its code may access
	/// directly. Read from the constant pool alone, which costs far less than
	/// visiting the code of every method, and is done for every class considered.
	///
	/// @return the names; empty if there are none, or if the bytes are not
	///         understood, in which case nothing can be said about the class
	static Set<String> fieldOwnersAccessedBy(byte[] bytes) {
		try {
			return readFieldOwners( bytes );
		}
		catch (RuntimeException e) {
			return Set.of();
		}
	}

	private static Set<String> readFieldOwners(byte[] bytes) {
		final int count = u2( bytes, 8 );
		final int[] offsets = new int[count];
		int[] fieldReferences = new int[8];
		int fieldReferenceCount = 0;
		int position = 10;
		for ( int index = 1; index < count; index++ ) {
			offsets[index] = position;
			final int tag = bytes[position] & 0xFF;
			switch ( tag ) {
				// Utf8
				case 1 -> position += 3 + u2( bytes, position + 1 );
				// Integer, Float, NameAndType, Dynamic, InvokeDynamic
				case 3, 4, 12, 17, 18 -> position += 5;
				// Long and Double take two entries
				case 5, 6 -> {
					position += 9;
					index++;
				}
				// Class, String, MethodType, Module, Package
				case 7, 8, 16, 19, 20 -> position += 3;
				// Fieldref
				case 9 -> {
					if ( fieldReferenceCount == fieldReferences.length ) {
						fieldReferences = Arrays.copyOf( fieldReferences, fieldReferenceCount * 2 );
					}
					fieldReferences[fieldReferenceCount++] = position;
					position += 5;
				}
				// Methodref, InterfaceMethodref
				case 10, 11 -> position += 5;
				// MethodHandle
				case 15 -> position += 4;
				default -> {
					return Set.of();
				}
			}
		}
		if ( fieldReferenceCount == 0 ) {
			return Set.of();
		}
		// after the constant pool: access flags, then the index of this class
		final int self = u2( bytes, position + 2 );
		final var owners = new HashSet<String>();
		for ( int i = 0; i < fieldReferenceCount; i++ ) {
			final int owner = u2( bytes, fieldReferences[i] + 1 );
			if ( owner != self ) {
				final int name = offsets[u2( bytes, offsets[owner] + 1 )];
				owners.add( new String( bytes, name + 3, u2( bytes, name + 1 ), StandardCharsets.UTF_8 ) );
			}
		}
		return owners;
	}

	private static int u2(byte[] bytes, int offset) {
		return ( ( bytes[offset] & 0xFF ) << 8 ) | ( bytes[offset + 1] & 0xFF );
	}
}
