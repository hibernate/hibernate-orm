package org.hibernate.orm.test.query.hql;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;

import org.hibernate.Length;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.dialect.H2Dialect;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.type.SqlTypes;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;

@JiraKey( "HHH-21335" )
@DomainModel(annotatedClasses = LongStringCaseFunctionsTest.Document.class)
@SessionFactory
@RequiresDialect(H2Dialect.class)
class LongStringCaseFunctionsTest {
	@Test
	void testCaseFunctions(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var doc = new Document();
			doc.id = 1L;
			doc.plain = "MiXeD";
			doc.longLength = "MiXeD";
			doc.longCode = "MiXeD";
			session.persist( doc );
		} );
		scope.inTransaction( session -> {
			assertEquals( "mixed", session.createNativeQuery(
					"select lower(long_length) from LongStringDocument", String.class ).getSingleResult() );
			assertEquals( "mixed", session.createQuery(
					"select lower(d.plain) from LongStringDocument d", String.class ).getSingleResult() );
			assertAll(
					() -> assertEquals( "mixed", session.createQuery(
							"select lower(d.longLength) from LongStringDocument d", String.class ).getSingleResult() ),
					() -> assertEquals( "MIXED", session.createQuery(
							"select upper(d.longCode) from LongStringDocument d", String.class ).getSingleResult() ),
					() -> {
						final var cb = session.getCriteriaBuilder();
						final var query = cb.createQuery( String.class );
						final var root = query.from( Document.class );
						query.select( cb.lower( root.<String>get( "longCode" ) ) );
						assertEquals( "mixed", session.createQuery( query ).getSingleResult() );
					}
			);
		} );
	}

	@Entity(name = "LongStringDocument")
	static class Document {
		@Id
		Long id;
		String plain;

		@Column(name = "long_length", length = Length.LONG32)
		String longLength;

		@JdbcTypeCode(SqlTypes.LONG32VARCHAR)
		String longCode;
	}
}
