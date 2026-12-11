package org.hibernate.orm.test.bytecode.enhance.collision;

import org.hibernate.bytecode.enhance.spi.EnhancementException;
import org.hibernate.bytecode.enhance.spi.PersistentFieldAccessorNames;
import org.hibernate.bytecode.internal.bytebuddy.ByteBuddyState;
import org.hibernate.bytecode.spi.ByteCodeHelper;
import org.hibernate.testing.bytecode.enhancement.EnhancementTestConfiguration;
import org.hibernate.testing.orm.junit.Jira;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.UncheckedIOException;

import static java.util.Objects.requireNonNull;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

/// The accessors generated for a persistent field are named after the class
/// declaring it, without its package. Enhancement fails, instead of generating
/// accessors which silently override each other, when a class and one of its
/// superclasses share a simple name and both declare the same enhanced field.
///
/// @author Steve Ebersole
public class AccessorNameCollisionTest {

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21416")
	void collidingAccessorNamesAreRejected() {
		assertThat( PersistentFieldAccessorNames.readerName( Item.class.getName(), "name" ) )
				.isEqualTo( PersistentFieldAccessorNames.readerName( Item.class.getSuperclass().getName(), "name" ) );
		final var exception = assertThrows( EnhancementException.class, () -> enhance( Item.class ) );
		assertThat( messages( exception ) )
				.contains( Item.class.getName() )
				.contains( Item.class.getSuperclass().getName() )
				.contains( "[name]" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21416")
	void distinctSimpleNamesAreEnhanced() {
		assertThat( enhance( Product.class ) ).isNotNull();
	}

	private static String messages(Throwable throwable) {
		final var messages = new StringBuilder();
		for ( var cause = throwable; cause != null; cause = cause.getCause() ) {
			messages.append( cause.getMessage() ).append( '\n' );
		}
		return messages.toString();
	}

	private static byte[] enhance(Class<?> type) {
		final var enhancer = EnhancementTestConfiguration.createEnhancer(
				new EnhancementTestConfiguration(),
				new ByteBuddyState()
		);
		final String classFileName = type.getName().replace( '.', '/' ) + ".class";
		try ( var classFileStream = requireNonNull( type.getClassLoader().getResourceAsStream( classFileName ) ) ) {
			return enhancer.enhance( type.getName(), ByteCodeHelper.readByteCode( classFileStream ) );
		}
		catch (IOException e) {
			throw new UncheckedIOException( e );
		}
	}
}
