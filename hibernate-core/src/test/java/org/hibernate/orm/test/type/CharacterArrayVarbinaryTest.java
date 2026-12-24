/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.orm.test.type;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.dialect.H2Dialect;
import org.hibernate.type.SqlTypes;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

@JiraKey("HHH-16087")
@RequiresDialect(H2Dialect.class)
@DomainModel(annotatedClasses = CharacterArrayVarbinaryTest.Sample.class)
@SessionFactory
class CharacterArrayVarbinaryTest {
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
