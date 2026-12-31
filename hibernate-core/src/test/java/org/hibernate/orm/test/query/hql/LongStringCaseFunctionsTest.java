package org.hibernate.orm.test.query.hql;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;

import org.hibernate.Length;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.community.dialect.DerbyDialect;
import org.hibernate.dialect.H2Dialect;
import org.hibernate.dialect.OracleDialect;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.type.SqlTypes;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

@JiraKey( "HHH-21335" )
@DomainModel(annotatedClasses = LongStringCaseFunctionsTest.Document.class)
@SessionFactory
@RequiresDialect(H2Dialect.class)
@RequiresDialect(OracleDialect.class)
@RequiresDialect(DerbyDialect.class)
class LongStringCaseFunctionsTest {
	private static final String MIXED = "MiXeD".repeat( 1000 );
	private static final String LOWER = "mixed".repeat( 1000 );
	private static final String UPPER = "MIXED".repeat( 1000 );

	@Test
	void testCaseFunctions(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var doc = new Document();
			doc.id = 1L;
			doc.plain = "MiXeD";
			doc.longLength = MIXED;
			doc.longCode = MIXED;
			doc.status = Status.ACTIVE;
			session.persist( doc );
		} );
		scope.inTransaction( session -> {
			assertEquals( LOWER, session.createNativeQuery(
					"select lower(long_length) from LongStringDocument", String.class ).getSingleResult() );
			assertEquals( "mixed", session.createQuery(
					"select lower(d.plain) from LongStringDocument d", String.class ).getSingleResult() );
			assertEquals( "active", session.createQuery(
					"select lower(d.status) from LongStringDocument d", String.class ).getSingleResult() );
			assertThrows( IllegalArgumentException.class, () -> session.createQuery(
					"select lower(d.id) from LongStringDocument d", String.class ) );
			assertAll(
					() -> assertEquals( LOWER, session.createQuery(
							"select lower(d.longLength) from LongStringDocument d", String.class ).getSingleResult() ),
					() -> assertEquals( UPPER, session.createQuery(
							"select upper(d.longCode) from LongStringDocument d", String.class ).getSingleResult() ),
					() -> {
						final var cb = session.getCriteriaBuilder();
						final var query = cb.createQuery( String.class );
						final var root = query.from( Document.class );
						query.select( cb.lower( root.<String>get( "longCode" ) ) );
						assertEquals( LOWER, session.createQuery( query ).getSingleResult() );
					}
			);
		} );
	}

	enum Status { ACTIVE }

	@Entity(name = "LongStringDocument")
	static class Document {
		@Id
		Long id;
		String plain;

		@Enumerated(EnumType.STRING)
		Status status;

		@Column(name = "long_length", length = Length.LONG32)
		String longLength;

		@JdbcTypeCode(SqlTypes.LONG32VARCHAR)
		String longCode;
	}
}
