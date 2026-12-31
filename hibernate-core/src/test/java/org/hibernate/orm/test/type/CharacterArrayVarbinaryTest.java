package org.hibernate.orm.test.type;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;

import org.hibernate.HibernateException;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.dialect.H2Dialect;
import org.hibernate.type.SqlTypes;
import org.hibernate.type.descriptor.java.PrimitiveCharacterArrayJavaType;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

@JiraKey("HHH-16087")
@RequiresDialect(H2Dialect.class)
@DomainModel(annotatedClasses = CharacterArrayVarbinaryTest.Sample.class)
@SessionFactory
class CharacterArrayVarbinaryTest {
	@Test
	void binaryRepresentation() {
		final var javaType = PrimitiveCharacterArrayJavaType.INSTANCE;
		final char[] chars = { 'A', 0, 0x00e9, 0xd83d, 0xde00, 0xd800 };
		final byte[] bytes = { 0, 0x41, 0, 0, 0, (byte) 0xe9, (byte) 0xd8, 0x3d, (byte) 0xde, 0, (byte) 0xd8, 0 };
		assertArrayEquals( bytes, javaType.unwrap( chars, byte[].class, null ) );
		assertArrayEquals( chars, javaType.wrap( bytes, null ) );
		assertThrows( HibernateException.class, () -> javaType.wrap( new byte[] { 1 }, null ) );
		assertNull( javaType.coerceOrNull( new byte[] { 1 } ) );
	}

	@Test
	void binaryRoundTrip(SessionFactoryScope scope) {
		final char[] original = { 'A', 0, 0x00e9, 0xd83d, 0xde00, 0xd800 };
		scope.inTransaction( session -> session.persist( new Sample( 1, original, null ) ) );
		scope.inTransaction( session -> assertArrayEquals( original, session.find( Sample.class, 1 ).binaryChars ) );
	}

	@Test
	void emptyBinaryRoundTrip(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.persist( new Sample( 2, new char[0], null ) ) );
		scope.inTransaction( session -> assertArrayEquals( new char[0], session.find( Sample.class, 2 ).binaryChars ) );
	}

	@Test
	void ordinaryCharacterMappingAndNullBinary(SessionFactoryScope scope) {
		final char[] original = { 'A', 0x00e9 };
		scope.inTransaction( session -> session.persist( new Sample( 3, null, original ) ) );
		scope.inTransaction( session -> {
			final Sample sample = session.find( Sample.class, 3 );
			assertNull( sample.binaryChars );
			assertArrayEquals( original, sample.textChars );
		} );
	}

	@Entity(name = "CharacterArraySample")
	static class Sample {
		@Id
		private Integer id;

		@Column(length = 64)
		@JdbcTypeCode(SqlTypes.VARBINARY)
		private char[] binaryChars;

		private char[] textChars;

		Sample() {
		}

		Sample(Integer id, char[] binaryChars, char[] textChars) {
			this.id = id;
			this.binaryChars = binaryChars;
			this.textChars = textChars;
		}
	}
}
