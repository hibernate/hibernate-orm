package org.hibernate.orm.test.mapping.type.java;

import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.type.descriptor.java.EnumJavaType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@JiraKey("HHH-21405")
class EnumJavaTypeTest {
	@Test
	void wrapsNull() {
		final var javaType = new EnumJavaType<>( Status.class );

		assertThat( javaType.wrap( null, null ) ).isNull();
	}

	@Test
	void convertsNullOrdinals() {
		final var javaType = new EnumJavaType<>( Status.class );

		assertThat( javaType.fromByte( null ) ).isNull();
		assertThat( javaType.fromShort( null ) ).isNull();
		assertThat( javaType.fromInteger( null ) ).isNull();
		assertThat( javaType.fromLong( null ) ).isNull();
		assertThat( javaType.fromOrdinal( null ) ).isNull();
	}

	@Test
	void wrapsOtherNumbersThroughLongConversion() {
		final var javaType = new EnumJavaType<>( Status.class );

		assertThat( javaType.wrap( 4_294_967_296d, null ) ).isSameAs( Status.ACTIVE );
	}

	@ParameterizedTest
	@ValueSource(classes = { Enum.class, String.class })
	@SuppressWarnings({ "rawtypes", "unchecked" })
	void reportsMissingConstantsWhenReadingAnOrdinal(Class<?> javaClass) {
		final var javaType = new EnumJavaType<>( (Class) javaClass );

		assertThatThrownBy( () -> javaType.fromInteger( 0 ) )
				.isInstanceOf( IllegalStateException.class )
				.hasMessage( "Given Java class has no enum constants: %s", javaClass.getName() );
	}

	@ParameterizedTest
	@ValueSource(ints = { -1, 2 })
	void reportsInvalidOrdinal(int ordinal) {
		final var javaType = new EnumJavaType<>( Status.class );

		assertThatThrownBy( () -> javaType.wrap( ordinal, null ) )
				.isInstanceOf( IndexOutOfBoundsException.class )
				.hasMessage( "Invalid ordinal %s for enum %s (2 constants)", ordinal, Status.class.getName() );
	}

	private enum Status {
		ACTIVE,
		INACTIVE
	}
}
